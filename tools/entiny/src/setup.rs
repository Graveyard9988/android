use crate::{
    Result, config, generate_tl, grants, icons, import,
    links::{ensure_exclude, link_fork_source},
    native_deps,
    patch_stack::{self as stack, command, git, jj},
    repo::{self, step, success},
};
use std::{fs, path::Path, process::Command};

fn has_repo(dir: &Path) -> bool {
    dir.join(".git").exists()
}

fn text(path: &Path) -> String {
    path.to_string_lossy().into_owned()
}

fn configure_line_endings(dir: &Path) -> Result<()> {
    for (key, value) in [
        ("core.autocrlf", "false"),
        ("core.eol", "lf"),
        ("core.longpaths", "true"),
    ] {
        command(dir, "git", &["config", key, value])?;
    }
    Ok(())
}

fn ensure_upstream_remote(dir: &Path) -> Result<()> {
    let remotes = command(dir, "git", &["remote"])?;
    let has = |name: &str| remotes.lines().any(|line| line.trim() == name);
    if has("upstream") {
        return Ok(());
    }
    if has("origin") {
        step("Renaming origin remote to upstream");
        command(dir, "git", &["remote", "rename", "origin", "upstream"])?;
        return Ok(());
    }
    step("Adding upstream remote");
    command(
        dir,
        "git",
        &["remote", "add", "upstream", config::UPSTREAM_URL],
    )?;
    Ok(())
}

fn ensure_empty_target(dir: &Path) -> Result<()> {
    if !dir.exists() {
        return Ok(());
    }
    let entries = repo::names(dir)?;
    if !entries.is_empty() && !entries.iter().any(|(name, _)| name == ".git") {
        return Err(format!("Target exists and is not empty: {}", dir.display()).into());
    }
    Ok(())
}

fn clone_upstream(root: &Path, target: &Path, commit: &str, shallow: bool) -> Result<()> {
    ensure_empty_target(target)?;
    if shallow {
        step(&format!(
            "Fetching upstream {commit} into {}",
            target.display()
        ));
        fs::create_dir_all(target)?;
        let steps: [&[&str]; 4] = [
            &["init", "-q"],
            &["remote", "add", "upstream", config::UPSTREAM_URL],
            &["fetch", "--depth", "1", "upstream", commit],
            &["checkout", "FETCH_HEAD"],
        ];
        for args in steps {
            command(target, "git", args)?;
        }
        return Ok(());
    }
    if has_repo(target) {
        step(&format!(
            "Reusing existing checkout in {}",
            target.display()
        ));
    } else {
        step(&format!("Cloning upstream into {}", target.display()));
        let status = Command::new("git")
            .current_dir(root)
            .args(["clone", "-c", "core.autocrlf=false", "-c", "core.eol=lf"])
            .arg(config::UPSTREAM_URL)
            .arg(target)
            .status()?;
        if !status.success() {
            return Err(format!("git clone failed ({status})").into());
        }
    }
    configure_line_endings(target)?;
    ensure_upstream_remote(target)?;
    step(&format!("Checking out {commit}"));
    command(target, "git", &["checkout", commit])?;
    Ok(())
}

fn prepare_pluginless(root: &Path, source: &Path, target: &Path, tip: &str) -> Result<()> {
    let marker = target.join(".git/entiny-build-checkout");
    if !marker.exists() {
        if target.exists() {
            return Err(format!(
                "Build checkout already exists without a setup marker: {}",
                target.display()
            )
            .into());
        }
        git(
            root,
            &[
                "clone",
                "--shared",
                "--no-checkout",
                "-c",
                "core.autocrlf=false",
                "-c",
                "core.eol=lf",
                "-c",
                "core.longpaths=true",
                "--",
                &text(source),
                &text(target),
            ],
        )?;
        git(target, &["checkout", "--detach", tip])?;
        fs::write(&marker, "")?;
        return Ok(());
    }
    import::ensure_clean(target, "Build checkout has local edits")?;
    if git(target, &["rev-parse", "HEAD"])? != tip {
        git(target, &["checkout", "--detach", tip])?;
    }
    Ok(())
}

