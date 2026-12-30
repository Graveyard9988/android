use crate::{
    Result,
    collate::locale,
    repo::{names, native, read, step, warn},
    tl_parser::{Class, Parser, Warning},
    tlgen_lists,
};
use indexmap::{IndexMap, IndexSet};
use regex::Regex;
use serde_json::Value;
use std::{
    collections::{HashMap, HashSet},
    fs,
    path::{Path, PathBuf},
};

// entiny: mirrors TlJson.EXCLUDED_FIELD_NAMES, TLObject bookkeeping rather than wire data
const EXCLUDED: &[&str] = &["networkType", "disableFree"];

const PRIMITIVES: &[(&str, &str)] = &[
    ("int", "number"),
    ("Integer", "number"),
    ("short", "number"),
    ("Short", "number"),
    ("byte", "number"),
    ("Byte", "number"),
    ("float", "number"),
    ("Float", "number"),
    ("double", "number"),
    ("Double", "number"),
    ("boolean", "boolean"),
    ("Boolean", "boolean"),
    ("String", "string"),
    ("CharSequence", "string"),
    ("byte[]", "Uint8Array"),
];

type Layout = IndexMap<String, (String, u32)>;

struct Schema {
    name: String,
    optional: IndexMap<String, bool>,
}

#[derive(Clone, Copy, PartialEq)]
enum Long {
    Number,
    Text,
    Mixed,
}

struct Node<'a> {
    class: &'a Class,
    tl_name: String,
    schema: Option<i32>,
    flags: Option<&'a Layout>,
    int53: IndexSet<String>,
    namespace: Option<String>,
    id: String,
    parent: Option<usize>,
    children: Vec<usize>,
}

impl Node<'_> {
    fn serializable(&self) -> bool {
        !self.class.is_abstract && self.class.constructor.is_some()
    }

    fn long_mode(&self, name: &str) -> Long {
        if self.int53.contains(name) {
            Long::Number
        } else {
            Long::Text
        }
    }

    fn flagged(&self, name: &str) -> bool {
        self.flags.is_some_and(|layout| layout.contains_key(name))
    }

    fn path(&self) -> String {
        format!("{}.{}", self.class.container, self.class.name)
    }

    fn reference(&self) -> String {
        match &self.namespace {
            Some(ns) => format!("tl.{ns}.{}", self.id),
            None => format!("tl.{}", self.id),
        }
    }

    fn base_reference(&self) -> String {
        format!("tl.$base.{}", self.path())
    }
}

type Inherited<'a> = IndexMap<&'a str, (usize, usize)>;

#[derive(Default)]
struct Index<'a> {
    containers: HashMap<&'a str, HashMap<&'a str, usize>>,
    top: HashMap<&'a str, usize>,
}

impl<'a> Index<'a> {
    fn add(&mut self, class: &'a Class, at: usize) -> Option<usize> {
        let bucket = self.containers.entry(&class.container).or_default();
        if let Some(existing) = bucket.get(class.name.as_str()) {
            return Some(*existing);
        }
        bucket.insert(&class.name, at);
        if !class.nested {
            self.top.entry(&class.name).or_insert(at);
        }
        None
    }

    fn get(&self, container: &str, name: &str) -> Option<usize> {
        self.containers.get(container)?.get(name).copied()
    }

    fn resolve(&self, container: &str, name: &str) -> Option<usize> {
        if let Some((owner, last)) = name.rsplit_once('.') {
            return self.get(owner.rsplit('.').next().unwrap_or(owner), last);
        }
        self.get(container, name)
            .or_else(|| self.get("TLRPC", name))
            .or_else(|| self.top.get(name).copied())
    }
}

struct Graph<'a> {
    nodes: Vec<Node<'a>>,
    index: Index<'a>,
    kept: Vec<usize>,
    keeps: HashSet<usize>,
    inherited: Vec<Inherited<'a>>,
    modes: HashMap<(usize, &'a str), Long>,
}

impl<'a> Graph<'a> {
    fn build(raw: &'a [Class], layer: &Regex, warnings: &mut Vec<Warning>) -> Self {
        let mut nodes: Vec<Node> = Vec::new();
        let mut index = Index::default();
        for class in raw.iter().filter(|c| !layer.is_match(&c.name)) {
            if let Some(existing) = index.add(class, nodes.len()) {
                warnings.push(Warning {
                    file: format!("{}.java", class.container),
                    line: class.line,
                    message: format!(
                        "duplicate class name {} (also at line {}), keeping the first",
                        class.name, nodes[existing].class.line
                    ),
                });
                continue;
            }
            nodes.push(Node {
                class,
                tl_name: String::new(),
                schema: None,
                flags: None,
                int53: IndexSet::new(),
                namespace: None,
                id: String::new(),
                parent: None,
                children: Vec::new(),
            });
        }
        for at in 0..nodes.len() {
            let class = nodes[at].class;
            let Some(name) = class.super_name.as_deref().filter(|n| *n != "TLObject") else {
                continue;
            };
            if let Some(parent) = index.resolve(&class.container, name) {
                nodes[at].parent = Some(parent);
                nodes[parent].children.push(at);
            }
        }
        let descends = |start: usize| {
            let mut current = Some(start);
            let mut seen = HashSet::new();
            while let Some(at) = current {
                if !seen.insert(at) {
                    return false;
                }
                if nodes[at].class.super_name.as_deref() == Some("TLObject") {
                    return true;
                }
                current = nodes[at].parent;
            }
            false
        };
        let kept = (0..nodes.len())
            .filter(|at| descends(*at))
            .collect::<Vec<_>>();
        let keeps = kept.iter().copied().collect::<HashSet<_>>();
        for at in &kept {
            nodes[*at].children.retain(|child| keeps.contains(child));
        }
        let mut inherited = vec![Inherited::new(); nodes.len()];
        for at in &kept {
            let mut chain = Vec::new();
            let mut current = Some(*at);
            while let Some(link) = current {
                chain.push(link);
                current = nodes[link].parent;
            }
            for link in chain.iter().rev() {
                for (position, field) in nodes[*link].class.fields.iter().enumerate() {
                    if !EXCLUDED.contains(&field.name.as_str()) {
                        inherited[*at].insert(field.name.as_str(), (*link, position));
                    }
                }
            }
        }
        Self {
            nodes,
            index,
            kept,
            keeps,
            inherited,
            modes: HashMap::new(),
        }
    }

    fn serializable(&self) -> Vec<usize> {
        self.kept
            .iter()
            .copied()
            .filter(|at| self.nodes[*at].serializable())
            .collect()
    }

