use crate::{
    Result,
    repo::{names, native, step, walk},
};
use regex::Regex;
use std::{
    env, fs,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::LazyLock,
    time::{SystemTime, UNIX_EPOCH},
};

const REPORTS: [(&str, &[&str], &str); 2] = [
    (
        "Leak_Suspects",
        &["Leak_Suspects"],
        "org.eclipse.mat.api:suspects",
    ),
    // entiny: newer mat names the archive Top_Components, older ones Top_Consumers
    (
        "Top_Consumers",
        &["Top_Components", "Top_Consumers"],
        "org.eclipse.mat.api:top_components",
    ),
];
const PAGE_LINES: usize = 120;
const PROBE: &str = "docs/scripts/leaks/heapprobe";
const JAR: &str = "heapprobe_1.0.0.jar";
const BUNDLE_LINE: &str = "heapprobe,1.0.0,plugins/heapprobe_1.0.0.jar,4,true";

fn home() -> PathBuf {
    env::var_os("HOME")
        .or_else(|| env::var_os("USERPROFILE"))
        .map(PathBuf::from)
        .unwrap_or_default()
}

/// A `MemoryAnalyzer.app`, an install folder or the binary itself; the usual places without a hint.
fn mat_root(hint: Option<&str>) -> Option<PathBuf> {
    if let Some(hint) = hint {
        return Some(PathBuf::from(hint));
    }
    [
        PathBuf::from("/Applications/MemoryAnalyzer.app"),
        home().join("Downloads/mat/mat"),
        home().join("mat/mat"),
        PathBuf::from("C:/Program Files/mat"),
    ]
    .into_iter()
    .find(|path| path.exists())
}

fn launcher(mat: &Path) -> PathBuf {
    if mat.extension().is_some_and(|extension| extension == "app") {
        return mat.join("Contents/MacOS/MemoryAnalyzer");
    }
    if mat.is_dir() {
        for name in [
            "MemoryAnalyzerc.exe",
            "MemoryAnalyzer.exe",
            "MemoryAnalyzer",
        ] {
            if mat.join(name).is_file() {
                return mat.join(name);
            }
        }
    }
    mat.to_path_buf()
}

fn report_zip(dump: &Path, aliases: &[&str]) -> PathBuf {
    let stem = dump.file_stem().unwrap_or_default().to_string_lossy();
    let path = |alias: &str| dump.with_file_name(format!("{stem}_{alias}.zip"));
    aliases
        .iter()
        .copied()
        .map(path)
        .find(|path| path.exists())
        .unwrap_or_else(|| path(aliases[0]))
}

fn unescape(text: &str) -> String {
    static ENTITY: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"&(#x[0-9a-fA-F]+|#[0-9]+|[a-z]+);").unwrap());
    ENTITY
        .replace_all(text, |found: &regex::Captures| {
            let name = &found[1];
            let code = if let Some(hex) = name.strip_prefix("#x") {
                u32::from_str_radix(hex, 16).ok()
            } else if let Some(decimal) = name.strip_prefix('#') {
                decimal.parse().ok()
            } else {
                match name {
                    "amp" => Some(38),
                    "lt" => Some(60),
                    "gt" => Some(62),
                    "quot" => Some(34),
                    "apos" => Some(39),
                    "nbsp" => Some(32),
                    _ => None,
                }
            };
            code.and_then(char::from_u32)
                .map_or_else(|| found[0].to_owned(), String::from)
        })
        .into_owned()
}

fn strip_html(raw: &str) -> Vec<String> {
    static BLOCKS: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?is)<script.*?</script>|<style.*?</style>").unwrap());
    static TAGS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?s)<[^>]+>").unwrap());
    static SPACES: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[ \t\r\x0c\x0b]+").unwrap());
    let text = BLOCKS.replace_all(raw, " ");
    let text = unescape(&TAGS.replace_all(&text, " "));
    SPACES
        .replace_all(&text, " ")
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .map(str::to_owned)
        .collect()
}

