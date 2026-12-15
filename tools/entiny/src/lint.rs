use crate::{
    Result,
    patch_stack::read_manifest,
    repo::{paint, read, success, warn},
};
use indexmap::{IndexMap, IndexSet};
use regex::Regex;
use std::{
    collections::{BTreeSet, HashSet},
    path::Path,
};

enum Kind {
    Context,
    Add,
    Delete(i64),
}

struct Hunk {
    old_start: i64,
    old_count: i64,
    new_count: i64,
    changes: Vec<Kind>,
}

type Counts<'a> = IndexMap<(&'a str, &'a str), usize>;
type Overwrites<'a> = IndexMap<(usize, usize), IndexMap<&'a str, IndexSet<i64>>>;

#[derive(Default)]
struct Delta<'a> {
    added: Counts<'a>,
    deleted: Counts<'a>,
    files: BTreeSet<&'a str>,
    lines: usize,
}

impl Delta<'_> {
    fn cancel_shared_lines(&mut self) {
        self.added.retain(|key, added| {
            let Some(deleted) = self.deleted.get_mut(key) else {
                return true;
            };
            let shared = (*added).min(*deleted);
            *added -= shared;
            *deleted -= shared;
            *added > 0
        });
        self.deleted.retain(|_, count| *count > 0);
        self.lines = self.added.values().chain(self.deleted.values()).sum();
    }

    fn reverts(&self, earlier: &Self) -> bool {
        earlier.lines > 0
            && contains(&self.deleted, &earlier.added)
            && contains(&self.added, &earlier.deleted)
    }
}

struct Rules {
    header: Regex,
    old_path: Regex,
    new_path: Regex,
    hunk: Regex,
}

impl Rules {
    fn new() -> Result<Self> {
        Ok(Self {
            header: Regex::new(r"(?mR)^diff --git .+$")?,
            old_path: Regex::new(r"(?mR)^--- (.+)$")?,
            new_path: Regex::new(r"(?mR)^\+\+\+ (.+)$")?,
            hunk: Regex::new(r"^@@ -([0-9]+)(?:,([0-9]+))? \+([0-9]+)(?:,([0-9]+))? @@")?,
        })
    }

    fn normalize(raw: &str) -> Option<&str> {
        let value = raw.split('\t').next().unwrap_or_default().trim();
        if value.is_empty() || value == "/dev/null" {
            return None;
        }
        if value.starts_with("\"a/") || value.starts_with("\"b/") {
            return Some(value.get(3..value.len() - 1).unwrap_or_default());
        }
        Some(
            value
                .strip_prefix("a/")
                .or_else(|| value.strip_prefix("b/"))
                .unwrap_or(value),
        )
    }

    fn files<'a>(&self, patch: &'a str) -> Vec<(&'a str, &'a str)> {
        let starts = self
            .header
            .find_iter(patch)
            .map(|m| m.start())
            .collect::<Vec<_>>();
        let mut files = Vec::new();
        for (i, &start) in starts.iter().enumerate() {
            let end = starts.get(i + 1).copied().unwrap_or(patch.len());
            let diff = &patch[start..end];
            let path = |rule: &Regex| {
                rule.captures(diff)
                    .and_then(|c| Self::normalize(c.get(1)?.as_str()))
            };
            if let Some(file) = path(&self.new_path).or_else(|| path(&self.old_path)) {
                files.push((file, diff));
            }
        }
        files
    }

    fn hunks<'a>(&self, file: &'a str, diff: &'a str, delta: &mut Delta<'a>) -> Result<Vec<Hunk>> {
        let mut hunks: Vec<Hunk> = Vec::new();
        let mut old_line = 0;
        let mut lines = diff.split('\n').peekable();
        while let Some(mut line) = lines.next() {
            if lines.peek().is_some() {
                line = line.strip_suffix('\r').unwrap_or(line);
            }
            if let Some(found) = self.hunk.captures(line) {
                let number = |i: usize| match found.get(i) {
                    Some(m) => m.as_str().parse::<i64>(),
                    None => Ok(1),
                };
                old_line = number(1)?;
                hunks.push(Hunk {
                    old_start: old_line,
                    old_count: number(2)?,
                    new_count: number(4)?,
                    changes: Vec::new(),
                });
                continue;
            }
            let Some(hunk) = hunks.last_mut() else {
                continue;
            };
            if let Some(content) = line.strip_prefix('-') {
                hunk.changes.push(Kind::Delete(old_line));
                delta.files.insert(file);
                *delta.deleted.entry((file, content)).or_default() += 1;
                old_line += 1;
            } else if let Some(content) = line.strip_prefix('+') {
                hunk.changes.push(Kind::Add);
                delta.files.insert(file);
                *delta.added.entry((file, content)).or_default() += 1;
            } else if line.starts_with(' ') {
                hunk.changes.push(Kind::Context);
                old_line += 1;
            }
        }
        Ok(hunks)
    }
}