    fn field_type(&self, owner: usize, position: usize) -> &'a str {
        let class: &'a Class = self.nodes[owner].class;
        &class.fields[position].java
    }

    // entiny: the number or string choice is per constructor, so a shared declaration can be both
    fn mode(&self, owner: usize, name: &str, java: &str) -> Long {
        if !is_long(java) {
            return Long::Text;
        }
        self.modes
            .get(&(owner, name))
            .copied()
            .unwrap_or(Long::Text)
    }

    fn assign_modes(&mut self) {
        for &at in &self.kept {
            let node = &self.nodes[at];
            if !node.serializable() {
                continue;
            }
            for (&name, &(owner, position)) in &self.inherited[at] {
                if !is_long(self.field_type(owner, position)) {
                    continue;
                }
                let mode = node.long_mode(name);
                let shared = self.modes.entry((owner, name)).or_insert(mode);
                if *shared != mode {
                    *shared = Long::Mixed;
                }
            }
        }
    }

    fn map_type(&self, java: &str, at: usize, long: Long, generic: &Regex) -> Option<String> {
        if java == "long" || java == "Long" {
            return Some(
                match long {
                    Long::Number => "number",
                    Long::Text => "string",
                    Long::Mixed => "number | string",
                }
                .to_owned(),
            );
        }
        if let Some((_, mapped)) = PRIMITIVES.iter().find(|(name, _)| *name == java) {
            return Some((*mapped).to_owned());
        }
        if let Some(found) = generic.captures(java) {
            let arguments = split_arguments(&found[2]);
            let raw = found[1].rsplit('.').next().unwrap_or("");
            return match (raw, arguments.as_slice()) {
                ("ArrayList" | "List", [item]) => {
                    let inner = self.map_type(item, at, long, generic)?;
                    Some(if inner.contains('|') {
                        format!("({inner})[]")
                    } else {
                        format!("{inner}[]")
                    })
                }
                ("HashMap" | "Map" | "LinkedHashMap", ["String", value])
                | ("SparseArray", [value]) => {
                    let inner = self.map_type(value, at, Long::Text, generic)?;
                    Some(format!("Record<string, {inner}>"))
                }
                _ => None,
            };
        }
        if java == "TLObject" {
            return Some("tl.TypeTlObject".to_owned());
        }
        if java.ends_with("[]") {
            return None;
        }
        self.index
            .resolve(&self.nodes[at].class.container, java)
            .filter(|target| self.keeps.contains(target))
            .map(|target| self.nodes[target].reference())
    }

    fn assign_names(
        &mut self,
        schema: &IndexMap<i32, Schema>,
        namespaces: &HashSet<String>,
        warnings: &mut Vec<Warning>,
    ) -> IndexMap<String, String> {
        let none = IndexMap::new();
        let mut sorted = self.serializable();
        sorted.sort_by(|a, b| locale(&self.nodes[*a].path(), &self.nodes[*b].path()));
        let derived = |node: &Node, overrides: &IndexMap<String, String>| {
            wire_name(node.class, namespaces, overrides)
        };
        let mut taken = HashSet::new();
        for at in &sorted {
            let node = &mut self.nodes[*at];
            let id = constructor_id(node.class);
            let entry = schema.get(&id);
            node.schema = entry.map(|_| id);
            let name = derived(node, &none);
            if entry.is_none_or(|e| e.name == name) {
                taken.insert(name);
            }
        }
        let mut overrides = IndexMap::new();
        for at in &sorted {
            let node = &self.nodes[*at];
            let name = derived(node, &none);
            let Some(entry) = node.schema.and_then(|id| schema.get(&id)) else {
                continue;
            };
            if entry.name == name {
                continue;
            }
            if taken.contains(&entry.name) {
                taken.insert(name);
            } else {
                taken.insert(entry.name.clone());
                overrides.insert(node.path(), entry.name.clone());
            }
        }
        let mut claimed: HashMap<String, usize> = HashMap::new();
        for at in &sorted {
            let name = derived(&self.nodes[*at], &overrides);
            self.nodes[*at].tl_name = name.clone();
            if let Some(previous) = claimed.get(&name) {
                let node = &self.nodes[*at];
                warnings.push(Warning {
                    file: format!("{}.java", node.class.container),
                    line: node.class.line,
                    message: format!(
                        "'{name}' is claimed by both {} and {}; only one is reachable from fromJson",
                        self.nodes[*previous].path(),
                        node.path()
                    ),
                });
            } else {
                claimed.insert(name, *at);
            }
        }
        overrides
    }

    fn match_int53(
        &self,
        overrides: &IndexMap<String, IndexSet<String>>,
    ) -> Vec<(usize, Vec<String>)> {
        self.serializable()
            .into_iter()
            .filter_map(|at| {
                let wanted = overrides.get(base_name(&self.nodes[at].tl_name))?;
                let names = wanted
                    .iter()
                    .filter(|name| {
                        let visible = self.inherited[at].get(name.as_str());
                        visible.is_some_and(|(owner, position)| {
                            is_long(self.field_type(*owner, *position))
                        })
                    })
                    .cloned()
                    .collect();
                Some((at, names))
            })
            .collect()
    }

    fn assign_int53(&mut self, overrides: &IndexMap<String, IndexSet<String>>) -> Vec<String> {
        let mut matched = HashSet::new();
        for (at, names) in self.match_int53(overrides) {
            for name in names {
                let node = &mut self.nodes[at];
                matched.insert(format!("{}.{name}", base_name(&node.tl_name)));
                node.int53.insert(name);
            }
        }
        overrides
            .iter()
            .flat_map(|(name, fields)| fields.iter().map(move |field| format!("{name}.{field}")))
            .filter(|key| !matched.contains(key))
            .collect()
    }

    fn assign_references(&mut self) {
        let mut taken = HashSet::new();
        for &at in &self.kept {
            let node = &mut self.nodes[at];
            let (namespace, id) = if node.serializable() {
                match node.tl_name.split_once('.') {
                    Some((ns, rest)) => (Some(ns.to_owned()), format!("Raw{}", upper_first(rest))),
                    None => (None, format!("Raw{}", upper_first(&node.tl_name))),
                }
            } else {
                let name = node
                    .class
                    .name
                    .strip_prefix("TL_")
                    .unwrap_or(&node.class.name);
                match name.split_once('_') {
                    Some((ns, rest)) if !ns.is_empty() && ns == ns.to_lowercase() => {
                        (Some(ns.to_owned()), format!("Type{}", upper_first(rest)))
                    }
                    _ => (None, format!("Type{}", upper_first(name))),
                }
            };
            let space = namespace.as_deref().unwrap_or_default();
            let id = if taken.contains(&format!("{space}.{id}")) {
                format!("{id}${}", node.class.container)
            } else {
                id
            };
            taken.insert(format!("{space}.{id}"));
            node.namespace = namespace;
            node.id = id;
        }
    }

    fn is_update(&self, at: usize) -> bool {
        let mut current = Some(at);
        while let Some(link) = current {
            let class = self.nodes[link].class;
            if class.container == "TLRPC" && class.name == "Update" {
                return true;
            }
            current = self.nodes[link].parent;
        }
        false
    }
}

