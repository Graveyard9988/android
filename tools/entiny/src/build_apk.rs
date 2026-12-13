use crate::{
    Result,
    repo::{read, step, success, warn},
};
use regex::Regex;
use std::{
    collections::HashSet,
    env, fs,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::{SystemTime, UNIX_EPOCH},
};

const SKIP_DIRS: &[&str] = &[
    ".git",
    ".gradle",
    ".jj",
    ".idea",
    ".kotlin",
    ".cxx",
    ".cache",
    "__pycache__",
    "node_modules",
    "buildout",
    "build",
    "test_data",
];

const SYNC_PATHS: &[&str] = &[
    "src",
    "worktree/TMessagesProj/src",
    "worktree/TMessagesProj_App/src",
    "worktree/buildSrc/src",
    "worktree/TMessagesProj/jni/tgnet",
    "worktree/TMessagesProj/jni/wallet",
    "worktree/TMessagesProj/jni/gram-wallet/src",
    "worktree/TMessagesProj/jni/CMakeLists.txt",
    "worktree/TMessagesProj/jni/exports.map",
    "worktree/TMessagesProj/jni/lottie.cpp",
    "worktree/TMessagesProj/jni/TgNetWrapper.cpp",
    "worktree/TMessagesProj/build.gradle",
    "worktree/TMessagesProj_App/build.gradle",
    "worktree/build.gradle",
    "worktree/settings.gradle",
    "worktree/gradle.properties",
    "worktree/inu-build.properties",
];

struct Options {
    version_code: Option<String>,
    host_build: Option<String>,
    abi: String,
    beta: bool,
    committed: bool,
    no_check: bool,
}

fn parse_args(args: &[String]) -> Result<Options> {
    let mut opts = Options {
        version_code: None,
        host_build: None,
        abi: "arm64-v8a".into(),
        beta: false,
        committed: false,
        no_check: false,
    };
    let mut i = 0;
    while i < args.len() {
        match args[i].as_str() {
            "--version-code" => {
                i += 1;
                opts.version_code = Some(
                    args.get(i)
                        .ok_or("--version-code requires a value")?
                        .clone(),
                );
            }
            "--host-build" => {
                i += 1;
                opts.host_build = Some(
                    args.get(i)
                        .ok_or("--host-build requires a 40-char hex value")?
                        .clone(),
                );
            }
            "--abi" => {
                i += 1;
                opts.abi = args.get(i).ok_or("--abi requires a value")?.clone();
            }
            "--beta" => opts.beta = true,
            "--committed" => opts.committed = true,
            "--no-check" => opts.no_check = true,
            other => {
                return Err(format!(
                    "unknown build-apk option: {other}\nusage: cargo entiny build-apk [--version-code <YYYYMMDDN0>] [--host-build <40-hex>] [--abi <arm64-v8a|armeabi-v7a>] [--beta] [--committed] [--no-check]"
                )
                .into());
            }
        }
        i += 1;
    }
    Ok(opts)
}

fn today_utc() -> Result<u64> {
    let days = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs() / 86_400;
    let shifted = days + 719_468;
    let era = shifted / 146_097;
    let day_of_era = shifted % 146_097;
    let year_of_era =
        (day_of_era - day_of_era / 1460 + day_of_era / 36_524 - day_of_era / 146_096) / 365;
    let day_of_year = day_of_era - (365 * year_of_era + year_of_era / 4 - year_of_era / 100);
    let month_index = (5 * day_of_year + 2) / 153;
    let day = day_of_year - (153 * month_index + 2) / 5 + 1;
    let month = if month_index < 10 {
        month_index + 3
    } else {
        month_index - 9
    };
    let year = year_of_era + era * 400 + u64::from(month <= 2);
    Ok(year * 10_000 + month * 100 + day)
}

fn next_version_code(root: &Path) -> Result<String> {
    let day = today_utc()?;
    let min_code = day * 100;
    let max_code = day * 100 + 90;
    let mut best = None::<u64>;
    let re = Regex::new(r"-(\d{10})(?:-[0-9a-fA-F]+)?\.apk$")?;
    if let Ok(entries) = fs::read_dir(root.join("out")) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().into_owned();
            if let Some(cap) = re.captures(&name) {
                if let Ok(code) = cap[1].parse::<u64>() {
                    if (min_code..=max_code).contains(&code) {
                        best = Some(best.map_or(code, |b| b.max(code)));
                    }
                }
            }
        }
    }
    let next = match best {
        Some(prev) if prev + 10 <= max_code => prev + 10,
        Some(prev) => prev,
        None => min_code,
    };
    Ok(next.to_string())
}