fn extract(zip: &Path, out: &Path) -> Result<Vec<PathBuf>> {
    let target = out.join(zip.file_stem().unwrap_or_default());
    if target.exists() {
        fs::remove_dir_all(&target)?;
    }
    fs::create_dir_all(&target)?;
    zip::ZipArchive::new(fs::File::open(zip)?)?.extract(&target)?;
    let mut pages = vec![target.join("index.html")];
    let directory = target.join("pages");
    if directory.is_dir() {
        let mut found = names(&directory)?
            .into_iter()
            .filter(|(name, _)| name.ends_with(".html"))
            .map(|(name, _)| directory.join(name))
            .collect::<Vec<_>>();
        found.sort();
        pages.extend(found);
    }
    Ok(pages)
}

pub fn report(args: &[String]) -> Result<bool> {
    let mut dump = None;
    let mut mat = None;
    let mut xmx = "8g";
    let mut out = None;
    let mut run = true;
    let mut rest = args.iter();
    while let Some(arg) = rest.next() {
        let mut value = || rest.next().ok_or_else(|| format!("{arg} needs a value"));
        match arg.as_str() {
            "--mat" => mat = Some(value()?.as_str()),
            "--xmx" => xmx = value()?.as_str(),
            "--out" => out = Some(PathBuf::from(value()?)),
            "--no-run-mat" => run = false,
            _ => dump = Some(PathBuf::from(arg)),
        }
    }
    let dump = dump.ok_or("usage: entiny leaks-report <dump.ec.hprof> [--mat <path>] [--xmx 8g] [--out <dir>] [--no-run-mat]")?;
    if !dump.is_file() {
        return Err(format!("missing dump: {}", dump.display()).into());
    }
    let dump = std::path::absolute(dump)?;
    let zips = || REPORTS.map(|(_, aliases, _)| report_zip(&dump, aliases));
    if run && !zips().iter().all(|zip| zip.exists()) {
        let program = mat_root(mat)
            .map(|root| launcher(&root))
            .filter(|program| program.is_file())
            .ok_or("mat reports missing and MemoryAnalyzer not found, pass --mat <path>")?;
        let status = Command::new(program)
            .args([
                "-consolelog",
                "-nosplash",
                "-application",
                "org.eclipse.mat.api.parse",
            ])
            .arg(&dump)
            .args(REPORTS.map(|(_, _, id)| id))
            .args([
                "-vmargs",
                &format!("-Xmx{xmx}"),
                "-DhprofStrictnessWarning=true",
            ])
            .status()?;
        if !status.success() {
            return Err(format!("MemoryAnalyzer exited with {status}").into());
        }
    }
    let zips = zips();
    let missing = zips
        .iter()
        .filter(|zip| !zip.exists())
        .map(|zip| zip.display().to_string())
        .collect::<Vec<_>>();
    if !missing.is_empty() {
        return Err(format!("missing report zips: {}", missing.join(", ")).into());
    }
    let out = match out {
        Some(out) => std::path::absolute(out)?,
        None => env::temp_dir().join(format!(
            "matreports-{}",
            SystemTime::now().duration_since(UNIX_EPOCH)?.as_millis()
        )),
    };
    fs::create_dir_all(&out)?;
    println!("output: {}", out.display());
    for ((name, _, _), zip) in REPORTS.iter().zip(&zips) {
        let file = zip.file_name().unwrap_or_default().to_string_lossy();
        println!("\n===== {name}: {file} =====");
        for page in extract(zip, &out)? {
            if !page.is_file() {
                continue;
            }
            println!("\n### {}", page.strip_prefix(&out)?.display());
            let lines = strip_html(&String::from_utf8_lossy(&fs::read(&page)?));
            println!("{}", lines[..lines.len().min(PAGE_LINES)].join("\n"));
        }
    }
    Ok(true)
}

fn quiet(program: &str, args: &[&str]) {
    // entiny: a leftover mat holds the equinox config lock and the next run hangs without an error
    let _ = Command::new(program)
        .args(args)
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status();
}