fn is_long(java: &str) -> bool {
    matches!(java, "long" | "Long" | "ArrayList<Long>" | "List<Long>")
}

fn upper_first(text: &str) -> String {
    let mut chars = text.chars();
    match chars.next() {
        Some(first) => first.to_uppercase().chain(chars).collect(),
        None => String::new(),
    }
}

fn strip_layer(name: &str) -> &str {
    match name.rfind("_layer") {
        Some(at) if name.len() > at + 6 && name[at + 6..].bytes().all(|b| b.is_ascii_digit()) => {
            &name[..at]
        }
        _ => name,
    }
}

// entiny: mirrors desu.inugram.core.plugins.TlNames.classNameToTlName
fn wire_name(
    class: &Class,
    namespaces: &HashSet<String>,
    overrides: &IndexMap<String, String>,
) -> String {
    let stripped = strip_layer(&class.name);
    if let Some(name) = overrides.get(&format!("{}.{stripped}", class.container)) {
        return name.clone();
    }
    let body = stripped.strip_prefix("TL_").unwrap_or(stripped);
    match body.split_once('_') {
        Some((prefix, rest)) if !prefix.is_empty() && namespaces.contains(prefix) => {
            format!("{prefix}.{rest}")
        }
        _ => body.to_owned(),
    }
}

// entiny: javascript `| 0` wraps anything past 32 bits instead of failing
fn constructor_id(class: &Class) -> i32 {
    parse_id(class.constructor.as_deref().unwrap_or("0"))
}

fn parse_id(text: &str) -> i32 {
    let text = text.trim();
    let hex = text.strip_prefix("0x").or_else(|| text.strip_prefix("0X"));
    match hex {
        Some(digits) => u64::from_str_radix(digits, 16).unwrap_or(0) as i32,
        None => text.parse::<i64>().unwrap_or(0) as i32,
    }
}

fn base_name(name: &str) -> &str {
    name.split('_').next().unwrap_or(name)
}

fn split_arguments(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut depth = 0i64;
    let mut start = 0;
    for (index, c) in text.char_indices() {
        match c {
            '<' => depth += 1,
            '>' => depth -= 1,
            ',' if depth == 0 => {
                out.push(text[start..index].trim());
                start = index + 1;
            }
            _ => {}
        }
    }
    let last = text[start..].trim();
    if !last.is_empty() {
        out.push(last);
    }
    out
}

struct Flags {
    named: Regex,
    set: Regex,
    ternary: Regex,
    gate: Regex,
    word: Regex,
}

impl Flags {
    fn new() -> Result<Self> {
        Ok(Self {
            named: Regex::new(r"^FLAG_((?-u:\d)+)$")?,
            set: Regex::new(
                r"((?-u:\w)+)\s*=\s*setFlag\(\s*(?-u:\w)+\s*,\s*((?-u:\w)+)\s*,\s*((?-u:\w)+)\s*\)",
            )?,
            ternary: Regex::new(
                r"((?-u:\w)+) = ((?-u:\w)+) \? \(?((?-u:\w)+) \| ((?-u:\w)+)\)? :",
            )?,
            gate: Regex::new(
                r"if\s*\(\s*(?:hasFlag\(\s*((?-u:\w)+)\s*,\s*((?-u:\w)+)\s*\)|\(((?-u:\w)+) & ((?-u:\w)+)\) (?:!=|>) 0)\s*\)\s*\{",
            )?,
            word: Regex::new(r"(?-u:\b)(?-u:\w)+(?-u:\b)")?,
        })
    }

    fn bit(&self, token: &str) -> Option<u32> {
        if let Some(found) = self.named.captures(token) {
            return found[1].parse().ok();
        }
        let mask = match token
            .strip_prefix("0x")
            .or_else(|| token.strip_prefix("0X"))
        {
            Some(digits) => u64::from_str_radix(digits, 16).ok()?,
            None => token.parse::<u64>().ok()?,
        };
        mask.is_power_of_two().then(|| mask.trailing_zeros())
    }

    // entiny: read out of what the class serializes, stock can lag or diverge from the published layer
    fn layout(&self, body: &str, fields: &HashSet<&str>) -> Layout {
        let mut out = Layout::new();
        let mut put = |field: &str, word: &str, bit: u32| {
            out.insert(field.to_owned(), (word.to_owned(), bit));
        };
        for found in self.set.captures_iter(body) {
            if let Some(bit) = self.bit(&found[2])
                && fields.contains(&found[1])
                && fields.contains(&found[3])
            {
                put(&found[3], &found[1], bit);
            }
        }
        let mut from = 0;
        while let Some(found) = self.ternary.captures_at(body, from) {
            let whole = found.get(0).map_or(0..0, |m| m.range());
            if !found[1].ends_with(&found[3]) {
                from = whole.start + 1;
                continue;
            }
            if let Some(bit) = self.bit(&found[4])
                && fields.contains(&found[3])
                && fields.contains(&found[2])
            {
                put(&found[2], &found[3], bit);
            }
            from = whole.end;
        }
        for found in self.gate.captures_iter(body) {
            let pick = |a: usize, b: usize| {
                found
                    .get(a)
                    .or_else(|| found.get(b))
                    .map_or("", |m| m.as_str())
            };
            let word = pick(1, 3);
            let Some(bit) = self.bit(pick(2, 4)).filter(|_| fields.contains(word)) else {
                continue;
            };
            let start = found.get(0).map_or(0, |m| m.end());
            let bytes = body.as_bytes();
            let mut depth = 1;
            let mut end = start;
            while end < bytes.len() && depth > 0 {
                match bytes[end] {
                    b'{' => depth += 1,
                    b'}' => depth -= 1,
                    _ => {}
                }
                end += 1;
            }
            let block = String::from_utf8_lossy(&bytes[start..end.saturating_sub(1).max(start)]);
            for id in self.word.find_iter(&block) {
                if fields.contains(id.as_str()) {
                    put(id.as_str(), word, bit);
                }
            }
        }
        out
    }