fn git_stdout(dir: &Path, args: &[&str]) -> Result<String> {
    let out = Command::new("git").current_dir(dir).args(args).output()?;
    if !out.status.success() {
        return Err(String::from_utf8_lossy(&out.stderr).trim().into());
    }
    Ok(String::from_utf8_lossy(&out.stdout).trim().to_owned())
}

fn dirty_worktree_files(root: &Path) -> Result<HashSet<String>> {
    let out = Command::new("git")
        .current_dir(root.join("worktree"))
        .args(["diff", "--name-only", "HEAD", "-z"])
        .output()?;
    if !out.status.success() {
        return Err(String::from_utf8_lossy(&out.stderr).trim().into());
    }
    Ok(out
        .stdout
        .split(|&b| b == 0)
        .filter(|s| !s.is_empty())
        .map(|s| format!("worktree/{}", String::from_utf8_lossy(s)))
        .collect())
}

fn is_symlink(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.file_type().is_symlink())
}

fn relative_path(from_dir: &Path, to: &Path) -> PathBuf {
    let a: Vec<_> = from_dir.components().collect();
    let b: Vec<_> = to.components().collect();
    let mut common = 0;
    while common < a.len() && common < b.len() && a[common] == b[common] {
        common += 1;
    }
    let mut out = PathBuf::new();
    for _ in common..a.len() {
        out.push("..");
    }
    for comp in &b[common..] {
        out.push(comp.as_os_str());
    }
    out
}

fn make_symlink(link_target: &Path, dst: &Path, is_dir: bool) -> Result<()> {
    #[cfg(windows)]
    {
        if is_dir {
            std::os::windows::fs::symlink_dir(link_target, dst)?;
        } else {
            std::os::windows::fs::symlink_file(link_target, dst)?;
        }
    }
    #[cfg(unix)]
    {
        let _ = is_dir;
        std::os::unix::fs::symlink(link_target, dst)?;
    }
    Ok(())
}

fn remove_any(path: &Path) -> Result<()> {
    if is_symlink(path) || path.is_file() {
        fs::remove_file(path).or_else(|_| fs::remove_dir(path))?;
    } else if path.is_dir() {
        fs::remove_dir_all(path)?;
    }
    Ok(())
}

fn sync_entry(
    root: &Path,
    target: &Path,
    src: &Path,
    dst: &Path,
    dirty_wt: &HashSet<String>,
    copied: &mut usize,
) -> Result<()> {
    let rel = src
        .strip_prefix(root)
        .unwrap_or(src)
        .to_string_lossy()
        .replace('\\', "/");

    if is_symlink(src) {
        let resolved = fs::canonicalize(src)?;
        let root_canon = fs::canonicalize(root)?;
        let rel_orig = resolved
            .strip_prefix(&root_canon)
            .map_err(|_| format!("unexpected symlink outside repo: {}", src.display()))?;
        let dest_target = target.join(rel_orig);
        let parent = dst.parent().ok_or("missing parent dir")?;
        fs::create_dir_all(parent)?;
        let link_val = relative_path(parent, &dest_target);
        if is_symlink(dst) && fs::read_link(dst).ok().as_deref() == Some(link_val.as_path()) {
            return Ok(());
        }
        if fs::symlink_metadata(dst).is_ok() {
            remove_any(dst)?;
        }
        make_symlink(&link_val, dst, resolved.is_dir())?;
        return Ok(());
    }

    let meta = fs::symlink_metadata(src)?;
    if meta.is_dir() {
        fs::create_dir_all(dst)?;
        let mut wanted = HashSet::new();
        for entry in fs::read_dir(src)? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().into_owned();
            let child = entry.path();
            let child_is_dir = !is_symlink(&child) && child.is_dir();
            if child_is_dir {
                if SKIP_DIRS.contains(&name.as_str()) {
                    continue;
                }
                if name == "native" && src == root.join("src") {
                    continue;
                }
            }
            wanted.insert(name);
        }
        for existing in fs::read_dir(dst)? {
            let existing = existing?;
            let name = existing.file_name().to_string_lossy().into_owned();
            if wanted.contains(&name) {
                continue;
            }
            let path = existing.path();
            if !is_symlink(&path) && path.is_dir() && SKIP_DIRS.contains(&name.as_str()) {
                continue;
            }
            remove_any(&path)?;
        }
        for name in wanted {
            sync_entry(root, target, &src.join(&name), &dst.join(&name), dirty_wt, copied)?;
        }
        return Ok(());
    }

    if is_symlink(dst) {
        remove_any(dst)?;
    }
    if dirty_wt.contains(&rel) {
        let wt_rel = rel.strip_prefix("worktree/").unwrap_or(&rel);
        let bytes = Command::new("git")
            .current_dir(root.join("worktree"))
            .args(["show", &format!("HEAD:{wt_rel}")])
            .output()?;
        if !bytes.status.success() {
            return Err(String::from_utf8_lossy(&bytes.stderr).trim().into());
        }
        let unchanged = dst.is_file() && fs::read(dst).is_ok_and(|cur| cur == bytes.stdout);
        if !unchanged {
            if let Some(p) = dst.parent() {
                fs::create_dir_all(p)?;
            }
            fs::write(dst, &bytes.stdout)?;
            *copied += 1;
        }
        return Ok(());
    }

    let mut need_copy = true;
    if let Ok(dst_meta) = fs::metadata(dst) {
        if dst_meta.is_file() && dst_meta.len() == meta.len() {
            if let (Ok(t1), Ok(t2)) = (meta.modified(), dst_meta.modified()) {
                if t1 == t2 {
                    need_copy = false;
                }
            }
        }
    }
    if need_copy {
        if let Some(p) = dst.parent() {
            fs::create_dir_all(p)?;
        }
        fs::copy(src, dst)?;
        *copied += 1;
    }
    Ok(())
}

