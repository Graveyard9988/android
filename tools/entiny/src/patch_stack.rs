use crate::{
    Result,
    config::Profile,
    repo::{hex, read},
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
    sync::LazyLock,
};

pub const BRANCH: &str = "inugram";
const TRAILER: &str = "Entiny-Patch: ";
const MARKER: &str = "entiny-commit:";

#[derive(PartialEq, Eq)]
pub struct Metadata {
    pub author: String,
    pub date: String,
    pub message: String,
}

pub type Manifest = IndexMap<String, Metadata>;

pub struct Change {
    pub commit: String,
    pub path: Option<String>,
    pub metadata: Metadata,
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

    pub fn get(&self, key: &str) -> Option<&str> {
        self.0.get(key)?.as_str()
    }

    pub fn remove(&mut self, key: &str) {
        self.0.remove(key);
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

pub fn validate_path(path: &str) -> Result<()> {
    static PATH: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+\.patch$").unwrap());
    if !PATH.is_match(path) {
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

pub fn manifest_file(base: &str, patches: &Manifest) -> String {
    let upstream = format!("\n\nupstream = {}\n\n", Value::from(base));
    format_manifest(patches).replacen("\n\n", &upstream, 1)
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

pub fn stack_file(dir: &Path, name: &str) -> Result<PathBuf> {
    Ok(git(
        dir,
        &["rev-parse", "--path-format=absolute", "--git-path", name],
    )?
    .into())
}

pub fn require_canonical_repo(dir: &Path) -> Result<()> {
    let top = PathBuf::from(git(dir, &["rev-parse", "--show-toplevel"])?);
    if fs::canonicalize(top)? != fs::canonicalize(dir)? {
        return Err(format!("Expected the stock repository root: {}", dir.display()).into());
    }
    if stack_file(dir, "entiny-build-checkout")?.exists() {
        return Err("Use the canonical patch stack, not a derived build checkout".into());
    }
    Ok(())
}

pub fn sha256(bytes: &[u8]) -> String {
    hex(Sha256::digest(bytes).as_slice())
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

pub fn read_state(dir: &Path) -> Result<Option<State>> {
    let path = stack_file(dir, "entiny-stack.json")?;
    if !path.exists() {
        return Ok(None);
    }
    Ok(Some(State(serde_json::from_str(&read(&path)?)?)))
}

pub fn write_state(dir: &Path, state: &State) -> Result<()> {
    let path = stack_file(dir, "entiny-stack.json")?;
    let mut temp = path.clone().into_os_string();
    temp.push(".tmp");
    fs::write(&temp, serde_json::to_string_pretty(&state.0)? + "\n")?;
    fs::rename(&temp, &path)?;
    Ok(())
}

pub fn is_ancestor(dir: &Path, ancestor: &str, tip: &str) -> bool {
    git(dir, &["merge-base", "--is-ancestor", ancestor, tip]).is_ok()
}

pub fn rebasing(dir: &Path) -> Result<bool> {
    Ok(stack_file(dir, "rebase-merge")?.exists() || stack_file(dir, "rebase-apply")?.exists())
}

/// The base the branch really sits on, a finished rebase moves it before the next export.
pub fn current_base(dir: &Path, state: &State) -> Result<String> {
    match state.get("target") {
        Some(target) if is_ancestor(dir, target, BRANCH) => Ok(target.to_owned()),
        _ => state.base(),
    }
}

fn split_message(raw: &str) -> (String, Option<String>) {
    let raw = raw.strip_suffix('\n').unwrap_or(raw);
    let trailer = raw
        .rsplit_once('\n')
        .and_then(|(head, last)| Some((head, last.strip_prefix(TRAILER)?)));
    match trailer {
        Some((head, path)) => (
            head.strip_suffix('\n').unwrap_or(head).to_owned(),
            Some(path.trim().to_owned()),
        ),
        None => (raw.to_owned(), None),
    }
}

pub fn with_trailer(message: &str, path: &str) -> String {
    format!("{message}\n\n{TRAILER}{path}\n")
}

pub fn changes(dir: &Path, base: &str, tip: &str) -> Result<Vec<Change>> {
    let raw = command(
        dir,
        "git",
        &[
            "log",
            "--reverse",
            "--topo-order",
            "-z",
            "--format=%H%x00%P%x00%an%x00%ae%x00%aI%x00%B",
            &format!("{base}..{tip}"),
        ],
    )?;
    let mut parent = git(
        dir,
        &["rev-parse", "--verify", &format!("{base}^{{commit}}")],
    )?;
    let fields = raw.split('\0').collect::<Vec<_>>();
    fields
        .as_chunks::<6>()
        .0
        .iter()
        .map(|[commit, parents, name, email, date, body]| {
            if *parents != parent {
                return Err("The patch stack must be a linear chain over its base".into());
            }
            parent = (*commit).to_owned();
            let (message, path) = split_message(body);
            Ok(Change {
                commit: (*commit).to_owned(),
                path,
                metadata: Metadata {
                    author: format!("{name} {email}"),
                    date: (*date).to_owned(),
                    message,
                },
            })
        })
        .collect()
}

pub fn generate_patches(dir: &Path, changes: &[Change]) -> Result<Vec<String>> {
    let input = changes
        .iter()
        .map(|change| format!("{}\n", change.commit))
        .collect::<String>();
    let format = format!("--format={MARKER}%H");
    let output = run(
        dir,
        "git",
        &[
            "diff-tree",
            "--stdin",
            "--always",
            "-r",
            "-p",
            "--binary",
            "--abbrev=10",
            "--no-renames",
            "--no-ext-diff",
            "--no-textconv",
            "--submodule=short",
            "--ignore-submodules=none",
            &format,
        ],
        &[],
        Some(input.as_bytes()),
    )?;
    let mut patches: Vec<String> = Vec::new();
    for line in output.split_inclusive('\n') {
        if let Some(commit) = line.strip_prefix(MARKER) {
            if changes.get(patches.len()).map(|c| c.commit.as_str()) != Some(commit.trim_end()) {
                return Err("git diff-tree returned commits out of order".into());
            }
            patches.push(String::new());
            continue;
        }
        let Some(patch) = patches.last_mut() else {
            return Err("git diff-tree returned output before a commit".into());
        };
        if !patch.is_empty() || line != "\n" {
            patch.push_str(line);
        }
    }
    if patches.len() != changes.len() {
        return Err("git diff-tree skipped part of the stack".into());
    }
    Ok(patches)
}

pub fn apply_patch(
    root: &Path,
    repo_dir: &Path,
    path: &str,
    index: Option<&Path>,
    profile: Profile,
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
    if profile.rewrites(path) {
        let input = without_plugins(&read(&patch)?)?;
        args.extend(["--recount", "-"]);
        run(repo_dir, "git", &args, &env, Some(input.as_bytes()))?;
        return Ok(());
    }
    let patch = patch.to_string_lossy();
    args.push(&patch);
    run(repo_dir, "git", &args, &env, None)?;
    Ok(())
}

fn without_plugins(patch: &str) -> Result<String> {
    let input = patch.replace("\r\n", "\n");
    let input = input.replace(
        "     public void processDeletedMessages(ArrayList<Integer> markAsDeletedMessages, long channelId, boolean sent) {",
        "     private void processDeletedMessages(ArrayList<Integer> markAsDeletedMessages, long channelId, boolean sent) {",
    );
    let documents = Regex::new(
        r"(?m)^ +\(p, op, u, c, e, did, reply, top, q, n, date, args\) -> prepareSendingDocuments\(.*\n",
    )?;
    let input = documents.replace(&input, "");
    let hooks = Regex::new(
        r"(?m)^ +(?:if \(desu\.inugram\.helpers\.plugins\.telegram\.PluginCompose\.interceptParams\(|desu\.inugram\.helpers\.plugins\.telegram\.PluginRpc\.bindOptimisticMessages?\().*\n",
    )?;
    let input = hooks.replace_all(&input, "");
    let forward = Regex::new(
        r"(?m)^ +if \(desu\.inugram\.helpers\.plugins\.telegram\.PluginCompose\.interceptForward\(.*$",
    )?;
    let input = forward.replace(&input, "         if (messages == null || messages.isEmpty()) {");
    let input = input.replace(
        concat!(
            "             } else if (chatMode == inu_MODE_PLUGIN_HISTORY) {\n",
            "                 desu.inugram.helpers.plugins.ui.PluginChatHistory.load(this, lastLoadIndex++, false);\n",
        ),
        "",
    );
    let input = input.replace(
        concat!(
            "         if (chatMode == inu_MODE_PLUGIN_HISTORY) {\n",
            "             desu.inugram.helpers.plugins.ui.PluginChatHistory.realMessages(fmessages);\n",
            "+        } else if (isFeedSearch()) {\n",
            "+            desu.inugram.helpers.feed.FeedMessageUtils.resolveForForward(currentAccount, fmessages);\n",
            "         }\n",
        ),
        concat!(
            "+        if (isFeedSearch()) {\n",
            "+            desu.inugram.helpers.feed.FeedMessageUtils.resolveForForward(currentAccount, fmessages);\n",
            "+        }\n",
        ),
    );
    let call = Regex::new(
        r"desu\.inugram\.helpers\.plugins\.telegram\.PluginTextEntities\.apply\(this, text, (addEntitiesToText\(.*\))\);",
    )?;
    let spans = Regex::new(
        r"(?m)^ .*PluginTextEntities\.Span.*\n^ .*PluginTextEntities\.Span.*\n^ +if \(span\.url != null\) \{\n",
    )?;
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

#[cfg(test)]
mod pluginless_tests {
    use super::*;

    #[test]
    fn pluginless_context_preserves_features() -> Result<()> {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../patches");
        for (path, expected) in [
            ("privacy/ghost-live-anonymous.patch", "GhostScheduleHelper.dispatchMessages"),
            ("privacy/ghost-share-order.patch", "final boolean inu_unscheduled"),
            ("chat/rich-forward.patch", "RichCopyHelper.interceptForward"),
            ("feed/custom-feed.patch", "+        if (isFeedSearch()) {\n+            desu.inugram.helpers.feed.FeedMessageUtils.resolveForForward(currentAccount, fmessages);\n+        }"),
            ("media/rename-documents.patch", "DocumentRenameHelper.prepare"),
        ] {
            assert!(Profile::Pluginless.rewrites(path));
            assert!(!Profile::Plugins.rewrites(path));
            let patch = without_plugins(&read(&root.join(path))?)?;
            assert!(patch.contains(expected), "{path}");
            assert!(!patch.contains("helpers.plugins."), "{path}");
            assert!(!patch.contains("inu_MODE_PLUGIN_HISTORY"), "{path}");
            assert!(!patch.contains("-> prepareSendingDocuments("), "{path}");
        }
        Ok(())
    }
}