    // entiny: layer variants too, the bridge can hand a plugin one read out of local storage
    fn table(&self, raw: &[Class]) -> IndexMap<i32, Layout> {
        let mut by_name: HashMap<&str, usize> = HashMap::new();
        for (at, class) in raw.iter().enumerate() {
            by_name.entry(&class.name).or_insert(at);
        }
        let mut out = IndexMap::new();
        for (at, class) in raw.iter().enumerate() {
            let Some(body) = class.serialize_body.as_deref() else {
                continue;
            };
            if class.is_abstract || class.constructor.is_none() {
                continue;
            }
            let mut fields = HashSet::new();
            let mut seen = HashSet::new();
            let mut current = Some(at);
            while let Some(link) = current.filter(|link| seen.insert(*link)) {
                fields.extend(raw[link].fields.iter().map(|f| f.name.as_str()));
                current = raw[link]
                    .super_name
                    .as_deref()
                    .and_then(|name| by_name.get(name).copied());
            }
            let layout = self.layout(body, &fields);
            if !layout.is_empty() {
                out.insert(constructor_id(class), layout);
            }
        }
        out
    }
}

struct Row {
    name: String,
    kind: char,
    ids: Vec<i32>,
}

// entiny: legacy and layer variants resolve to the current wire name, a grant scope check needs that
fn constructor_rows(raw: &[Class], graph: &Graph, serializable: &[usize]) -> Vec<Row> {
    let mut index = Index::default();
    for (at, class) in raw.iter().enumerate() {
        index.add(class, at);
    }
    let mut targets: HashMap<(&str, &str), &str> = HashMap::new();
    let mut ids: HashMap<&str, IndexSet<i32>> = HashMap::new();
    for at in serializable {
        let node = &graph.nodes[*at];
        targets.insert((&node.class.container, &node.class.name), &node.tl_name);
        ids.entry(&node.tl_name)
            .or_default()
            .insert(constructor_id(node.class));
    }
    for (at, class) in raw.iter().enumerate() {
        if class.is_abstract || class.constructor.is_none() {
            continue;
        }
        let id = constructor_id(class);
        let mut seen = HashSet::from([at]);
        let mut current = class;
        while let Some(name) = current.super_name.as_deref().filter(|n| *n != "TLObject") {
            let Some(parent) = index
                .resolve(&current.container, name)
                .filter(|parent| seen.insert(*parent))
            else {
                break;
            };
            current = &raw[parent];
            if let Some(target) = targets.get(&(current.container.as_str(), current.name.as_str()))
            {
                ids.entry(target).or_default().insert(id);
            }
        }
    }
    let mut rows = serializable
        .iter()
        .map(|at| {
            let node = &graph.nodes[*at];
            let kind = if node.class.response.is_some() {
                'm'
            } else if graph.is_update(*at) {
                'u'
            } else {
                'c'
            };
            let mut found = ids[node.tl_name.as_str()]
                .iter()
                .copied()
                .collect::<Vec<_>>();
            found.sort_by_key(|id| *id as u32);
            Row {
                name: node.tl_name.clone(),
                kind,
                ids: found,
            }
        })
        .collect::<Vec<_>>();
    rows.sort_by(|a, b| locale(&a.name, &b.name));
    rows
}

#[derive(Default)]
struct Tree {
    lines: Vec<String>,
    children: IndexMap<String, Tree>,
}

impl Tree {
    fn namespace(&mut self, name: Option<&str>) -> &mut Tree {
        match name {
            Some(name) => self.children.entry(name.to_owned()).or_default(),
            None => self,
        }
    }

    fn render(&self, indent: &str, out: &mut Vec<String>) {
        out.extend(self.lines.iter().map(|line| {
            if line.is_empty() {
                String::new()
            } else {
                format!("{indent}{line}")
            }
        }));
        let mut children = self.children.iter().collect::<Vec<_>>();
        children.sort_by(|a, b| locale(a.0, b.0));
        for (name, child) in children {
            out.push(format!("{indent}namespace {name} {{"));
            child.render(&format!("{indent}  "), out);
            out.push(format!("{indent}}}"));
        }
    }
}

struct Own {
    lines: Vec<String>,
    shadowed: Vec<String>,
}

// entiny: a class without fields of its own is not emitted, whatever it shadows travels past it
fn extends(
    graph: &Graph,
    own: &HashMap<usize, Own>,
    from: Option<usize>,
    seed: &[String],
) -> String {
    let mut omit = seed.iter().map(String::as_str).collect::<IndexSet<_>>();
    let mut current = from;
    while let Some(at) = current {
        if let Some(info) = own.get(&at) {
            if !info.lines.is_empty() {
                let base = graph.nodes[at].base_reference();
                if omit.is_empty() {
                    return format!(" extends {base}");
                }
                let quoted = omit
                    .iter()
                    .map(|name| format!("'{name}'"))
                    .collect::<Vec<_>>()
                    .join(" | ");
                return format!(" extends Omit<{base}, {quoted}>");
            }
            omit.extend(info.shadowed.iter().map(String::as_str));
        }
        current = graph.nodes[at].parent;
    }
    String::new()
}

fn load_schema(dir: &Path) -> Result<IndexMap<i32, Schema>> {
    let mut layers = names(dir)?
        .into_iter()
        .filter_map(|(name, _)| {
            let number = name.strip_suffix(".json")?;
            (!number.is_empty() && number.bytes().all(|b| b.is_ascii_digit()))
                .then(|| number.parse::<u64>().ok())?
        })
        .collect::<Vec<_>>();
    layers.sort_by(|a, b| b.cmp(a));
    let flagged = Regex::new(r"^flags(?-u:\d)*\.(?-u:\d)+\?")?;
    let mut out = IndexMap::new();
    for layer in layers {
        let json: Value = serde_json::from_str(&read(&dir.join(format!("{layer}.json")))?)?;
        for (list, method) in [("constructors", false), ("methods", true)] {
            for item in json
                .get(list)
                .and_then(Value::as_array)
                .into_iter()
                .flatten()
            {
                let id = match item.get("id") {
                    Some(Value::String(text)) => parse_id(text),
                    Some(other) => other.as_i64().unwrap_or(0) as i32,
                    None => 0,
                };
                if out.contains_key(&id) {
                    continue;
                }
                let mut optional = IndexMap::new();
                for param in item
                    .get("params")
                    .and_then(Value::as_array)
                    .into_iter()
                    .flatten()
                {
                    let text = |key: &str| param.get(key).and_then(Value::as_str).unwrap_or("");
                    let kind = text("type");
                    optional.insert(
                        text("name").to_owned(),
                        flagged.is_match(kind) && !kind.ends_with("?true"),
                    );
                }
                let name = item
                    .get("predicate")
                    .filter(|v| !v.is_null())
                    .or_else(|| item.get("method"))
                    .and_then(Value::as_str)
                    .ok_or_else(|| {
                        format!(
                            "layer {layer}: {} without a name",
                            if method { "method" } else { "constructor" }
                        )
                    })?;
                out.insert(
                    id,
                    Schema {
                        name: name.to_owned(),
                        optional,
                    },
                );
            }
        }
    }
    Ok(out)
}