fn run_cmd(mut cmd: Command, label: &str) -> Result<()> {
    let status = cmd
        .stdout(Stdio::inherit())
        .stderr(Stdio::inherit())
        .status()
        .map_err(|e| format!("{label}: {e}"))?;
    if !status.success() {
        return Err(format!("{label} failed with exit code {:?}", status.code()).into());
    }
    Ok(())
}

fn python_bin() -> &'static str {
    if cfg!(windows) { "python" } else { "python3" }
}

fn app_base_version(root: &Path) -> Result<String> {
    let props = read(&root.join("worktree/gradle.properties"))?;
    let re = Regex::new(r"(?m)^APP_VERSION_NAME=([^\r\n]+)")?;
    Ok(re
        .captures(&props)
        .ok_or("APP_VERSION_NAME not found in worktree/gradle.properties")?[1]
        .trim()
        .to_owned())
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let opts = parse_args(args)?;
    let stage = root.join("out/b");
    if !stage.join("worktree/TMessagesProj_Modules").exists() {
        return Err(
            "out/b/ staging checkout is not initialized; seed out/b/ from worktree once before running build-apk"
                .into(),
        );
    }

    let key_path = root.join("src/engine/public-key.spki");
    let public_key = read(&key_path)?.trim().to_owned();
    if public_key.is_empty() {
        return Err("src/engine/public-key.spki is empty".into());
    }

    let head_sha = git_stdout(root, &["rev-parse", "HEAD"])?;
    let short_sha: String = head_sha.chars().take(7).collect();
    let base_ver = app_base_version(root)?;
    let version_code = match opts.version_code {
        Some(v) => v,
        None => next_version_code(root)?,
    };
    let host_build = match opts.host_build {
        Some(h) => h,
        None => {
            let local_host = root.join("out/engine-validation/host.txt");
            if local_host.is_file() {
                read(&local_host)?.trim().to_owned()
            } else {
                head_sha.clone()
            }
        }
    };
    if host_build.len() != 40 || !host_build.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(format!("host-build must be 40 hex chars, got: {host_build}").into());
    }

    step("Running engine bridge preflight");
    let mut trust = Command::new("node");
    trust.current_dir(root).arg("engine/bridge/trust.mjs");
    run_cmd(trust, "trust.mjs")?;

    let mut boundary = Command::new(python_bin());
    boundary
        .current_dir(root)
        .args(["-B", "engine/bridge/check_inugram_boundary.py"]);
    run_cmd(boundary, "check_inugram_boundary.py")?;

    step("Syncing sources into disposable out/b staging checkout");
    let dirty_wt = if opts.committed {
        dirty_worktree_files(root)?
    } else {
        HashSet::new()
    };
    let mut copied = 0usize;
    for rel in SYNC_PATHS {
        let src = root.join(rel);
        if src.exists() {
            sync_entry(root, &stage, &src, &stage.join(rel), &dirty_wt, &mut copied)?;
        }
    }
    let host_pro_dst = stage.join("tools/engine-packs/host.pro");
    if let Some(p) = host_pro_dst.parent() {
        fs::create_dir_all(p)?;
    }
    fs::copy(root.join("engine/bridge/host.pro"), &host_pro_dst)?;
    crate::links::link_fork_source(&stage, &stage.join("worktree"), false)?;
    println!("Synced {copied} changed source file(s) into out/b/");

    step("Applying external-engine host bridge in out/b/");
    let script = format!(
        "import {{ prepare }} from {:?}; \
         import {{ mkdirSync, readFileSync, realpathSync, writeFileSync }} from 'node:fs'; \
         import {{ dirname, resolve }} from 'node:path'; \
         const root = realpathSync(resolve({:?})); \
         const plan = prepare(root, false, false); \
         for (const c of plan.changes) {{ \
           if (!c.after) throw new Error('Missing content: ' + c.relative); \
           if (c.before !== null && !readFileSync(c.path).equals(c.before)) throw new Error('Changed: ' + c.relative); \
         }} \
         for (const c of plan.changes) {{ mkdirSync(dirname(c.path), {{ recursive: true }}); writeFileSync(c.path, c.after); }} \
         console.log('Applied host bridge:', plan.changes.length, 'files');",
        root.join("engine/bridge/prepare-host.ts")
            .to_string_lossy()
            .replace('\\', "/"),
        stage.to_string_lossy().replace('\\', "/"),
    );
    let mut bun = Command::new("bun");
    bun.current_dir(root).args(["-e", &script]);
    if env::var_os("ENTINY_ENGINE_CACHE").is_none() {
        let default_cache = root.join("extera-plugins/var/cache");
        if default_cache.is_dir() {
            bun.env("ENTINY_ENGINE_CACHE", default_cache);
        }
    }
    run_cmd(bun, "prepare-host.ts")?;

    let track = if opts.beta { "beta" } else { "release" };
    step(&format!(
        "Building external-engine {track} APK ({}, versionCode={version_code}, hostBuild={})",
        opts.abi,
        &host_build[..10]
    ));
    let gradle_cwd = stage.join("worktree");
    let mut gradle = if cfg!(windows) {
        let mut c = Command::new(r"C:\Program Files\Git\bin\bash.exe");
        c.arg("./gradlew");
        c
    } else {
        Command::new("./gradlew")
    };
    gradle
        .current_dir(&gradle_cwd)
        .args([
            "--no-daemon",
            ":TMessagesProj_App:assembleRelease",
            "-Pinu.external.engines=true",
            &format!("-Pinu.engine.hostBuild={host_build}"),
            &format!("-Pinu.engine.publicKey={public_key}"),
            "--console=plain",
        ])
        .env("INU_BUILD", &version_code)
        .env("INU_BUILD_TYPE", track)
        .env("ABI_FILTERS", &opts.abi)
        .env("COMMIT_ID", &head_sha);
    run_cmd(gradle, "gradlew :TMessagesProj_App:assembleRelease")?;

    let built_apk = gradle_cwd.join("TMessagesProj_App/build/outputs/apk/release/app.apk");
    if !built_apk.is_file() {
        return Err(format!("expected APK not found at {}", built_apk.display()).into());
    }

    if !opts.no_check {
        step("Verifying external-engine host APK");
        let mut verify = Command::new(python_bin());
        verify
            .current_dir(root)
            .args(["-B", "engine/bridge/check_host_apk.py"])
            .arg(&built_apk);
        run_cmd(verify, "check_host_apk.py")?;

        // Optional provider link check if a matching local extera pack and Android SDK exist
        let pack_dir = root.join(format!("engine/out/full-{host_build}"));
        let extera_pack = fs::read_dir(&pack_dir).ok().and_then(|entries| {
            entries
                .flatten()
                .map(|e| e.path())
                .find(|p| {
                    p.file_name()
                        .and_then(|n| n.to_str())
                        .is_some_and(|n| n.starts_with("extera") && n.ends_with(".egengine"))
                })
        });
        let sdk = env::var_os("ANDROID_HOME")
            .map(PathBuf::from)
            .or_else(|| env::var_os("LOCALAPPDATA").map(|p| PathBuf::from(p).join("Android/Sdk")));
        if let (Some(pack), Some(sdk_dir)) = (extera_pack, sdk.filter(|s| s.is_dir())) {
            step("Checking link compatibility against local extera engine pack");
            let mut link_check = Command::new(python_bin());
            link_check
                .current_dir(root)
                .args(["-B", "engine/bridge/check_host_apk.py"])
                .arg(&built_apk)
                .arg("--extera")
                .arg(&pack)
                .arg("--sdk")
                .arg(&sdk_dir);
            if let Err(err) = run_cmd(link_check, "check_host_apk.py --extera") {
                warn(&format!(
                    "Host APK is valid, but provider link check against {} failed ({err}); build & sign a fresh engine pack pair for {host_build}",
                    pack.display()
                ));
            }
        }
    }

    let arch = if opts.abi == "arm64-v8a" {
        "arm64"
    } else {
        opts.abi.as_str()
    };
    let out_name = format!("entinygram-{track}-{arch}-{base_ver}-{version_code}-{short_sha}.apk");
    let out_apk = root.join("out").join(&out_name);
    fs::copy(&built_apk, &out_apk)?;
    let size_mb = fs::metadata(&out_apk)?.len() as f64 / (1024.0 * 1024.0);
    success(&format!(
        "Built {} ({size_mb:.1} MB)",
        out_apk.display()
    ));
    Ok(true)
}