fn stop_stray_mat() {
    if cfg!(windows) {
        for name in ["MemoryAnalyzerc.exe", "MemoryAnalyzer.exe"] {
            quiet("taskkill", &["/F", "/IM", name]);
        }
    } else {
        quiet("pkill", &["-f", "MemoryAnalyzer.*-application"]);
    }
}

fn execute(command: &mut Command) -> Result<()> {
    let program = command.get_program().to_string_lossy().into_owned();
    let status = command
        .status()
        .map_err(|error| format!("{program}: {error}"))?;
    if !status.success() {
        return Err(format!("{program} exited with {status}").into());
    }
    Ok(())
}

fn stale(jar: &Path, source: &Path) -> Result<bool> {
    if !jar.is_file() {
        return Ok(true);
    }
    Ok(fs::metadata(source)?.modified()? > fs::metadata(jar)?.modified()?)
}

fn build(probe: &Path, plugins: &Path, jar: &Path) -> Result<()> {
    step("building heapprobe bundle");
    let mut jars = Vec::new();
    walk(plugins, &[".jar"], &mut jars)?;
    let bin = probe.join("bin");
    if bin.exists() {
        fs::remove_dir_all(&bin)?;
    }
    fs::create_dir_all(&bin)?;
    execute(
        Command::new("javac")
            .arg("-cp")
            .arg(env::join_paths(jars)?)
            .arg("-d")
            .arg(&bin)
            .arg(probe.join("HeapProbeApp.java")),
    )?;
    fs::copy(probe.join("plugin.xml"), bin.join("plugin.xml"))?;
    let classes = names(&bin)?
        .into_iter()
        .map(|(name, _)| name)
        .filter(|name| name.starts_with("HeapProbeApp") && name.ends_with(".class"));
    execute(
        Command::new("jar")
            .current_dir(&bin)
            .arg("cfm")
            .arg(jar)
            .arg(probe.join("META-INF").join("MANIFEST.MF"))
            .args(classes)
            .arg("plugin.xml"),
    )
}

/// Builds the heapprobe bundle once and runs it inside Eclipse MAT.
pub fn probe(root: &Path, args: &[String]) -> Result<bool> {
    let [dump, rest @ ..] = args else {
        return Err("usage: entiny heap-probe <dump> <command> [args...]".into());
    };
    if rest.is_empty() {
        return Err("usage: entiny heap-probe <dump> <command> [args...]".into());
    }
    let mat = mat_root(env::var("MAT").ok().as_deref())
        .ok_or("MAT not found: set MAT to MemoryAnalyzer.app or the folder with MemoryAnalyzerc")?;
    let inner = mat.join("Contents/Eclipse");
    let eclipse = if inner.is_dir() { inner } else { mat.clone() };
    let plugins = eclipse.join("plugins");
    let jar = plugins.join(JAR);
    let probe = native(root, PROBE);
    stop_stray_mat();
    if stale(&jar, &probe.join("HeapProbeApp.java"))? {
        build(&probe, &plugins, &jar)?;
    }
    let bundles = native(
        &eclipse,
        "configuration/org.eclipse.equinox.simpleconfigurator/bundles.info",
    );
    let mut listed = fs::read_to_string(&bundles)?;
    if !listed.lines().any(|line| line.starts_with("heapprobe,")) {
        let backup = bundles.with_extension("info.bak");
        if !backup.exists() {
            fs::copy(&bundles, backup)?;
        }
        if !listed.ends_with('\n') {
            listed.push('\n');
        }
        listed.push_str(BUNDLE_LINE);
        listed.push('\n');
        fs::write(&bundles, listed)?;
        step("registered heapprobe in bundles.info");
    }
    execute(
        Command::new(launcher(&mat))
            .args([
                "-consolelog",
                "-nosplash",
                "-clean",
                "-application",
                "heapprobe.app",
            ])
            .arg(std::path::absolute(dump)?)
            .args(rest),
    )?;
    Ok(true)
}
