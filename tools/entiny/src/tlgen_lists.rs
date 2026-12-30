// entiny: telegram generates part of the tl classes at build time, these lists are their only source in the tree

use crate::{Result, repo::read};
use regex::Regex;
use serde_json::Value;
use std::{
    collections::{HashMap, HashSet},
    path::Path,
};

pub struct Generated {
    pub id: i32,
    pub class: Option<String>,
    pub name: String,
    pub kind: char,
    pub gates: Vec<(String, String, u32)>,
}

struct Definition {
    name: String,
    boxed: String,
    last_layer: u32,
    params: Vec<(String, String)>,
}

struct Entry {
    method: bool,
    deprecated: bool,
    single: bool,
    id: i32,
    renames: HashMap<String, String>,
    upgrades: Vec<i32>,
}

const KEYWORDS: &str = "abstract assert boolean break byte case catch char class const continue default do double else \
    enum extends final finally float for goto if implements import instanceof int interface long native new package \
    private protected public return short static strictfp super switch synchronized this throw throws transient try \
    void volatile while true false null";

fn definitions(schemes: &Path) -> Result<HashMap<i32, Definition>> {
    let mut layers = crate::repo::names(schemes)?
        .into_iter()
        .filter_map(|(name, _)| name.strip_suffix(".json")?.parse::<u32>().ok())
        .collect::<Vec<_>>();
    layers.sort_unstable_by(|a, b| b.cmp(a));
    let mut out: HashMap<i32, Definition> = HashMap::new();
    for layer in layers {
        let json: Value = serde_json::from_str(&read(&schemes.join(format!("{layer}.json")))?)?;
        for (list, key) in [("constructors", "predicate"), ("methods", "method")] {
            for item in json.get(list).and_then(Value::as_array).into_iter().flatten() {
                let text = |value: &Value, key: &str| value.get(key).and_then(Value::as_str).unwrap_or("").to_owned();
                let id = text(item, "id").parse::<i64>().unwrap_or_else(|_| item.get("id").and_then(Value::as_i64).unwrap_or(0)) as i32;
                out.entry(id).or_insert_with(|| Definition {
                    name: text(item, key),
                    boxed: text(item, "type"),
                    last_layer: layer,
                    params: item
                        .get("params")
                        .and_then(Value::as_array)
                        .into_iter()
                        .flatten()
                        .map(|param| (text(param, "name"), text(param, "type")))
                        .collect(),
                });
            }
        }
    }
    Ok(out)
}

fn entries(source: &str) -> Result<Vec<Entry>> {
    let head = Regex::new(r"^(?:open\s+)?(method|constructor)\s+((?:(?:deprecated|open)\s+)*)[\w.]+#([0-9a-f]+)")?;
    let block = Regex::new(r"^(type|enum)\s+[\w.]+\s*\{")?;
    let rename = Regex::new(r"^rename\s+(\w+)\s+(\w+)")?;
    let upgrade = Regex::new(r"^upgrade\s+[\w.]+#([0-9a-f]+)")?;
    let mut out: Vec<Entry> = Vec::new();
    let mut depth = 0i32;
    let mut in_type = false;
    let mut in_enum = false;
    let mut open = false;
    for line in source.lines() {
        let line = line.split('#').next().filter(|_| line.trim_start().starts_with('#')).unwrap_or(line).trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if depth == 0 {
            in_type = false;
            in_enum = false;
        }
        if let Some(found) = block.captures(line) {
            in_type = &found[1] == "type";
            in_enum = &found[1] == "enum";
            open = false;
        } else if let Some(found) = head.captures(line) {
            open = !in_enum;
            if open {
                out.push(Entry {
                    method: &found[1] == "method",
                    deprecated: found[2].contains("deprecated"),
                    single: !in_type,
                    id: u32::from_str_radix(&found[3], 16)? as i32,
                    renames: HashMap::new(),
                    upgrades: Vec::new(),
                });
            }
        } else if let Some(found) = rename.captures(line)
            && open
            && let Some(entry) = out.last_mut()
        {
            entry.renames.insert(found[1].to_owned(), found[2].to_owned());
        } else if let Some(found) = upgrade.captures(line)
            && open
            && let Some(entry) = out.last_mut()
        {
            entry.upgrades.push(u32::from_str_radix(&found[1], 16)? as i32);
        }
        depth += line.matches('{').count() as i32 - line.matches('}').count() as i32;
    }
    Ok(out)
}

pub fn load(worktree: &Path) -> Result<Vec<Generated>> {
    let definitions = definitions(&crate::repo::native(worktree, "TMessagesProj_AppTests/tlscheme"))?;
    let flag = Regex::new(r"^(flags\d*)\.(\d+)\?")?;
    let keywords = KEYWORDS.split_whitespace().collect::<HashSet<_>>();
    let java = |name: &str| {
        if keywords.contains(name) {
            let mut chars = name.chars();
            let first = chars.next().map(|c| c.to_ascii_uppercase()).into_iter().collect::<String>();
            format!("is{first}{}", chars.as_str())
        } else {
            name.to_owned()
        }
    };
    let mut out = Vec::new();
    for list in ["methods.tlgen", "classes.tlgen"] {
        let source = read(&crate::repo::native(worktree, &format!("TMessagesProj/src/main/tlgen/{list}")))?;
        for entry in entries(&source)? {
            let Some(found) = definitions.get(&entry.id) else {
                return Err(format!("{list}: {:x} is in no layer of tlscheme", entry.id).into());
            };
            let mut class = if entry.method {
                format!("TLMethod_{}", found.name.replace('.', "_"))
            } else {
                let boxed = format!("TLGen_{}", found.boxed.replace('.', "_"));
                if entry.single {
                    boxed
                } else {
                    let namespace = found.boxed.rsplit_once('.').map_or(String::new(), |(ns, _)| format!("{ns}."));
                    let member = found.name.strip_prefix(&namespace).unwrap_or(&found.name);
                    format!("{boxed}_{}", member.replace('.', "_"))
                }
            };
            if entry.deprecated {
                class.push_str(&format!("_layer{}", found.last_layer));
            }
            let kind = if entry.method {
                'm'
            } else if found.boxed == "Update" {
                'u'
            } else {
                'c'
            };
            let gates = found
                .params
                .iter()
                .filter_map(|(name, declared)| {
                    let gate = flag.captures(declared)?;
                    let field = entry.renames.get(name).cloned().unwrap_or_else(|| java(name));
                    Some((field, gate[1].to_owned(), gate[2].parse().ok()?))
                })
                .collect::<Vec<_>>();
            // entiny: an old id reads into a private subclass of this class, which serializes the current layout
            for &id in &entry.upgrades {
                out.push(Generated {
                    id,
                    class: None,
                    name: found.name.clone(),
                    kind,
                    gates: gates.clone(),
                });
            }
            out.push(Generated {
                id: entry.id,
                class: Some(class),
                name: found.name.clone(),
                kind,
                gates,
            });
        }
    }
    Ok(out)
}
