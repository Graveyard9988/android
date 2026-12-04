use crate::{
    Result,
    native_deps::TempDir,
    patch_stack::{self as stack, Manifest, State, git, jj, run},
};
use serde_json::{Map, Value};
use std::{ffi::OsStr, path::Path};

pub fn import_commits(
    root: &Path,
    repo_dir: &Path,
    base: &str,
    patches: &Manifest,
    pluginless: bool,
) -> Result<Vec<String>> {
    let temp = TempDir::new("entiny-patch-index-")?;
    let index = temp.0.join("index");
    let env = [("GIT_INDEX_FILE", index.as_os_str())];
    run(repo_dir, "git", &["read-tree", base], &env, None)?;
    let mut parent = base.to_owned();
    let mut commits = Vec::new();
    for (path, metadata) in patches {
        stack::apply_patch(root, repo_dir, path, Some(&index), pluginless)
            .map_err(|e| format!("Could not import {path}: {e}"))?;
        let tree = run(repo_dir, "git", &["write-tree"], &env, None)?;
        let (name, email) = metadata
            .author
            .rsplit_once(' ')
            .ok_or_else(|| format!("Invalid metadata for {path}"))?;
        let (name, email, date) = (
            OsStr::new(name),
            OsStr::new(email),
            OsStr::new(&metadata.date),
        );
        let identity = [
            ("GIT_INDEX_FILE", index.as_os_str()),
            ("GIT_AUTHOR_NAME", name),
            ("GIT_AUTHOR_EMAIL", email),
            ("GIT_AUTHOR_DATE", date),
            ("GIT_COMMITTER_NAME", name),
            ("GIT_COMMITTER_EMAIL", email),
            ("GIT_COMMITTER_DATE", date),
        ];
        let message = format!("{}\n", metadata.message);
        parent = run(
            repo_dir,
            "git",
            &[
                "-c",
                "commit.gpgsign=false",
                "commit-tree",
                tree.trim(),
                "-p",
                &parent,
                "-F",
                "-",
            ],
            &identity,
            Some(message.as_bytes()),
        )?
        .trim()
        .to_owned();
        commits.push(parent.clone());
    }
    Ok(commits)
}

pub fn setup_stack(
    root: &Path,
    repo_dir: &Path,
    base: &str,
    patches: &Manifest,
    force: bool,
) -> Result<()> {
    let paths = patches.keys().collect::<Vec<_>>();
    let published = stack::fingerprint(root, patches, &stack::format_manifest(patches))?;
    let state = stack::read_state(repo_dir)?;
    let initialized = repo_dir.join(".jj").exists();
    if let Some(state) = state.filter(|_| !force) {
        let same = state.base()? == base
            && state.0.get("published").and_then(Value::as_str) == Some(&published)
            && {
                let changes = stack::changes(repo_dir, base, stack::BOOKMARK)?;
                changes.len() == paths.len()
                    && changes
                        .iter()
                        .zip(&paths)
                        .all(|(c, path)| state.name(&c.id) == Some(path.as_str()))
            };
        if !same {
            return Err(
                "Local stack differs from patches.toml. Export it or run setup --force.".into(),
            );
        }
        return Ok(());
    }

    ensure_clean(repo_dir, "Worktree must be clean before setup")?;
    let reference = format!("refs/heads/{}", stack::BOOKMARK);
    let existing = git(
        repo_dir,
        &["for-each-ref", "--format=%(refname)", &reference],
    )?;
    if !existing.is_empty() && !force {
        return Err(
            "Existing inugram branch has no stack metadata. Inspect it before running setup --force."
                .into(),
        );
    }
    let commits = import_commits(root, repo_dir, base, patches, false)?;
    let tip = commits.last().map_or(base, String::as_str);

    if !initialized {
        if git(repo_dir, &["branch", "--show-current"])? != stack::BOOKMARK
            || git(repo_dir, &["rev-parse", "HEAD"])? != tip
        {
            git(repo_dir, &["checkout", "-B", stack::BOOKMARK, tip])?;
        }
        jj(repo_dir, &["git", "init", "--colocate"])?;
    } else {
        if force && jj(repo_dir, &["log", "-r", "@", "--no-graph", "-T", "empty"])? != "true" {
            return Err("Save the current Jujutsu change before running setup --force".into());
        }
        git(repo_dir, &["update-ref", &reference, tip])?;
        jj(repo_dir, &["git", "import"])?;
        jj(repo_dir, &["new", stack::BOOKMARK])?;
    }
    let changes = stack::changes(repo_dir, base, stack::BOOKMARK)?;
    if changes.len() != paths.len() || changes.iter().zip(&commits).any(|(c, id)| &c.commit != id) {
        return Err("Imported Jujutsu history differs from patches.toml".into());
    }
    let names = changes
        .iter()
        .zip(&paths)
        .map(|(c, path)| (c.id.clone(), Value::from(path.as_str())))
        .collect::<Map<_, _>>();
    let mut state = State(Map::new());
    state.set("base", base);
    state.set("published", &published);
    state.0.insert("names".to_owned(), Value::Object(names));
    stack::write_state(repo_dir, &state)
}

pub fn ensure_clean(repo_dir: &Path, message: &str) -> Result<()> {
    let dirty = git(
        repo_dir,
        &["status", "--porcelain", "--ignore-submodules=all"],
    )?;
    let staged = git(
        repo_dir,
        &[
            "diff",
            "--cached",
            "--name-only",
            "--ignore-submodules=none",
        ],
    )?;
    if dirty.is_empty() && staged.is_empty() {
        return Ok(());
    }
    let detail = if dirty.is_empty() { staged } else { dirty };
    Err(format!("{message}:\n{detail}").into())
}
