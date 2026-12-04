use crate::{
    Result,
    repo::{self, read},
};
use regex::Regex;
use std::{fs, path::Path};

struct Entry<'a> {
    key: String,
    lines: Vec<&'a str>,
}

struct Rules {
    string: Regex,
    comment: Regex,
}

fn sort(rules: &Rules, path: &Path, raw: &str) -> Result<String> {
    let eol = if raw.contains("\r\n") { "\r\n" } else { "\n" };
    let normalized = raw.replace("\r\n", "\n");
    let lines = normalized.split('\n').collect::<Vec<_>>();
    let open = lines.iter().position(|l| l.trim() == "<resources>");
    let close = lines.iter().rposition(|l| *l == "</resources>");
    let (Some(open), Some(close)) = (open, close) else {
        return Err(format!("{}: no <resources> block", path.display()).into());
    };

    let mut entries: Vec<Entry> = Vec::new();
    let mut pending = Vec::new();
    let mut inside = false;
    for &line in lines.get(open + 1..close).unwrap_or_default() {
        if inside {
            if let Some(entry) = entries.last_mut() {
                entry.lines.push(line);
            }
            inside = !line.contains("</string>");
        } else if let Some(found) = rules.string.captures(line) {
            let mut block = std::mem::take(&mut pending);
            block.push(line);
            entries.push(Entry {
                key: found[1].to_string(),
                lines: block,
            });
            inside = !line.contains("</string>");
        } else if line.trim().is_empty() {
            continue;
        } else if rules.comment.is_match(line) {
            pending.push(line);
        } else {
            let shown = line.trim().chars().take(80).collect::<String>();
            return Err(format!(
                "{}: unsupported line, sort by hand first: {shown}",
                path.display()
            )
            .into());
        }
    }
    if !pending.is_empty() {
        return Err(format!("{}: trailing comment without a string", path.display()).into());
    }
    entries.sort_by(|a, b| {
        a.key
            .to_lowercase()
            .cmp(&b.key.to_lowercase())
            .then_with(|| a.key.cmp(&b.key))
    });

    let out = lines[..=open]
        .iter()
        .copied()
        .chain(entries.iter().flat_map(|e| e.lines.iter().copied()))
        .chain(lines[close..].iter().copied())
        .collect::<Vec<_>>();
    Ok(out.join("\n").replace('\n', eol))
}

pub fn run(root: &Path, check: bool) -> Result<bool> {
    let rules = Rules {
        string: Regex::new(r#"^\s*<string name="([^"]+)""#)?,
        comment: Regex::new(r"^\s*<!--.*-->\s*$")?,
    };
    let res = root.join("src/res");
    let mut unsorted = 0;
    for (dir, _) in repo::names(&res)? {
        if !dir.starts_with("values") {
            continue;
        }
        let path = res.join(&dir).join("strings_inu.xml");
        if !path.exists() {
            continue;
        }
        let raw = read(&path)?;
        let text = sort(&rules, &path, &raw)?;
        if text == raw {
            continue;
        }
        unsorted += 1;
        if check {
            println!("unsorted  {dir}/strings_inu.xml");
        } else {
            fs::write(&path, text)?;
            println!("sorted    {dir}/strings_inu.xml");
        }
    }
    if check {
        if unsorted > 0 {
            println!("\n{unsorted} file(s) not sorted, run: cargo entiny sort-strings");
            return Ok(false);
        }
        println!("ok all strings_inu.xml files are sorted");
    } else if unsorted == 0 {
        println!("ok already sorted");
    }
    Ok(true)
}
