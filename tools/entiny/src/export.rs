use crate::{
    Result,
    patch_stack::{self as stack, git, jj},
    repo::{self, success},
};
use serde_json::{Map, Value, json};
use std::{fs, io::ErrorKind, path::Path};

fn read_or_empty(path: &Path) -> Result<String> {
    match fs::read(path) {
        Ok(bytes) => Ok(String::from_utf8_lossy(&bytes).into_owned()),
        Err(error) if error.kind() == ErrorKind::NotFound => Ok(String::new()),
        Err(error) => Err(format!("{}: {error}", path.display()).into()),
    }
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let check = args.iter().any(|a| a == "--check");
    let tip = args
        .iter()
        .find_map(|a| a.strip_prefix("--tip="))
        .unwrap_or(stack::BOOKMARK);
    if let Some(unknown) = args
        .iter()
        .find(|a| a.starts_with("--") && *a != "--check" && !a.starts_with("--tip="))
    {
        return Err(format!("Unknown export option: {unknown}").into());
    }
    let dir = match args.iter().find(|a| !a.starts_with("--")) {
        Some(path) => root.join(path),
        None => root.join("worktree"),
    };
    let backend = stack::git_backend(&dir)?;
    let base = repo::pinned_upstream(root)?;
    let Some(mut state) = stack::read_state(&backend)? else {
        return Err("Run cargo entiny setup to initialize the Jujutsu stack".into());
    };
    let state_base = state.base()?;
    let conflicts = format!("({state_base}..{tip}) & conflicts()");
    if jj(
        &dir,
        &["--ignore-working-copy", "log", "-r", &conflicts, "--count"],
    )? != "0"
    {
        return Err("Resolve every stack conflict before exporting".into());
    }
    let changes = stack::changes(&dir, &state_base, tip)?;
    let Some(head) = changes.last() else {
        return Err("Refusing to export an empty stack".into());
    };
    let mut commits = stack::commit_metadata(&backend, &state_base, &head.commit)?;
    let mut manifest = stack::Manifest::new();
    let mut entries = Vec::new();
    for change in &changes {
        let Some(path) = state.name(&change.id) else {
            return Err(format!(
                "No patch path registered for {}. Use cargo entiny patch.",
                change.id
            )
            .into());
        };
        stack::validate_path(path)?;
        if manifest.contains_key(path) {
            return Err(format!("Duplicate patch path: {path}").into());
        }
        let Some(metadata) = commits.swap_remove(&change.commit) else {
            return Err(format!("Missing commit metadata for {path}").into());
        };
        manifest.insert(path.to_owned(), metadata);
        entries.push((path.to_owned(), change.commit.clone()));
    }

    let patches = root.join("patches");
    let manifest_path = root.join("patches.toml");
    let text = stack::format_manifest(&manifest);
    let mut stale = Vec::new();
    for (group, kind) in repo::names(&patches)? {
        if !kind.is_dir() {
            continue;
        }
        for (name, _) in repo::names(&patches.join(&group))? {
            let path = format!("{group}/{name}");
            if name.ends_with(".patch") && !manifest.contains_key(&path) {
                stale.push(path);
            }
        }
    }
    if check && (!stale.is_empty() || base != state_base || read_or_empty(&manifest_path)? != text)
    {
        return Err(
            "Patch files, manifest or base differ from the Jujutsu stack. Run cargo entiny export."
                .into(),
        );
    }

    let cache_path = stack::stack_file(&backend, "inu-jj-export-cache.json")?;
    // entiny: same version string as the typescript export, so both read one cache
    let version = format!(
        "1 {} {}",
        jj(&dir, &["--version"])?,
        git(&backend, &["--version"])?
    );
    let previous = read_or_empty(&cache_path)?;
    let previous: Value = serde_json::from_str(if previous.is_empty() { "{}" } else { &previous })?;
    let cache = previous
        .get("entries")
        .filter(|_| previous.get("version").and_then(Value::as_str) == Some(&version));
    let binary = stack::needs_git_diff()?;
    let mut next = Map::new();
    for (path, commit) in &entries {
        let target = patches.join(path);
        let current = read_or_empty(&target)?;
        let cached = cache.and_then(|c| c.get(path));
        if let Some(cached) = cached
            && cached.get("commit").and_then(Value::as_str) == Some(commit)
            && cached.get("hash").and_then(Value::as_str)
                == Some(&stack::sha256(current.as_bytes()))
            && !binary.is_match(&current)
        {
            next.insert(path.clone(), cached.clone());
            continue;
        }
        let patch = stack::generate_patch(&dir, &backend, commit, &binary)?;
        if patch != current {
            if check {
                return Err(format!("patches/{path} differs from the Jujutsu stack").into());
            }
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent)?;
            }
            fs::write(&target, &patch)?;
        }
        next.insert(
            path.clone(),
            json!({ "commit": commit, "hash": stack::sha256(patch.as_bytes()) }),
        );
    }
    if !check {
        for path in &stale {
            fs::remove_file(patches.join(path))?;
        }
        fs::write(&manifest_path, &text)?;
        fs::write(root.join("upstream-commit"), format!("{state_base}\n"))?;
        fs::write(
            &cache_path,
            json!({ "version": version, "entries": next }).to_string(),
        )?;
        state.set("published", &stack::fingerprint(root, &manifest, &text)?);
        stack::write_state(&backend, &state)?;
    }
    success(&format!(
        "{} {} Jujutsu patches",
        if check { "Verified" } else { "Exported" },
        entries.len()
    ));
    Ok(true)
}
