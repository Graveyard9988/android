use crate::{
    Result,
    patch_stack::command,
    repo::{paint_err, read},
};
use regex::Regex;
use std::path::Path;

fn changed_lines(patch: &str) -> Vec<(&str, &str)> {
    let mut out = Vec::new();
    let mut file = "";
    let mut in_hunk = false;
    for line in patch.split('\n') {
        if let Some(path) = line.strip_prefix("+++ b/") {
            file = path;
            in_hunk = false;
        } else if line.starts_with("@@") {
            in_hunk = true;
        } else if in_hunk && (line.starts_with('+') || line.starts_with('-')) {
            out.push((file, line));
        } else if line.starts_with("diff --git ") {
            in_hunk = false;
        }
    }
    out
}

pub fn run(root: &Path) -> Result<bool> {
    // entiny: hunk headers carry line numbers that shift on every re-export
    let header = Regex::new(r"(?m)^@@ -[0-9,]+ \+[0-9,]+ @@")?;
    let names = command(
        root,
        "git",
        &["diff", "--name-only", "--", "patches/*.patch"],
    )?;
    let names = names
        .split('\n')
        .filter(|n| !n.is_empty())
        .collect::<Vec<_>>();
    let mut content = Vec::new();
    let mut context = Vec::new();
    for &name in &names {
        let path = root.join(name);
        if !path.exists() {
            continue;
        }
        let current = read(&path)?;
        let old = command(root, "git", &["show", &format!("HEAD:{name}")])?;
        if header.replace_all(&old, "@@") == header.replace_all(&current, "@@") {
            continue;
        }
        if changed_lines(&old) == changed_lines(&current) {
            context.push(name);
        } else {
            content.push(name);
        }
    }
    for (label, group) in [("content changed", &content), ("context moved", &context)] {
        if group.is_empty() {
            continue;
        }
        eprintln!("{} {label} ({})", paint_err("34", "==>"), group.len());
        for name in group {
            println!("{name}");
        }
    }
    eprintln!(
        "{} {} content, {} context-only of {} changed patches",
        paint_err("34", "==>"),
        content.len(),
        context.len(),
        names.len()
    );
    Ok(true)
}
