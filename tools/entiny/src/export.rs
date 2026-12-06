use crate::{
    Result, patch_stack as stack,
    repo::{self, success},
};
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
        .unwrap_or(stack::BRANCH);
    if let Some(unknown) = args
        .iter()
        .find(|a| a.starts_with("--") && *a != "--check" && !a.starts_with("--tip="))
    {
        return Err(format!("Unknown export option: {unknown}").into());
    }
    let dir = match args.iter().find(|a| !a.starts_with("--")) {
        Some(path) => root.join(path),
        None => root.join(crate::config::Profile::Plugins.checkout()),
    };
    stack::require_canonical_repo(&dir)?;
    let base = repo::pinned_upstream(root)?;
    let Some(mut state) = stack::read_state(&dir)? else {
        return Err("Run cargo entiny setup to initialize the patch stack".into());
    };
    if stack::rebasing(&dir)? {
        return Err("Finish the rebase before exporting".into());
    }
    let state_base = stack::current_base(&dir, &state)?;
    let changes = stack::changes(&dir, &state_base, tip)?;
    if changes.is_empty() {
        return Err("Refusing to export an empty stack".into());
    }
    let diffs = stack::generate_patches(&dir, &changes)?;
    let mut manifest = stack::Manifest::new();
    let mut entries = Vec::new();
    for (change, diff) in changes.into_iter().zip(diffs) {
        let Some(path) = change.path else {
            return Err(format!(
                "No patch path on {} \"{}\". Use cargo entiny patch.",
                &change.commit[..12],
                change.metadata.message.lines().next().unwrap_or_default()
            )
            .into());
        };
        stack::validate_path(&path)?;
        if manifest.insert(path.clone(), change.metadata).is_some() {
            return Err(format!("Duplicate patch path: {path}").into());
        }
        entries.push((path, diff));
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
            "Patch files, manifest or base differ from the patch stack. Run cargo entiny export."
                .into(),
        );
    }

    for (path, patch) in &entries {
        let target = patches.join(path);
        if *patch != read_or_empty(&target)? {
            if check {
                return Err(format!("patches/{path} differs from the patch stack").into());
            }
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent)?;
            }
            fs::write(&target, patch)?;
        }
    }
    if !check {
        for path in &stale {
            fs::remove_file(patches.join(path))?;
        }
        fs::write(&manifest_path, &text)?;
        fs::write(root.join("upstream-commit"), format!("{state_base}\n"))?;
        state.set("base", &state_base);
        state.remove("target");
        state.set("published", &stack::fingerprint(root, &manifest, &text)?);
        stack::write_state(&dir, &state)?;
    }
    success(&format!(
        "{} {} patches",
        if check { "Verified" } else { "Exported" },
        entries.len()
    ));
    Ok(true)
}
