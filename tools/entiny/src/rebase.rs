use crate::{
    Result,
    patch_stack::{self as stack, git, jj},
    repo::{step, success, warn},
};
use std::path::Path;

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let Some(target) = args.first().filter(|t| !t.is_empty()) else {
        return Err("New upstream commit or 'latest' required".into());
    };
    let dir = root.join("worktree");
    let backend = stack::git_backend(&dir)?;
    let Some(mut state) = stack::read_state(&backend)? else {
        return Err("Run cargo entiny setup first".into());
    };
    let conflicts = |base: &str| {
        let revset = format!("({base}..{}) & conflicts()", stack::BOOKMARK);
        jj(
            &dir,
            &["--ignore-working-copy", "log", "-r", &revset, "--count"],
        )
    };
    let base = state.base()?;
    if conflicts(&base)? != "0" {
        return Err("Resolve the existing stack conflicts first".into());
    }
    if jj(&dir, &["log", "-r", "@", "--no-graph", "-T", "empty"])? != "true" {
        return Err("Save your current change before rebasing".into());
    }
    let changes = stack::changes(&dir, &base, stack::BOOKMARK)?;
    let Some(first) = changes.first() else {
        return Err("The stack is empty".into());
    };
    step("Fetching upstream");
    git(&backend, &["fetch", "upstream"])?;
    let wanted = if target == "latest" {
        "upstream/HEAD"
    } else {
        target
    };
    let commit = git(
        &backend,
        &["rev-parse", "--verify", &format!("{wanted}^{{commit}}")],
    )?;
    step(&format!("Rebasing stack onto {commit}"));
    jj(&dir, &["rebase", "-s", &first.commit, "-o", &commit])?;
    state.set("base", &commit);
    stack::write_state(&backend, &state)?;
    if conflicts(&commit)? != "0" {
        warn(
            "Resolve conflicts listed by jj log -r \"roots(conflicts() & ::inugram)\", then run cargo entiny export",
        );
        return Ok(false);
    }
    success(&format!(
        "Rebased onto {commit}. Run cargo entiny export to publish the new base."
    ));
    Ok(true)
}
