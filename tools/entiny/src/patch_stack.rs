use crate::{
    Result,
    repo::{self, read},
};
use indexmap::IndexMap;
use regex::Regex;
use serde_json::{Map, Value};
use sha2::{Digest, Sha256};
use std::{
    ffi::OsStr,
    fs,
    io::Write,
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

pub const BOOKMARK: &str = "inugram";

pub struct Metadata {
    pub author: String,
    pub date: String,
    pub message: String,
}

pub type Manifest = IndexMap<String, Metadata>;

pub struct Change {
    pub commit: String,
    pub id: String,
}

pub struct State(pub Map<String, Value>);

impl State {
    pub fn base(&self) -> Result<String> {
        self.0
            .get("base")
            .and_then(Value::as_str)
            .map(str::to_owned)
            .ok_or_else(|| "stack state has no base".into())
    }

    pub fn name(&self, id: &str) -> Option<&str> {
        self.0.get("names")?.get(id)?.as_str()
    }

    pub fn set_name(&mut self, id: &str, path: &str) -> Result<()> {
        self.0
            .get_mut("names")
            .and_then(Value::as_object_mut)
            .ok_or("stack state has no names")?
            .insert(id.to_owned(), path.into());
        Ok(())
    }

    pub fn set(&mut self, key: &str, value: &str) {
        self.0.insert(key.to_owned(), value.into());
    }
}

pub fn run(
    dir: &Path,
    program: &str,
    args: &[&str],
    env: &[(&str, &OsStr)],
    input: Option<&[u8]>,
) -> Result<String> {
    let failed = |e: std::io::Error| format!("run {program} in {}: {e}", dir.display());
    let mut command = Command::new(program);
    command
        .current_dir(dir)
        .args(args)
        .envs(env.iter().copied())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .stdin(if input.is_some() {
            Stdio::piped()
        } else {
            Stdio::null()
        });
    let mut child = command.spawn().map_err(failed)?;
    let pipe = child.stdin.take();
    let output = std::thread::scope(|scope| {
        if let (Some(mut pipe), Some(input)) = (pipe, input) {
            // entiny: written from a second thread so a chatty child cannot deadlock the pipes
            scope.spawn(move || pipe.write_all(input));
        }
        child.wait_with_output()
    })
    .map_err(failed)?;
    if !output.status.success() {
        return Err(format!(
            "{program} {} failed ({}): {}",
            args.join(" "),
            output.status,
            String::from_utf8_lossy(&output.stderr).trim()
        )
        .into());
    }
    Ok(String::from_utf8_lossy(&output.stdout).into_owned())
}

pub fn command(dir: &Path, program: &str, args: &[&str]) -> Result<String> {
    run(dir, program, args, &[], None)
}

pub fn git(dir: &Path, args: &[&str]) -> Result<String> {
    Ok(command(dir, "git", args)?.trim().to_owned())
}

fn jj_raw(dir: &Path, args: &[&str]) -> Result<String> {
    let mut all = vec!["--no-pager", "--color=never"];
    all.extend_from_slice(args);
    command(dir, "jj", &all)
}

pub fn jj(dir: &Path, args: &[&str]) -> Result<String> {
    Ok(jj_raw(dir, args)?.trim().to_owned())
}

pub fn git_backend(dir: &Path) -> Result<PathBuf> {
    Ok(jj(dir, &["--ignore-working-copy", "git", "root"])?.into())
}

pub fn validate_path(path: &str) -> Result<()> {
    if !Regex::new(r"^[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+\.patch$")?.is_match(path) {
        return Err(format!("Invalid patch path: {path}").into());
    }
    Ok(())
}

pub fn read_manifest(root: &Path) -> Result<Manifest> {
    let table = read(&root.join("patches.toml"))?.parse::<toml::Table>()?;
    let author = Regex::new(r"^.+ [^\s<>@]+@[^\s<>@]+$")?;
    let date = Regex::new(
        r"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2}(\.[0-9]+)?)?(Z|[+-][0-9]{2}:[0-9]{2})$",
    )?;
    let mut patches = Manifest::new();
    if let Some(entries) = table.get("patches").and_then(toml::Value::as_table) {
        for (path, value) in entries {
            validate_path(path)?;
            let field = |name: &str| value.get(name).and_then(toml::Value::as_str);
            match (field("author"), field("date"), field("message")) {
                (Some(a), Some(d), Some(message)) if author.is_match(a) && date.is_match(d) => {
                    patches.insert(
                        path.clone(),
                        Metadata {
                            author: a.to_owned(),
                            date: d.to_owned(),
                            message: message.to_owned(),
                        },
                    );
                }
                _ => return Err(format!("Invalid metadata for {path}").into()),
            }
        }
    }
    if patches.is_empty() {
        return Err("patches.toml contains no patches".into());
    }
    Ok(patches)
}

pub fn format_manifest(patches: &Manifest) -> String {
    let quote = |text: &str| Value::from(text).to_string();
    let tables = patches
        .iter()
        .map(|(path, m)| {
            format!(
                "[patches.{}]\nauthor = {}\ndate = {}\nmessage = {}",
                quote(path),
                quote(&m.author),
                quote(&m.date),
                quote(&m.message)
            )
        })
        .collect::<Vec<_>>();
    // entiny: the header must stay byte identical until the typescript export is gone
    format!(
        "# Generated by cargo entiny export. Table order is patch order.\n\n{}\n",
        tables.join("\n\n")
    )
}

pub fn stack_file(backend: &Path, name: &str) -> Result<PathBuf> {
    Ok(git(
        backend,
        &["rev-parse", "--path-format=absolute", "--git-path", name],
    )?
    .into())
}

pub fn sha256(bytes: &[u8]) -> String {
    hex(Sha256::digest(bytes).as_slice())
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn fingerprint(root: &Path, manifest: &Manifest, text: &str) -> Result<String> {
    let mut hash = Sha256::new();
    hash.update(text);
    for path in manifest.keys() {
        let bytes = fs::read(root.join("patches").join(path))?;
        hash.update(format!("{path}\0{}\0", bytes.len()));
        hash.update(&bytes);
    }
    Ok(hex(hash.finalize().as_slice()))
}

pub fn read_state(backend: &Path) -> Result<Option<State>> {
    let path = stack_file(backend, "inu-jj-stack.json")?;
    if !path.exists() {
        return Ok(None);
    }
    Ok(Some(State(serde_json::from_str(&read(&path)?)?)))
}

pub fn write_state(backend: &Path, state: &State) -> Result<()> {
    let path = stack_file(backend, "inu-jj-stack.json")?;
    let mut temp = path.clone().into_os_string();
    temp.push(".tmp");
    fs::write(&temp, serde_json::to_string_pretty(&state.0)? + "\n")?;
    fs::rename(&temp, &path)?;
    Ok(())
}

pub fn changes(dir: &Path, base: &str, tip: &str) -> Result<Vec<Change>> {
    let range = format!("{base}..{tip}");
    let raw = jj(
        dir,
        &[
            "--ignore-working-copy",
            "log",
            "-r",
            &range,
            "--reversed",
            "--no-graph",
            "-T",
            r#"commit_id ++ " " ++ change_id ++ "\n""#,
        ],
    )?;
    let backend = git_backend(dir)?;
    let mut parent = git(&backend, &["rev-parse", base])?;
    let changes = raw
        .lines()
        .map(|line| {
            let (commit, id) = line.split_once(' ').ok_or("could not read the jj stack")?;
            Ok(Change {
                commit: commit.to_owned(),
                id: id.to_owned(),
            })
        })
        .collect::<Result<Vec<_>>>()?;
    let last = jj(
        dir,
        &[
            "--ignore-working-copy",
            "log",
            "-r",
            tip,
            "--no-graph",
            "-T",
            "commit_id",
        ],
    )?;
    if !repo::is_commit(&last) {
        return Err("Expected one stack tip".into());
    }
    let history = git(
        &backend,
        &[
            "rev-list",
            "--reverse",
            "--parents",
            &format!("{base}..{last}"),
        ],
    )?;
    let history = history.lines().collect::<Vec<_>>();
    if history.len() != changes.len() {
        return Err("Git and Jujutsu stack lengths differ".into());
    }
    for (line, change) in history.iter().zip(&changes) {
        if *line != format!("{} {parent}", change.commit) {
            return Err("The patch stack must be a linear chain over its base".into());
        }
        parent = change.commit.clone();
    }
    Ok(changes)
}

pub fn commit_metadata(
    backend: &Path,
    base: &str,
    tip: &str,
) -> Result<IndexMap<String, Metadata>> {
    let raw = command(
        backend,
        "git",
        &[
            "log",
            "-z",
            "--format=%H%x00%an%x00%ae%x00%aI%x00%B",
            &format!("{base}..{tip}"),
        ],
    )?;
    let fields = raw.split('\0').collect::<Vec<_>>();
    Ok(fields
        .as_chunks::<5>()
        .0
        .iter()
        .map(|c| {
            let message = c[4].strip_suffix('\n').unwrap_or(c[4]);
            (
                c[0].to_owned(),
                Metadata {
                    author: format!("{} {}", c[1], c[2]),
                    date: c[3].to_owned(),
                    message: message.to_owned(),
                },
            )
        })
        .collect())
}

pub fn needs_git_diff() -> Result<Regex> {
    Ok(Regex::new(
        r"(?m)^Binary files .* differ\r?$|^(?:index .* |(?:new|deleted) file mode )040000\r?$",
    )?)
}

pub fn generate_patch(dir: &Path, backend: &Path, commit: &str, binary: &Regex) -> Result<String> {
    let diff = jj_raw(
        dir,
        &["--ignore-working-copy", "diff", "--git", "-r", commit],
    )?;
    if !binary.is_match(&diff) {
        return Ok(diff);
    }
    command(
        backend,
        "git",
        &[
            "diff",
            "--binary",
            "--full-index",
            "--no-ext-diff",
            "--submodule=short",
            "--ignore-submodules=none",
            &format!("{commit}^"),
            commit,
        ],
    )
}

pub fn apply_patch(
    root: &Path,
    repo_dir: &Path,
    path: &str,
    index: Option<&Path>,
    pluginless: bool,
) -> Result<()> {
    let patch = root.join("patches").join(path);
    let mode = if index.is_some() {
        "--cached"
    } else {
        "--index"
    };
    let env = index
        .map(|index| ("GIT_INDEX_FILE", index.as_os_str()))
        .into_iter()
        .collect::<Vec<_>>();
    let mut args = vec!["apply", mode, "--allow-empty"];
    if pluginless && path == "entiny/currency-lens.patch" {
        let input = without_plugins(&read(&patch)?)?;
        args.push("-");
        run(repo_dir, "git", &args, &env, Some(input.as_bytes()))?;
        return Ok(());
    }
    let patch = patch.to_string_lossy();
    args.push(&patch);
    run(repo_dir, "git", &args, &env, None)?;
    Ok(())
}

fn without_plugins(patch: &str) -> Result<String> {
    let call = Regex::new(
        r"desu\.inugram\.helpers\.plugins\.telegram\.PluginTextEntities\.apply\(this, text, (addEntitiesToText\(.*\))\);",
    )?;
    let spans = Regex::new(
        r"(?m)^ .*PluginTextEntities\.Span.*\n^ .*PluginTextEntities\.Span.*\n^ +if \(span\.url != null\) \{\n",
    )?;
    let input = patch.replace("\r\n", "\n");
    let input = call.replace_all(&input, "${1};");
    let replacement = concat!(
        "         boolean noforwards = isPeerNoForwards() || (messageObject != null && messageObject.messageOwner != null && desu.inugram.helpers.restrictions.RestrictedFeaturesHelper.noforwards(messageObject.messageOwner));\n",
        "         if (url instanceof URLSpanMono) {\n",
        "             if (!noforwards || getDialogId() == UserObject.VERIFY) {\n"
    );
    Ok(spans
        .replace(&input, regex::NoExpand(replacement))
        .into_owned())
}