fn load_int53(file: &Path) -> Result<IndexMap<String, IndexSet<String>>> {
    let json: Value = serde_json::from_str(&read(file)?)?;
    let mut out = IndexMap::new();
    for section in ["class", "method"] {
        for (name, fields) in json
            .get(section)
            .and_then(Value::as_object)
            .into_iter()
            .flatten()
        {
            if let Some(fields) = fields.as_array() {
                out.insert(
                    name.clone(),
                    fields
                        .iter()
                        .filter_map(Value::as_str)
                        .map(str::to_owned)
                        .collect(),
                );
            }
        }
    }
    Ok(out)
}

fn java_files(dir: &Path, out: &mut Vec<PathBuf>) -> Result<()> {
    let mut folders = Vec::new();
    for (name, kind) in names(dir)? {
        if name.starts_with('.') {
            continue;
        }
        if kind.is_dir() {
            folders.push(dir.join(name));
        } else if name.ends_with(".java") {
            out.push(dir.join(name));
        }
    }
    for folder in folders {
        java_files(&folder, out)?;
    }
    Ok(())
}

fn parse_all(tgnet: &Path, warnings: &mut Vec<Warning>) -> Result<Vec<Class>> {
    let main = tgnet.join("TLRPC.java");
    let mut schema = vec![main.clone()];
    java_files(&tgnet.join("tl"), &mut schema)?;
    // entiny: the root also holds base classes like TLMethod, their parse warnings mean nothing
    let aux = names(tgnet)?
        .into_iter()
        .filter(|(name, kind)| !kind.is_dir() && name.ends_with(".java") && !name.starts_with('.'))
        .map(|(name, _)| tgnet.join(name))
        .filter(|path| *path != main)
        .collect::<Vec<_>>();
    let parser = Parser::new()?;
    let mut classes = Vec::new();
    let mut ignored = Vec::new();
    for (files, strict) in [(&schema, true), (&aux, false)] {
        for file in files {
            let name = file
                .file_name()
                .map_or_else(String::new, |n| n.to_string_lossy().into_owned());
            let sink = if strict { &mut *warnings } else { &mut ignored };
            classes.extend(parser.parse(&read(file)?, name.trim_end_matches(".java"), &name, sink));
        }
    }
    Ok(classes)
}

fn stamp(tgnet: &Path, properties: &Path) -> Result<(String, String)> {
    let found = |pattern: &str, text: &str| -> Result<String> {
        Ok(Regex::new(pattern)?
            .captures(text)
            .map_or_else(|| "unknown".to_owned(), |c| c[1].trim().to_owned()))
    };
    Ok((
        found(
            r"public static final int LAYER = ((?-u:\d)+)",
            &read(&tgnet.join("TLRPC.java"))?,
        )?,
        found(r"(?m)^APP_VERSION_NAME=([^\r\n]+)", &read(properties)?)?,
    ))
}

fn header(layer: &str, version: &str) -> String {
    format!(
        r#"// GENERATED by `cargo entiny generate-tl` from worktree/TMessagesProj/src/main/java/org/telegram/tgnet.
// do not edit by hand - `cargo entiny setup` regenerates it, or run the script after a rebase.
//
// @layer {layer}
// @appVersion {version}
//
// these two are the file's identity: everything below is the schema of *that* app build. published
// as a versioned sdk package, this is what a plugin author pins against - and what to compare with
// `inu.info().layer` when a plugin has to run on an app older than the sdk it was built with.

/**
 * every TL type stock's tgnet layer knows about, shaped the way the plugin bridge actually
 * serializes it. this is *android's* schema, not the wire schema: stock carries `//custom` fields
 * that never touch the network (marked below), lags the current layer on some constructors, and
 * omits everything the app doesn't use.
 *
 * how java types land in js:
 * - `long` -> `number` where telegram guarantees the value fits in 53 bits (user/chat/channel ids,
 *   file sizes), `string` otherwise, so the rest of int64 survives a js number. a long accepts
 *   either back; a number past `Number.MAX_SAFE_INTEGER` is refused.
 * - `byte[]` -> `Uint8Array` (a base64 string is also accepted when writing).
 * - `ArrayList<T>` -> `T[]`; `HashMap<String, V>` and `SparseArray<V>` -> `Record<string, V>`.
 * - fields whose java type has no json mapping (raw arrays, app-internal classes) are absent here
 *   because the bridge drops them from snapshots too.
 *
 * optionality is read off each constructor's `readParams`: a field assigned unconditionally is
 * required, a flag-gated one is optional. that makes it accurate for reads and permissive for
 * writes. a few fields are optional here but always present in practice - `readParams` assigns
 * them in both arms of an `if`, which this doesn't try to detect.
 *
 * `Raw*` is one concrete constructor, `Type*` the union of a base class's constructors -
 * discriminate on `_`. `$base` holds the interfaces the `Raw*` types extend, one per java class
 * that carries fields of its own - a class that adds nothing is skipped and whoever extended it
 * reaches past to the nearest one that does, so the chain here is shorter than java's. you never
 * need to name any of them.
 */"#
    )
}

fn write_if_changed(path: &Path, content: &str) -> Result<bool> {
    if fs::read(path).is_ok_and(|current| current == content.as_bytes()) {
        return Ok(false);
    }
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(path, content)?;
    Ok(true)
}

fn sorted<T: Ord>(items: impl IntoIterator<Item = T>) -> Vec<T> {
    let mut out = items.into_iter().collect::<Vec<_>>();
    out.sort();
    out
}

