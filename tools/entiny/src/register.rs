use crate::{
    Result,
    patch_stack::{self as stack, git, jj},
    repo,
};
use std::path::Path;

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let Some(path) = args.first().filter(|p| !p.is_empty()) else {
        return Err("Usage: cargo entiny patch entiny/<name>.patch [revision]".into());
    };
    let revision = args.get(1).map_or("@-", String::as_str);
    stack::validate_path(path)?;
    if !path.starts_with("entiny/") {
        return Err("New and taken-over patches belong in entiny/".into());
    }
    let dir = root.join("worktree");
    let backend = stack::git_backend(&dir)?;
    let Some(mut state) = stack::read_state(&backend)? else {
        return Err("Run cargo entiny setup first".into());
    };
    let base = state.base()?;
    let changes = stack::changes(&dir, &base, stack::BOOKMARK)?;
    let value = jj(
        &dir,
        &[
            "--ignore-working-copy",
            "log",
            "-r",
            revision,
            "--no-graph",
            "-T",
            r#"commit_id ++ " " ++ change_id ++ "\n""#,
        ],
    )?;
    let Some((commit, id)) = value.split_once(' ').filter(|(commit, id)| {
        repo::is_commit(commit) && !id.is_empty() && id.bytes().all(|b| b.is_ascii_lowercase())
    }) else {
        return Err("Expected exactly one change".into());
    };
    if changes
        .iter()
        .any(|c| c.id != id && state.name(&c.id) == Some(path))
    {
        return Err(format!("Patch already exists: {path}").into());
    }
    if !changes.iter().any(|c| c.id == id) {
        let tip = changes.last().map_or(base.as_str(), |c| &c.commit);
        if git(&backend, &["rev-list", "--parents", "-1", commit])? != format!("{commit} {tip}") {
            return Err("A new patch must directly follow the stack bookmark".into());
        }
        jj(
            &dir,
            &[
                "--ignore-working-copy",
                "bookmark",
                "set",
                stack::BOOKMARK,
                "-r",
                commit,
            ],
        )?;
    }
    state.set_name(id, path)?;
    stack::write_state(&backend, &state)?;
    Ok(true)
}
