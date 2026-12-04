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

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let revision = args.first();
    let base = revision.map_or_else(|| "HEAD".to_string(), |r| format!("{r}^"));
    // entiny: hunk headers carry line numbers that shift on every re-export
    let header = Regex::new(r"(?m)^@@ -[0-9,]+ \+[0-9,]+ @@")?;
    let mut diff = vec!["diff", "--name-only", "--diff-filter=da", base.as_str()];
    diff.extend(revision.map(String::as_str));
    diff.extend(["--", "patches/*.patch"]);
    let names = command(root, "git", &diff)?;
    let names = names
        .split('\n')
        .filter(|n| !n.is_empty())
        .collect::<Vec<_>>();
    let mut content = Vec::new();
    let mut context = Vec::new();
    for &name in &names {
        let current = match revision {
            Some(r) => command(root, "git", &["show", &format!("{r}:{name}")])?,
            None => read(&root.join(name))?,
        };
        let old = command(root, "git", &["show", &format!("{base}:{name}")])?;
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