fn union(name: &str, members: Vec<String>) -> Vec<String> {
    let mut out = vec![format!("type {name} =")];
    out.extend(members.into_iter().map(|m| format!("  | {m}")));
    out.push(String::new());
    out
}

fn own_fields(
    graph: &Graph,
    at: usize,
    words: &[&str],
    generic: &Regex,
    dropped: &mut Vec<String>,
) -> Own {
    let class: &Class = graph.nodes[at].class;
    let mut lines = Vec::new();
    for field in &class.fields {
        // entiny: the bridge derives flag words from field presence and never exposes them
        if EXCLUDED.contains(&field.name.as_str()) || words.contains(&field.name.as_str()) {
            continue;
        }
        let long = graph.mode(at, &field.name, &field.java);
        let Some(mapped) = graph.map_type(&field.java, at, long, generic) else {
            dropped.push(format!("{}.{}: {}", class.name, field.name, field.java));
            continue;
        };
        if field.custom {
            lines.push("/** app-local, never sent over the wire */".to_owned());
        }
        lines.push(format!("{}?: {mapped}", field.name));
    }
    // entiny: java lets a subclass redeclare a field under another type, so the inherited one goes
    let mut shadowed = Vec::new();
    if let Some(parent) = graph.nodes[at].parent {
        for field in &class.fields {
            let Some((owner, position)) = graph.inherited[parent].get(field.name.as_str()).copied()
            else {
                continue;
            };
            let java = graph.field_type(owner, position);
            let name = field.name.as_str();
            let before = graph.mode(owner, name, java);
            let before = graph.map_type(java, owner, before, generic);
            let after = graph.mode(at, name, &field.java);
            if before != graph.map_type(&field.java, at, after, generic) {
                shadowed.push(field.name.clone());
            }
        }
    }
    Own { lines, shadowed }
}

fn constructor_fields(
    graph: &Graph,
    at: usize,
    schema: &IndexMap<i32, Schema>,
    words: &[&str],
    generic: &Regex,
) -> Vec<String> {
    let node = &graph.nodes[at];
    let names = match node.schema.and_then(|key| schema.get(&key)) {
        Some(entry) => entry
            .optional
            .iter()
            .filter(|(_, optional)| !**optional)
            .map(|(name, _)| name.as_str())
            .collect::<Vec<_>>(),
        None => node.class.required.iter().map(String::as_str).collect(),
    };
    let mut required = Vec::new();
    let mut declared = HashSet::new();
    for name in names {
        if node.flagged(name) || words.contains(&name) {
            continue;
        }
        let Some((owner, position)) = graph.inherited[at].get(name).copied() else {
            continue;
        };
        let java = graph.field_type(owner, position);
        if let Some(mapped) = graph.map_type(java, owner, node.long_mode(name), generic) {
            required.push(format!("  {name}: {mapped}"));
            declared.insert(name);
        }
    }
    // entiny: a base shared by constructors that disagree types the long as either, narrow it
    for (&name, &(owner, position)) in &graph.inherited[at] {
        if declared.contains(name) || words.contains(&name) {
            continue;
        }
        let java = graph.field_type(owner, position);
        if graph.mode(owner, name, java) != Long::Mixed {
            continue;
        }
        if let Some(mapped) = graph.map_type(java, owner, node.long_mode(name), generic) {
            required.push(format!("  {name}?: {mapped}"));
        }
    }
    required
}

fn method_return(graph: &Graph, node: &Node) -> Option<String> {
    let class = node.class;
    let response = class.response.as_ref()?;
    let inner = graph
        .index
        .resolve(&class.container, response)
        .filter(|target| graph.keeps.contains(target))
        .map_or_else(
            || {
                match response.as_str() {
                    "Int" => "number",
                    "Long" | "String" => "string",
                    _ => "tl.TypeTlObject",
                }
                .to_owned()
            },
            |target| graph.nodes[target].reference(),
        );
    let array = if class.response_vector { "[]" } else { "" };
    Some(format!("  '{}': {inner}{array}", node.tl_name))
}

fn union_members(graph: &Graph, at: usize) -> Vec<String> {
    let mut members = Vec::new();
    let mut queue = vec![at];
    while let Some(link) = queue.pop() {
        if graph.nodes[link].serializable() {
            members.push(graph.nodes[link].reference());
        }
        queue.extend(&graph.nodes[link].children);
    }
    members.sort();
    members
}

struct Declarations {
    base: Tree,
    main: Tree,
    serializable: Vec<usize>,
}

fn declarations(
    graph: &Graph,
    schema: &IndexMap<i32, Schema>,
    words: &[&str],
    generic: &Regex,
    dropped: &mut Vec<String>,
) -> Declarations {
    let mut base = Tree::default();
    let mut main = Tree::default();
    let mut returns = Vec::new();
    let mut serializable = Vec::new();
    let own = graph
        .kept
        .iter()
        .map(|&at| (at, own_fields(graph, at, words, generic, dropped)))
        .collect::<HashMap<_, _>>();

    let mut order = graph.kept.clone();
    order.sort_by(|a, b| locale(&graph.nodes[*a].class.name, &graph.nodes[*b].class.name));
    for at in order {
        let fields = &own[&at];
        let node = &graph.nodes[at];
        let class = node.class;
        if !fields.lines.is_empty() {
            let clause = extends(graph, &own, node.parent, &fields.shadowed);
            let lines = &mut base.namespace(Some(&class.container)).lines;
            lines.push(format!("interface {}{clause} {{", class.name));
            lines.extend(fields.lines.iter().map(|line| format!("  {line}")));
            lines.push("}".to_owned());
            lines.push(String::new());
        }

        let id = &node.id;
        let lines = &mut main.namespace(node.namespace.as_deref()).lines;
        if node.serializable() {
            serializable.push(at);
            let clause = extends(graph, &own, Some(at), &[]);
            lines.push(format!("interface {id}{clause} {{"));
            lines.push(format!("  _: '{}'", node.tl_name));
            lines.extend(constructor_fields(graph, at, schema, words, generic));
            lines.push("}".to_owned());
            lines.push(String::new());
            if let Some(response) = method_return(graph, node) {
                returns.push(response);
            }
        } else {
            let members = union_members(graph, at);
            if members.is_empty() {
                lines.push(format!("type {id} = never"));
                lines.push(String::new());
            } else {
                lines.extend(union(id, members));
            }
        }
    }

    let references = |methods_only: bool| {
        sorted(
            serializable
                .iter()
                .filter(|at| !methods_only || graph.nodes[**at].class.response.is_some())
                .map(|at| graph.nodes[*at].reference()),
        )
    };
    returns.sort();
    main.lines
        .push("/** every constructor the bridge can produce, discriminated on `_` */".to_owned());
    main.lines.extend(union("TypeTlObject", references(false)));
    main.lines
        .push("/** every constructor `invokeRpc` accepts */".to_owned());
    main.lines.extend(union("TypeRpcMethod", references(true)));
    main.lines
        .push("/** what each method resolves to */".to_owned());
    main.lines.push("interface RpcCallReturn {".to_owned());
    main.lines.extend(returns);
    main.lines.push("}".to_owned());
    main.lines.push(String::new());

    Declarations {
        base,
        main,
        serializable,
    }
}