fn contains(actual: &Counts, expected: &Counts) -> bool {
    expected
        .iter()
        .all(|(key, count)| actual.get(key).is_some_and(|a| a >= count))
}

fn ranges(lines: &IndexSet<i64>) -> String {
    let mut ranges: Vec<(i64, i64)> = Vec::new();
    for line in lines.iter().copied().collect::<BTreeSet<_>>() {
        match ranges.last_mut() {
            Some(last) if line == last.1 + 1 => last.1 = line,
            _ => ranges.push((line, line)),
        }
    }
    ranges
        .iter()
        .map(|&(start, end)| {
            if start == end {
                start.to_string()
            } else {
                format!("{start}-{end}")
            }
        })
        .collect::<Vec<_>>()
        .join(",")
}

fn plural<'a>(count: usize, one: &'a str, many: &'a str) -> &'a str {
    if count == 1 { one } else { many }
}

fn track_owners<'a>(
    patch: usize,
    file: &'a str,
    hunks: Vec<Hunk>,
    owners: &mut Vec<Option<usize>>,
    overwrites: &mut Overwrites<'a>,
) {
    let mut offset = 0;
    for hunk in hunks {
        let start = if hunk.old_count == 0 {
            hunk.old_start + offset
        } else {
            hunk.old_start - 1 + offset
        };
        let mut index = usize::try_from(start).unwrap_or(0);
        for change in &hunk.changes {
            match change {
                Kind::Context => {
                    if owners.len() <= index {
                        owners.resize(index + 1, None);
                    }
                    index += 1;
                }
                Kind::Add => {
                    if owners.len() < index {
                        owners.resize(index, None);
                    }
                    owners.insert(index, Some(patch));
                    index += 1;
                }
                Kind::Delete(old_line) => {
                    if owners.len() <= index {
                        owners.resize(index + 1, None);
                    }
                    if let Some(owner) = owners.remove(index)
                        && owner != patch
                    {
                        overwrites
                            .entry((owner, patch))
                            .or_default()
                            .entry(file)
                            .or_default()
                            .insert(*old_line);
                    }
                }
            }
        }
        offset += hunk.new_count - hunk.old_count;
    }
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    if args.iter().any(|a| a == "--help") {
        println!("Usage: cargo entiny lint-patches [--check]");
        println!("  --check  exit non-zero when findings exist");
        return Ok(true);
    }
    if let Some(unknown) = args.iter().find(|a| *a != "--check") {
        return Err(format!("Unknown argument: {unknown}").into());
    }
    let check = !args.is_empty();
    let rules = Rules::new()?;
    let patches = read_manifest(root)?.into_keys().collect::<Vec<_>>();
    let contents = patches
        .iter()
        .map(|p| read(&root.join("patches").join(p)))
        .collect::<Result<Vec<_>>>()?;

    let mut passed = true;
    let empty = patches
        .iter()
        .zip(&contents)
        .filter(|(_, text)| !text.starts_with("diff --git ") && !text.contains("\ndiff --git "))
        .map(|(patch, _)| patch)
        .collect::<Vec<_>>();
    if !empty.is_empty() {
        println!("{}", paint("31", "Structural patch problems:"));
        for patch in empty {
            println!("  empty patch: {patch}");
        }
        passed = !check;
    }

    let mut deltas = Vec::new();
    let mut overwrites = Overwrites::new();
    let mut owners_by_file: IndexMap<&str, Vec<Option<usize>>> = IndexMap::new();
    for (patch, content) in contents.iter().enumerate() {
        let mut delta = Delta::default();
        for (file, diff) in rules.files(content) {
            let hunks = rules.hunks(file, diff, &mut delta)?;
            let owners = owners_by_file.entry(file).or_default();
            track_owners(patch, file, hunks, owners, &mut overwrites);
        }
        delta.cancel_shared_lines();
        deltas.push(delta);
    }

    let mut reversions = Vec::new();
    let mut reverted = HashSet::new();
    for (later, current) in deltas.iter().enumerate() {
        for (earlier, previous) in deltas[..later].iter().enumerate() {
            if !current.reverts(previous) {
                continue;
            }
            reversions.push((earlier, later, &previous.files, previous.lines));
            reverted.insert((earlier, later));
        }
    }
    let mut partial = overwrites
        .iter()
        .filter(|(pair, _)| !reverted.contains(*pair))
        .collect::<Vec<_>>();
    partial.sort_by_key(|((earlier, later), _)| (*later, *earlier));

    if reversions.is_empty() && partial.is_empty() {
        success(&format!(
            "No patch overwrites found across {} patches",
            patches.len()
        ));
        return Ok(passed);
    }
    if !reversions.is_empty() {
        println!("{}", paint("31", "Full reversions:"));
        for (earlier, later, files, lines) in &reversions {
            println!(
                "  {} reverts {} ({lines} changed lines)",
                patches[*later], patches[*earlier]
            );
            for file in *files {
                println!("    {file}");
            }
        }
    }
    if !partial.is_empty() {
        if !reversions.is_empty() {
            println!();
        }
        println!("{}", paint("33", "Earlier patch lines overwritten:"));
        for ((earlier, later), locations) in &partial {
            let count = locations.values().map(IndexSet::len).sum::<usize>();
            println!(
                "  {} overwrites {count} {} from {}",
                patches[*later],
                plural(count, "line", "lines"),
                patches[*earlier]
            );
            for (file, lines) in locations.iter() {
                println!("    {file}:{}", ranges(lines));
            }
        }
    }
    println!();
    warn(&format!(
        "Found {} full {} and {} partial {}",
        reversions.len(),
        plural(reversions.len(), "reversion", "reversions"),
        partial.len(),
        plural(partial.len(), "overwrite", "overwrites")
    ));
    Ok(passed && !check)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn delta(diff: &str) -> Delta<'_> {
        let rules = Rules::new().unwrap();
        let mut delta = Delta::default();
        for (file, body) in rules.files(diff) {
            rules.hunks(file, body, &mut delta).unwrap();
        }
        delta.cancel_shared_lines();
        delta
    }

    #[test]
    fn reversions_match_net_counts_per_file() {
        let patch =
            delta("diff --git a/a b/a\r\n+++ b/a\r\n@@ -1 +1,3 @@\r\n-x\r\n+x\r\n+y\r\n+y\r\n");
        assert_eq!(patch.lines, 2);
        assert!(!delta("diff --git a/a b/a\n+++ b/a\n@@ -1 +0,0 @@\n-y\n").reverts(&patch));
        assert!(!delta("diff --git a/b b/b\n+++ b/b\n@@ -1,2 +0,0 @@\n-y\n-y\n").reverts(&patch));
        assert!(
            delta("diff --git a/a b/a\n--- a/a\n+++ /dev/null\n@@ -1,2 +0,0 @@\n-y\n-y\n")
                .reverts(&patch)
        );
    }
}