fn write_excluded(repo_dir: &Path, name: &str, contents: &str) -> Result<bool> {
    ensure_exclude(repo_dir, name)?;
    let target = repo_dir.join(name);
    if fs::read(&target).is_ok_and(|current| current == contents.as_bytes()) {
        return Ok(false);
    }
    fs::write(&target, contents)?;
    Ok(true)
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let flag = |name: &str| args.iter().any(|a| a == name);
    let force = flag("--force");
    let ci = flag("--ci");
    let no_submodules = flag("--no-submodules");
    let pluginless = flag("--pluginless");
    let stack_dir = root.join("worktree");
    let worktree = if pluginless {
        root.join("worktree-pluginless")
    } else {
        stack_dir.clone()
    };
    let excluded: &[&str] = if pluginless { &[config::LSPLANT] } else { &[] };
    let commit = repo::pinned_upstream(root)?;
    let mut patches = stack::read_manifest(root)?;

    if ci {
        if has_repo(&worktree) {
            return Err(format!("--ci needs a fresh worktree: {}", worktree.display()).into());
        }
        clone_upstream(root, &worktree, &commit, true)?;
        for entry in patches.keys() {
            if pluginless && entry == "feature/plugins.patch" {
                continue;
            }
            step(&format!("Applying {entry}"));
            stack::apply_patch(root, &worktree, entry, None, pluginless)?;
        }
    } else {
        if has_repo(&stack_dir) {
            step(&format!("Reusing stack in {}", stack_dir.display()));
            configure_line_endings(&stack_dir)?;
            ensure_upstream_remote(&stack_dir)?;
        } else {
            clone_upstream(root, &stack_dir, &commit, false)?;
        }
        let object = format!("{commit}^{{commit}}");
        if git(&stack_dir, &["cat-file", "-e", &object]).is_err() {
            command(&stack_dir, "git", &["fetch", "upstream", &commit])?;
        }
        import::setup_stack(root, &stack_dir, &commit, &patches, force)?;
        if jj(
            &stack_dir,
            &[
                "--ignore-working-copy",
                "log",
                "-r",
                "conflicts() & (::inugram | @)",
                "--count",
            ],
        )? != "0"
        {
            return Err("Resolve Jujutsu stack conflicts before preparing the workspace".into());
        }
        if pluginless {
            patches.shift_remove("feature/plugins.patch");
            let commits = import::import_commits(root, &stack_dir, &commit, &patches, true)?;
            let tip = commits.last().map_or(commit.as_str(), String::as_str);
            prepare_pluginless(root, &stack_dir, &worktree, tip)?;
        }
    }

    let mut changed = write_excluded(
        &worktree,
        "inu-build.properties",
        &format!("inu.pluginless={pluginless}\n"),
    )?;
    changed |= write_excluded(
        &worktree,
        "CACHEDIR.TAG",
        "Signature: 8a477f597d28d172789f06886806bc55\n\
         # This file is a cache directory tag created by inugram setup.\n\
         # For information about cache directory tags, see:\n\
         #\thttps://bford.info/cachedir/\n",
    )?;
    if !no_submodules {
        changed |= native_deps::sync_submodules(root, &worktree, excluded, ci)?;
        changed |= native_deps::apply_submodule_patches(root, &worktree, excluded)?;
    }
    changed |= native_deps::prepare_vendored_crates(root)?;
    native_deps::ensure_adguard_filter(root)?;
    ensure_exclude(&worktree, ".kotlin")?;
    ensure_exclude(&worktree, ".cxx")?;
    let ignore = |submodule: &str| {
        let key = format!("submodule.{submodule}.ignore");
        command(&worktree, "git", &["config", &key, "dirty"])
    };
    if !pluginless {
        ignore(config::LSPLANT)?;
    }
    ignore(config::WALLET)?;
    changed |= link_fork_source(root, &worktree, pluginless)?;
    changed |= icons::generate(root, &worktree)?;
    if !pluginless {
        changed |= generate_tl::generate(root, None)?;
        changed |= grants::generate(root)?;
    }
    success(if changed {
        "Setup complete"
    } else {
        "Up to date"
    });
    Ok(true)
}