fn render_table(
    rows: &[Row],
    flag_table: &IndexMap<i32, Layout>,
    int53_by_id: &IndexMap<i32, IndexSet<&str>>,
    words: &[&str],
    namespaces: &HashSet<String>,
    overrides: &IndexMap<String, String>,
    generated: &[tlgen_lists::Generated],
) -> String {
    let mut tokens: IndexMap<i32, Vec<String>> = IndexMap::new();
    for row in rows {
        for id in &row.ids {
            tokens
                .entry(*id)
                .or_default()
                .push(format!("{}:{}", row.kind, row.name));
        }
    }
    for class in generated {
        if let Some(name) = &class.class {
            tokens.entry(class.id).or_default().push(format!("g:{name}"));
        }
    }
    for (id, layout) in flag_table {
        for (name, (word, bit)) in layout {
            let marker = if words.first() == Some(&word.as_str()) {
                ""
            } else {
                "+"
            };
            tokens
                .entry(*id)
                .or_default()
                .push(format!("f:{name}={marker}{bit}"));
        }
    }
    for (id, fields) in int53_by_id {
        for field in sorted(fields.iter().copied()) {
            tokens.entry(*id).or_default().push(format!("i:{field}"));
        }
    }
    let mut table = vec![
        "# GENERATED by `cargo entiny generate-tl` from worktree/TMessagesProj/src/main/java/org/telegram/tgnet,".to_owned(),
        "# TMessagesProj_AppTests/tlscheme and assets/scripts/data/int53-overrides.json. read by TlTables.".to_owned(),
        "# do not edit by hand - `cargo entiny setup` regenerates it, or run the script after a rebase.".to_owned(),
        format!("words {}", words.join(" ")),
        format!("ns {}", sorted(namespaces.iter().map(String::as_str)).join(" ")),
    ];
    let mut named = overrides.iter().collect::<Vec<_>>();
    named.sort_by(|a, b| locale(a.0, b.0));
    table.extend(
        named
            .iter()
            .map(|(class, name)| format!("name {class} {name}")),
    );
    let mut ordered = tokens.iter().collect::<Vec<_>>();
    ordered.sort_by_key(|(id, _)| **id as u32);
    table.extend(
        ordered
            .iter()
            .map(|(id, found)| format!("{:x} {}", **id as u32, found.join(" "))),
    );
    table.push(String::new());
    table.join("\n")
}

fn add_generated(rows: &mut Vec<Row>, generated: &[tlgen_lists::Generated]) {
    let mut at = rows
        .iter()
        .enumerate()
        .map(|(at, row)| ((row.kind == 'm', row.name.clone()), at))
        .collect::<HashMap<_, _>>();
    for class in generated {
        let found = *at
            .entry((class.kind == 'm', class.name.clone()))
            .or_insert_with(|| {
                rows.push(Row {
                    name: class.name.clone(),
                    kind: class.kind,
                    ids: Vec::new(),
                });
                rows.len() - 1
            });
        if !rows[found].ids.contains(&class.id) {
            rows[found].ids.push(class.id);
        }
    }
    rows.sort_by(|a, b| locale(&a.name, &b.name));
}

fn render_vocabulary(rows: &[Row]) -> String {
    let mut vocabulary = vec![
        "# GENERATED by `cargo entiny generate-tl`: the rpc method and update vocabularies that `inu check`".to_owned(),
        "# validates a manifest against. do not edit by hand.".to_owned(),
    ];
    for kind in ['m', 'u'] {
        let found = sorted(
            rows.iter()
                .filter(|row| row.kind == kind)
                .map(|row| row.name.as_str())
                .collect::<HashSet<_>>(),
        );
        vocabulary.extend(found.iter().map(|name| format!("{kind} {name}")));
    }
    vocabulary.push(String::new());
    vocabulary.join("\n")
}

