use crate::{
    Result,
    repo::{self, read, relative, success, warn},
};
use indexmap::{IndexMap, IndexSet};
use regex::Regex;
use std::{
    collections::{HashMap, HashSet},
    path::{Path, PathBuf},
};

struct SlugHit {
    file: String,
    line: usize,
    kind: &'static str,
}

fn line_of(content: &str, index: usize) -> usize {
    content[..index].matches('\n').count() + 1
}

fn sources(root: &Path, dirs: &[&str], extensions: &[&str]) -> Result<Vec<PathBuf>> {
    let mut files = Vec::new();
    for dir in dirs {
        let full = root.join(dir);
        if full.is_dir() {
            repo::walk(&full, extensions, &mut files)?;
        }
    }
    Ok(files)
}

fn check_slugs(root: &Path) -> Result<bool> {
    let patterns = [
        (
            "Entry",
            Regex::new(r#"SearchRegistry\.Entry\(\s*"([^"]+)""#)?,
        ),
        (
            "Page",
            Regex::new(r#"SearchRegistry\.Page\(\s*[\s\S]*?slug\s*=\s*"([^"]+)""#)?,
        ),
    ];
    let files = sources(root, &["src/fork", "src/fork-app", "src/kotlin"], &[".kt"])?;
    let mut by_slug: IndexMap<String, Vec<SlugHit>> = IndexMap::new();
    let mut total = 0;
    for path in &files {
        let content = read(path)?;
        let file = relative(root, path);
        for (kind, pattern) in &patterns {
            for found in pattern.captures_iter(&content) {
                total += 1;
                by_slug
                    .entry(found[1].to_string())
                    .or_default()
                    .push(SlugHit {
                        file: file.clone(),
                        line: line_of(&content, found.get(0).map_or(0, |m| m.start())),
                        kind,
                    });
            }
        }
    }
    let duplicates = by_slug
        .iter()
        .filter(|(_, hits)| hits.len() > 1)
        .collect::<Vec<_>>();
    if duplicates.is_empty() {
        success(&format!(
            "No duplicate SearchRegistry slugs across {total} entries in {} files",
            files.len()
        ));
        return Ok(true);
    }
    warn(&format!(
        "Found {} duplicate SearchRegistry slug(s):",
        duplicates.len()
    ));
    for (slug, hits) in duplicates {
        println!("\n  \"{slug}\"");
        for hit in hits {
            println!("    {}  {}:{}", hit.kind, hit.file, hit.line);
        }
    }
    Ok(false)
}

struct ValueRules {
    cdata: Regex,
    tag: Regex,
    entity: Regex,
    format: Regex,
}

impl ValueRules {
    fn new() -> Result<Self> {
        Ok(Self {
            cdata: Regex::new(r"<!\[CDATA\[[\s\S]*?\]\]>")?,
            tag: Regex::new(r"</?[A-Za-z][^>]*>")?,
            entity: Regex::new(r"^(amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);")?,
            format: Regex::new(r"%([0-9]+\$)?[-#+ 0,(]*[0-9]*(?:\.[0-9]+)?([a-zA-Z%])")?,
        })
    }

    fn check(&self, raw: &str) -> Vec<&'static str> {
        let mut errors = Vec::new();
        let without_cdata = self.cdata.replace_all(raw, "");
        let body = self.tag.replace_all(&without_cdata, "");
        let trimmed = body.trim_matches(|c: char| c.is_whitespace() || c == '\u{feff}');
        let quoted = trimmed.len() >= 2 && trimmed.starts_with('"') && trimmed.ends_with('"');
        let inner = if quoted {
            &trimmed[1..trimmed.len() - 1]
        } else {
            &body
        };
        if unescaped(raw, '&').any(|i| !self.entity.is_match(&raw[i + 1..])) {
            errors.push("bare &");
        }
        if !quoted && unescaped(inner, '\'').next().is_some() {
            errors.push("unescaped '");
        }
        if unescaped(inner, '"').count() % 2 == 1 {
            errors.push("unbalanced \"");
        }
        if body.match_indices("\\u").any(|(i, _)| {
            let hex = body.as_bytes().get(i + 2..i + 6);
            !hex.is_some_and(|h| h.iter().all(u8::is_ascii_hexdigit))
        }) {
            errors.push("malformed \\u escape");
        }
        let (mut plain, mut positional) = (0, 0);
        for found in self.format.captures_iter(&body) {
            if matches!(&found[2], "%" | "n") {
                continue;
            }
            if found.get(1).is_some() {
                positional += 1;
            } else {
                plain += 1;
            }
        }
        if plain > 1 {
            errors.push("multiple non-positional format args");
        }
        if plain > 0 && positional > 0 {
            errors.push("mixed positional and non-positional format args");
        }
        errors
    }
}

fn unescaped(text: &str, wanted: char) -> impl Iterator<Item = usize> + '_ {
    text.match_indices(wanted)
        .map(|(i, _)| i)
        .filter(move |&i| !text[..i].ends_with('\\'))
}

