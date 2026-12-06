use crate::{
    Result, config,
    patch_stack::{self as stack, git, run as execute},
};
use std::{ffi::OsStr, path::Path};

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let Some(path) = args.first().filter(|p| !p.is_empty()) else {
        return Err("Usage: cargo entiny patch <area>/<name>.patch [revision]".into());
    };
    let revision = args.get(1).map_or("HEAD", String::as_str);
    stack::validate_path(path)?;
    let (area, _) = path.split_once('/').expect("validated patch path");
    if area != "entiny" && !config::AREAS.contains(&area) {
        return Err(format!("Unknown patch area: {area}").into());
    }
    let dir = root.join(crate::config::Profile::Plugins.checkout());
    stack::require_canonical_repo(&dir)?;
    let Some(state) = stack::read_state(&dir)? else {
        return Err("Run cargo entiny setup first".into());
    };
    if stack::rebasing(&dir)? {
        return Err("Finish the rebase first".into());
    }
    let commit = git(
        &dir,
        &["rev-parse", "--verify", &format!("{revision}^{{commit}}")],
    )?;
    let base = stack::current_base(&dir, &state)?;
    let changes = stack::changes(&dir, &base, stack::BRANCH)?;
    let Some(at) = changes.iter().position(|c| c.commit == commit) else {
        return Err("Commit it on the inugram branch first".into());
    };
    if changes
        .iter()
        .any(|c| c.commit != commit && c.path.as_deref() == Some(path))
    {
        return Err(format!("Patch already exists: {path}").into());
    }
    let tip = &changes[changes.len() - 1].commit;
    let mut parent = git(&dir, &["rev-parse", &format!("{commit}^")])?;
    // entiny: only messages change, so the commits are rebuilt on the same trees and no file is touched
    for (index, change) in changes.iter().enumerate().skip(at) {
        let raw = git(
            &dir,
            &[
                "log",
                "-1",
                "--format=%T%x00%cn%x00%ce%x00%cI%x00%B",
                &change.commit,
            ],
        )?;
        let fields = raw.splitn(5, '\0').collect::<Vec<_>>();
        let [tree, name, email, date, body] = fields[..] else {
            return Err(format!("Could not read {}", change.commit).into());
        };
        let message = if index == at {
            stack::with_trailer(&change.metadata.message, path)
        } else {
            format!("{body}\n")
        };
        let metadata = &change.metadata;
        let (author, mail) = metadata
            .author
            .rsplit_once(' ')
            .ok_or("Commit has no author email")?;
        let identity = [
            ("GIT_AUTHOR_NAME", OsStr::new(author)),
            ("GIT_AUTHOR_EMAIL", OsStr::new(mail)),
            ("GIT_AUTHOR_DATE", OsStr::new(&metadata.date)),
            ("GIT_COMMITTER_NAME", OsStr::new(name)),
            ("GIT_COMMITTER_EMAIL", OsStr::new(email)),
            ("GIT_COMMITTER_DATE", OsStr::new(date)),
        ];
        parent = execute(
            &dir,
            "git",
            &[
                "-c",
                "commit.gpgsign=false",
                "commit-tree",
                tree,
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
    }
    let reference = format!("refs/heads/{}", stack::BRANCH);
    git(&dir, &["update-ref", &reference, &parent, tip])?;
    Ok(true)
}