pub fn generate(root: &Path, candidates: Option<&Path>) -> Result<bool> {
    if !native(root, "engine/inugram/types/package.json").is_file() {
        return Err("Missing inugram SDK. Check out entinyGram/engine at engine/ before generating TL types.".into());
    }
    let worktree = root.join("worktree");
    let tgnet = native(&worktree, "TMessagesProj/src/main/java/org/telegram/tgnet");
    let mut warnings = Vec::new();
    step("parsing tgnet sources");
    let raw = parse_all(&tgnet, &mut warnings)?;
    let generated = tlgen_lists::load(&worktree)?;
    let layer = Regex::new(r"_layer(?-u:\d)+$")?;
    let generic = Regex::new(r"^((?-u:[\w.$])+)<(.+)>$")?;
    let mut graph = Graph::build(&raw, &layer, &mut warnings);
    step("joining against tlscheme dumps");
    let schema = load_schema(&native(&worktree, "TMessagesProj_AppTests/tlscheme"))?;
    let namespaces = schema
        .values()
        .filter_map(|entry| entry.name.split_once('.'))
        .filter(|(ns, _)| !ns.is_empty())
        .map(|(ns, _)| ns.to_owned())
        .collect::<HashSet<_>>();
    let overrides = graph.assign_names(&schema, &namespaces, &mut warnings);

    let flags = Flags::new()?;
    let flag_table = flags.table(&raw);
    let words = sorted(
        flag_table
            .values()
            .flat_map(|layout| layout.values().map(|(word, _)| word.as_str()))
            .collect::<HashSet<_>>(),
    );
    for at in graph.serializable() {
        let id = constructor_id(graph.nodes[at].class);
        graph.nodes[at].flags = flag_table.get(&id);
    }
    let int53 = load_int53(&native(root, "assets/scripts/data/int53-overrides.json"))?;
    let unmatched = graph.assign_int53(&int53);
    let mut missing = IndexSet::new();
    if let Some(file) = candidates {
        for (at, found) in graph.match_int53(&load_int53(file)?) {
            let node = &graph.nodes[at];
            for name in found {
                if !node.int53.contains(&name) {
                    missing.insert(format!("{}.{name}", base_name(&node.tl_name)));
                }
            }
        }
    }
    graph.assign_modes();
    graph.assign_references();

    step(&format!("emitting {} types", graph.kept.len()));
    let mut dropped = Vec::new();
    let Declarations {
        base,
        main,
        serializable,
    } = declarations(&graph, &schema, &words, &generic, &mut dropped);
    let (layer_number, version) = stamp(&tgnet, &worktree.join("gradle.properties"))?;
    let mut out = vec![
        header(&layer_number, &version),
        String::new(),
        "declare namespace tl {".to_owned(),
    ];
    main.render("  ", &mut out);
    out.push("  namespace $base {".to_owned());
    base.render("    ", &mut out);
    out.extend(["  }".to_owned(), "}".to_owned(), String::new()]);
    let mut changed = write_if_changed(
        &native(root, "engine/inugram/types/android.tl.d.ts"),
        &out.join("\n"),
    )?;

    for w in &warnings {
        warn(&format!("{}:{} {}", w.file, w.line, w.message));
    }
    for entry in &dropped {
        warn(&format!("no json mapping, field dropped: {entry}"));
    }
    let generated_int53 = generated
        .iter()
        .filter_map(|class| Some((class, int53.get(&class.name)?)))
        .collect::<Vec<_>>();
    let claimed = generated_int53
        .iter()
        .flat_map(|(class, fields)| fields.iter().map(move |field| format!("{}.{field}", class.name)))
        .collect::<HashSet<_>>();
    for entry in unmatched.iter().filter(|entry| !claimed.contains(*entry)) {
        warn(&format!(
            "int53 override matches no long field stock declares: {entry}"
        ));
    }
    for entry in &missing {
        warn(&format!(
            "int53 override missing for a long field stock declares: {entry}"
        ));
    }
    if words.len() > 2 {
        warn(&format!(
            "more than two flag words in use ({}); the table format assumes at most two",
            words.join(", ")
        ));
    }

    let mut rows = constructor_rows(&raw, &graph, &serializable);
    add_generated(&mut rows, &generated);
    step(&format!(
        "ctor id table: {} names, {} ids",
        rows.len(),
        rows.iter().map(|row| row.ids.len()).sum::<usize>()
    ));

    let int53_by_name = serializable
        .iter()
        .map(|at| (graph.nodes[*at].tl_name.as_str(), &graph.nodes[*at].int53))
        .collect::<HashMap<_, _>>();
    let mut int53_by_id: IndexMap<i32, IndexSet<&str>> = IndexMap::new();
    for row in &rows {
        let Some(fields) = int53_by_name
            .get(row.name.as_str())
            .filter(|f| !f.is_empty())
        else {
            continue;
        };
        for id in &row.ids {
            int53_by_id
                .entry(*id)
                .or_default()
                .extend(fields.iter().map(String::as_str));
        }
    }
    for (class, fields) in &generated_int53 {
        int53_by_id
            .entry(class.id)
            .or_default()
            .extend(fields.iter().map(String::as_str));
    }
    let mut layouts = flag_table.clone();
    for class in &generated {
        if !class.gates.is_empty() {
            layouts.entry(class.id).or_insert_with(|| {
                class
                    .gates
                    .iter()
                    .map(|(field, word, bit)| (field.clone(), (word.clone(), *bit)))
                    .collect()
            });
        }
    }
    step(&format!(
        "int53 table: {} constructors, {} overrides unmatched",
        int53_by_id.len(),
        unmatched.len()
    ));

    let table = render_table(
        &rows,
        &layouts,
        &int53_by_id,
        &words,
        &namespaces,
        &overrides,
        &generated,
    );
    changed |= write_if_changed(
        &native(root, "src/core/src/main/resources/tl_tables.txt"),
        &table,
    )?;

    changed |= write_if_changed(
        &native(root, "engine/inugram/types/tl-names.txt"),
        &render_vocabulary(&rows),
    )?;

    // entiny: stock's layer dumps state the same layout independently, disagreement is worth seeing
    let mut disagreements = 0;
    let mut matched = 0;
    for at in &serializable {
        let Some(entry) = graph.nodes[*at].schema.and_then(|key| schema.get(&key)) else {
            continue;
        };
        matched += 1;
        disagreements += entry
            .optional
            .iter()
            .filter(|(name, optional)| {
                **optional
                    && !graph.nodes[*at].flagged(name)
                    && graph.inherited[*at].contains_key(name.as_str())
            })
            .count();
    }
    step(&format!(
        "{disagreements} fields the schema gates but stock doesn't"
    ));
    step(&format!(
        "{matched}/{} constructors matched a layer dump; {} need a name override, {} fall back to the prefix rule",
        serializable.len(),
        overrides.len(),
        serializable.len() - matched
    ));
    step(&format!(
        "{} constructors, {} unions, {} methods",
        serializable.len(),
        graph.kept.len() - serializable.len(),
        serializable
            .iter()
            .filter(|&&at| graph.nodes[at].class.response.is_some())
            .count()
    ));
    Ok(changed)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tl_parser::Field;

    #[test]
    fn nested_generic_arguments_split_only_at_top_level() {
        assert_eq!(
            split_arguments("String, Map<String, List<Long>>"),
            ["String", "Map<String, List<Long>>"]
        );
    }

    #[test]
    fn long_mode_tracks_which_class_declares_each_field() {
        let field = || Field {
            name: "id".into(),
            java: "long".into(),
            custom: false,
        };
        let child = |name: &str| Class {
            name: name.into(),
            super_name: Some("Base".into()),
            constructor: Some("1".into()),
            ..Class::default()
        };
        let classes = [
            Class {
                name: "Base".into(),
                super_name: Some("TLObject".into()),
                fields: vec![field()],
                ..Class::default()
            },
            child("Number"),
            child("Text"),
            Class {
                fields: vec![field()],
                ..child("Shadow")
            },
        ];
        let mut graph = Graph::build(&classes, &Regex::new("_layer").unwrap(), &mut Vec::new());
        graph.nodes[1].int53.insert("id".into());
        graph.nodes[3].int53.insert("id".into());
        graph.assign_modes();
        assert!(graph.mode(0, "id", "long") == Long::Mixed);
        assert!(graph.mode(3, "id", "long") == Long::Number);
    }
}