fn check_resources(root: &Path) -> Result<usize> {
    let rules = ValueRules::new()?;
    let values_path = Regex::new(r"/values[^/]*/[^/]+\.xml$")?;
    let value =
        Regex::new(r"<string\b([^>]*)>([\s\S]*?)</string>|<item\b([^>]*)>([\s\S]*?)</item>")?;
    let name_attr = Regex::new(r#"\bname="([^"]+)""#)?;
    let open = Regex::new(r"<string\b")?;
    let mut problems = 0;
    for path in sources(root, &["src/res"], &[".xml"])? {
        let rel = relative(root, &path);
        if !values_path.is_match(&rel) {
            continue;
        }
        let content = read(&path)?;
        let mut seen: HashMap<String, usize> = HashMap::new();
        for found in value.captures_iter(&content) {
            let is_string = found.get(1).is_some();
            let (attributes, body) = if is_string {
                (&found[1], &found[2])
            } else {
                (&found[3], &found[4])
            };
            let line = line_of(&content, found.get(0).map_or(0, |m| m.start()));
            let name = name_attr.captures(attributes).map(|c| c[1].to_string());
            if is_string && let Some(name) = &name {
                if let Some(first) = seen.get(name) {
                    println!("  {rel}:{line}  duplicate \"{name}\" (first at line {first})");
                    problems += 1;
                }
                seen.insert(name.clone(), line);
            }
            if !is_string && !attributes.contains("quantity=") {
                continue;
            }
            for error in rules.check(body) {
                println!(
                    "  {rel}:{line}  {}: {error}",
                    name.as_deref().unwrap_or("?")
                );
                problems += 1;
            }
        }
        let opens = open.find_iter(&content).count();
        let closes = content.matches("</string>").count();
        if opens != closes {
            println!("  {rel}  unbalanced <string> tags ({opens} open, {closes} close)");
            problems += 1;
        }
    }
    Ok(problems)
}

fn report_resources(root: &Path) -> Result<bool> {
    let problems = check_resources(root)?;
    if problems == 0 {
        success("All values/*.xml resources are aapt2-safe");
    } else {
        warn(&format!(
            "Found {problems} resource problem(s) that can break aapt2 (see above)"
        ));
    }
    Ok(problems == 0)
}

fn dead_strings(root: &Path, stock: &Path) -> Result<(Vec<String>, usize)> {
    let declaration = Regex::new(r#"<string\s+name="(Inu[A-Za-z0-9_]+)""#)?;
    let code_refs = [
        Regex::new(r"R\.string\.(Inu[A-Za-z0-9_]+)")?,
        Regex::new(r#"["'](Inu[A-Za-z0-9_]+)["']"#)?,
    ];
    let xml_ref = Regex::new(r"@string/(Inu[A-Za-z0-9_]+)")?;
    let plural = Regex::new(r"_(zero|one|two|few|many|other)$")?;

    let base = read(&root.join("src/res/values/strings_inu.xml"))?;
    let declared = declaration
        .captures_iter(&base)
        .map(|c| c[1].to_string())
        .collect::<IndexSet<_>>();

    let mut code = sources(
        root,
        &["src/fork", "src/fork-app", "src/kotlin", "src/kotlin-app"],
        &[".kt"],
    )?;
    repo::walk(stock, &[".java"], &mut code)?;
    let mut xml = Vec::new();
    repo::walk(stock, &[".xml"], &mut xml)?;
    repo::walk(&root.join("src/res"), &[".xml"], &mut xml)?;

    let mut used = HashSet::new();
    for path in code {
        let content = read(&path)?;
        for pattern in &code_refs {
            used.extend(pattern.captures_iter(&content).map(|c| c[1].to_string()));
        }
    }
    for path in xml {
        let content = read(&path)?;
        used.extend(xml_ref.captures_iter(&content).map(|c| c[1].to_string()));
    }

    let mut dead = declared
        .iter()
        .filter(|key| !used.contains(*key))
        .filter(|key| {
            plural
                .find(key)
                .is_none_or(|suffix| !used.contains(&key[..suffix.start()]))
        })
        .cloned()
        .collect::<Vec<_>>();
    dead.sort();
    Ok((dead, declared.len()))
}

fn walk_filtered(
    dir: &Path,
    extensions: &[&str],
    skip_dirs: &[&str],
    out: &mut Vec<PathBuf>,
) -> Result<()> {
    for (name, kind) in repo::names(dir)? {
        let path = dir.join(&name);
        if kind.is_dir() {
            if !skip_dirs.iter().any(|skip| *skip == name) {
                walk_filtered(&path, extensions, skip_dirs, out)?;
            }
        } else if extensions.iter().any(|ext| name.ends_with(ext)) {
            out.push(path);
        }
    }
    Ok(())
}

fn check_defaults(root: &Path) -> Result<bool> {
    let fork = root.join("src/fork");
    let defaults_src = read(&fork.join("InuDefaults.kt"))?;
    let config_src = read(&fork.join("InuConfig.kt"))?;

    let default_key = Regex::new(r#""([^"]+)""#)?;
    let bool_item_key = Regex::new(r#"\b(?:flag|BoolItem)\(\s*"([^"]+)""#)?;

    let declared: HashSet<String> = bool_item_key
        .captures_iter(&config_src)
        .map(|c| c[1].to_string())
        .collect();

    let mut seen = HashSet::new();
    let mut duplicates = Vec::new();
    let mut missing = Vec::new();
    let mut total = 0usize;

    for found in default_key.captures_iter(&defaults_src) {
        let key = found[1].to_string();
        total += 1;
        if !seen.insert(key.clone()) {
            duplicates.push(key.clone());
        }
        if !declared.contains(&key) {
            missing.push(key);
        }
    }

    if duplicates.is_empty() && missing.is_empty() {
        success(&format!(
            "All {total} InuDefaults keys exist in InuConfig.kt"
        ));
        return Ok(true);
    }
    if !duplicates.is_empty() {
        warn(&format!(
            "Found {} duplicate key(s) in InuDefaults.kt:",
            duplicates.len()
        ));
        for key in &duplicates {
            println!("  {key}");
        }
    }
    if !missing.is_empty() {
        warn(&format!(
            "Found {} key(s) in InuDefaults.kt missing from InuConfig.kt:",
            missing.len()
        ));
        for key in &missing {
            println!("  {key}");
        }
    }
    Ok(false)
}

fn unread_config(root: &Path, stock: &Path) -> Result<(Vec<String>, usize)> {
    let item = Regex::new(
        r"val ([A-Z][A-Z0-9_]+)\s*=\s*(?:[A-Za-z0-9_]*Item|(?:int|long|float|str|strSet)?[Ff]lag)\(",
    )?;
    let constant = Regex::new(r"[A-Z][A-Z0-9_]+")?;
    let fork = root.join("src/fork");
    let config = read(&fork.join("InuConfig.kt"))?;
    let names = item
        .captures_iter(&config)
        .map(|c| c[1].to_string())
        .collect::<Vec<_>>();
    let mut files = Vec::new();
    repo::walk(&fork, &[".kt", ".java"], &mut files)?;
    let fork_app = root.join("src/fork-app");
    if fork_app.is_dir() {
        repo::walk(&fork_app, &[".kt", ".java"], &mut files)?;
    }
    repo::walk(&stock.join("TMessagesProj/src"), &[".java"], &mut files)?;
    let engine = root.join("engine");
    if engine.is_dir() {
        walk_filtered(
            &engine,
            &[".kt", ".java", ".in"],
            &[".git", "node_modules", "target", "build"],
            &mut files,
        )?;
    }
    let mut used = HashSet::new();
    for path in files {
        if path.starts_with(&fork) {
            let rel = relative(&fork, &path);
            // entiny: PluginRepoActivity and PluginTrustSheet consume their own prefs directly instead of declaring settings toggles
            let is_feature_ui = matches!(
                rel.as_str(),
                "ui/settings/PluginRepoActivity.kt" | "ui/settings/PluginTrustSheet.kt"
            );
            if matches!(rel.as_str(), "InuConfig.kt" | "InuDefaults.kt")
                || (rel.starts_with("ui/settings/") && !is_feature_ui)
            {
                continue;
            }
        }
        let content = read(&path)?;
        used.extend(constant.find_iter(&content).map(|m| m.as_str().to_string()));
    }
    let total = names.len();
    Ok((
        names.into_iter().filter(|n| !used.contains(n)).collect(),
        total,
    ))
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let profile = crate::config::Profile::from_args(args)?;
    let stock = root.join(profile.checkout());
    if args.iter().any(|arg| arg == "--res-only") {
        return Ok(check_resources(root)? == 0);
    }
    if !stock.join("TMessagesProj/src").is_dir() {
        return Err(format!(
            "Missing stock sources in {}; use --res-only for resource checks",
            stock.display()
        )
        .into());
    }
    let mut passed = check_slugs(root)?;
    passed &= report_resources(root)?;
    passed &= check_defaults(root)?;

    let (dead, total) = dead_strings(root, &stock)?;
    if dead.is_empty() {
        success(&format!(
            "No dead strings across {total} entries in values/strings_inu.xml"
        ));
    } else {
        warn(&format!(
            "Found {} dead string(s) in values/strings_inu.xml (unreferenced by any R.string.*, literal lookup, @string/ in XML, or plural stem):",
            dead.len()
        ));
        for key in &dead {
            println!("  {key}");
        }
        println!(
            "\n  Remove from values/strings_inu.xml and every values-<locale>/strings_inu.xml."
        );
        passed = false;
    }

    let (unread, total) = unread_config(root, &stock)?;
    if unread.is_empty() {
        success(&format!(
            "Every InuConfig item ({total}) is read outside InuConfig and the settings pages"
        ));
    } else {
        warn(&format!(
            "Found {} InuConfig item(s) that nothing outside InuConfig and ui/settings reads (a toggle without a hook, or an inugram leftover):",
            unread.len()
        ));
        for name in &unread {
            println!("  {name}");
        }
    }
    Ok(passed)
}
