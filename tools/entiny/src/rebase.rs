use crate::{
    Result, import,
    patch_stack::{self as stack, git},
    repo::{step, success, warn},
};
use std::{path::Path, process::Command};

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let Some(target) = args.first().filter(|t| !t.is_empty()) else {
        return Err("New upstream commit or 'latest' required".into());
    };
    let dir = root.join(crate::config::Profile::Plugins.checkout());
    stack::require_canonical_repo(&dir)?;
    let Some(mut state) = stack::read_state(&dir)? else {
        return Err("Run cargo entiny setup first".into());
    };
    if stack::rebasing(&dir)? {
        return Err("A rebase is already in progress".into());
    }
    import::ensure_clean(&dir, "Save your changes before rebasing", false)?;
    let base = stack::current_base(&dir, &state)?;
    if stack::changes(&dir, &base, stack::BRANCH)?.is_empty() {
        return Err("The stack is empty".into());
    }
    step("Fetching upstream");
    git(&dir, &["fetch", "upstream"])?;
    let wanted = if target == "latest" {
        "upstream/HEAD"
    } else {
        target
    };
    let commit = git(
        &dir,
        &["rev-parse", "--verify", &format!("{wanted}^{{commit}}")],
    )?;
    if stack::is_ancestor(&dir, &commit, &base) {
        return Err(format!("{commit} is not newer than the current base").into());
    }
    step(&format!("Rebasing stack onto {commit}"));
    state.set("base", &base);
    state.set("target", &commit);
    stack::write_state(&dir, &state)?;
    let status = Command::new("git")
        .current_dir(&dir)
        .args([
            "rebase",
            "--empty=stop",
            "--no-autosquash",
            "--no-update-refs",
            "--onto",
            &commit,
            &base,
            stack::BRANCH,
        ])
        .status()?;
    if !status.success() {
        if !stack::rebasing(&dir)? {
            return Err(format!("git rebase failed ({status})").into());
        }
        warn(
            "Resolve the files listed by cargo entiny rebase-conflicts, run git rebase --continue, then cargo entiny export",
        );
        return Ok(false);
    }
    success(&format!(
        "Rebased onto {commit}. Run cargo entiny export to publish the new base."
    ));
    Ok(true)
}
