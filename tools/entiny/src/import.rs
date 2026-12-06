use crate::{
    Result,
    config::Profile,
    native_deps::TempDir,
    patch_stack::{self as stack, Manifest, State, git, run},
};
use serde_json::Map;
use std::{ffi::OsStr, path::Path};

pub fn import_commits(
    root: &Path,
    repo_dir: &Path,
    base: &str,
    patches: &Manifest,
    profile: Profile,
) -> Result<Vec<String>> {
    let temp = TempDir::new("entiny-patch-index-")?;
    let index = temp.0.join("index");
    let env = [("GIT_INDEX_FILE", index.as_os_str())];
    run(repo_dir, "git", &["read-tree", base], &env, None)?;
    let mut parent = base.to_owned();
    let mut commits = Vec::new();
    for (path, metadata) in patches.iter().filter(|(path, _)| profile.includes(path)) {
        stack::apply_patch(root, repo_dir, path, Some(&index), profile)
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
        let message = stack::with_trailer(&metadata.message, path);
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
    if stack::rebasing(repo_dir)? {
        return Err("Finish or abort the rebase before running setup".into());
    }
    let paths = patches.keys().collect::<Vec<_>>();
    let published = stack::fingerprint(root, patches, &stack::format_manifest(patches))?;
    if let Some(state) = stack::read_state(repo_dir)?.filter(|_| !force) {
        let same = stack::current_base(repo_dir, &state)? == base
            && state.get("published") == Some(&published)
            && {
                let changes = stack::changes(repo_dir, base, stack::BRANCH)?;
                changes.len() == paths.len()
                    && changes
                        .iter()
                        .zip(&paths)
                        .all(|(c, path)| c.path.as_deref() == Some(path.as_str()))
            };
        if !same {
            return Err(
                "Local stack differs from patches.toml. Export it or run setup --force.".into(),
            );
        }
        return Ok(());
    }

    ensure_clean(repo_dir, "Worktree must be clean before setup", false)?;
    let reference = format!("refs/heads/{}", stack::BRANCH);
    let existing = git(
        repo_dir,
        &["for-each-ref", "--format=%(objectname)", &reference],
    )?;
    if !existing.is_empty() {
        if !force {
            return Err(
                "Existing inugram branch has no stack metadata. Inspect it before running setup --force."
                    .into(),
            );
        }
        git(repo_dir, &["update-ref", "refs/entiny/backup", &existing])?;
    }
    let commits = import_commits(root, repo_dir, base, patches, Profile::Plugins)?;
    let tip = commits.last().map_or(base, String::as_str);
    git(repo_dir, &["checkout", "-B", stack::BRANCH, tip])?;
    let mut state = State(Map::new());
    state.set("base", base);
    state.set("published", &published);
    stack::write_state(repo_dir, &state)
}

pub fn ensure_clean(repo_dir: &Path, message: &str, untracked: bool) -> Result<()> {
    let untracked = if untracked {
        "--untracked-files=normal"
    } else {
        "--untracked-files=no"
    };
    let dirty = git(
        repo_dir,
        &[
            "status",
            "--porcelain",
            "--ignore-submodules=all",
            untracked,
        ],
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
