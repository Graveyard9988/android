use crate::{
    Result,
    collate::locale,
    icons::number,
    repo::{names, native, read},
};
use indexmap::IndexMap;
use regex::Regex;
use std::{collections::HashMap, fs, path::Path};

const DENSITIES: &[&str] = &[
    "drawable-xxhdpi",
    "drawable-xhdpi",
    "drawable-hdpi",
    "drawable-mdpi",
    "drawable-nodpi",
    "drawable",
];

const HEAD: &str = r#"<!doctype html>
<meta charset="utf-8">
<title>icons</title>
<style>
  body { margin: 0; padding: 16px; font: 11px/1.3 system-ui; background: #222; color: #ccc; }
  body.light { background: #ddd; color: #333; }
  header { position: sticky; top: 0; padding: 8px 0; background: inherit; display: flex; gap: 8px; }
  input { flex: 1; font-size: 14px; padding: 6px 10px; }
  main { display: grid; grid-template-columns: repeat(auto-fill, minmax(110px, 1fr)); gap: 4px; }
  figure { margin: 0; padding: 8px 4px; text-align: center; cursor: pointer; border-radius: 6px; overflow: hidden; }
  figure:hover { background: #8884; }
  figure > :first-child { width: 36px; height: 36px; object-fit: contain; }
  figcaption { margin-top: 6px; word-break: break-all; }
</style>
<header>
"#;

const SCRIPT: &str = r#"<script>
  const figures = [...document.querySelectorAll('figure')]
  document.querySelector('input').addEventListener('input', (e) => {
    const query = e.target.value.toLowerCase()
    for (const figure of figures) figure.hidden = !figure.dataset.name.includes(query)
  })
  document.querySelector('main').addEventListener('click', (e) => {
    const figure = e.target.closest('figure')
    if (figure) navigator.clipboard.writeText(figure.dataset.name)
  })
</script>
"#;

// entiny: theme and resource references are tinted at runtime anyway
fn color(value: &str) -> String {
    let Some(hex) = value.strip_prefix('#') else {
        return "currentColor".to_owned();
    };
    match (hex.len(), hex.is_ascii()) {
        (8, true) => format!("#{}{}", &hex[2..], &hex[..2]),
        (4, true) => format!("#{}{}", &hex[1..], &hex[..1]),
        _ => value.to_owned(),
    }
}

fn negated(text: &str) -> String {
    let value = -number(text);
    if value == 0.0 {
        "0".to_owned()
    } else {
        value.to_string()
    }
}

fn svg(xml: &str, tags: &Regex, attributes: &Regex) -> Option<String> {
    let mut out = String::new();
    for found in tags.captures_iter(xml) {
        let closing = &found[1] == "/";
        let self_closing = &found[4] == "/";
        let attrs = attributes
            .captures_iter(&found[3])
            .map(|c| (c[1].replacen("android:", "", 1), c[2].to_owned()))
            .collect::<HashMap<_, _>>();
        let get = |key: &str| attrs.get(key).map(String::as_str);
        let set = |key: &str| get(key).filter(|v| !v.is_empty());
        let or =
            |key: &'static str, fallback: &'static str| get(key).unwrap_or(fallback).to_owned();
        match &found[2] {
            "vector" => {
                if closing {
                    return Some(format!("{out}</svg>"));
                }
                out += &format!(
                    "<svg viewBox=\"0 0 {} {}\">",
                    or("viewportWidth", "undefined"),
                    or("viewportHeight", "undefined")
                );
            }
            "group" => {
                if closing {
                    out += "</g>";
                    continue;
                }
                let (x, y) = (or("pivotX", "0"), or("pivotY", "0"));
                out += &format!(
                    "<g transform=\"translate({} {}) rotate({} {x} {y}) translate({x} {y}) scale({} {}) translate({} {})\">{}",
                    or("translateX", "0"),
                    or("translateY", "0"),
                    or("rotation", "0"),
                    or("scaleX", "1"),
                    or("scaleY", "1"),
                    negated(&x),
                    negated(&y),
                    if self_closing { "</g>" } else { "" }
                );
            }
            "path" if !closing => {
                let Some(data) = set("pathData") else {
                    continue;
                };
                let rule = if get("fillType") == Some("evenOdd") {
                    "evenodd"
                } else {
                    "nonzero"
                };
                out += &format!(
                    "<path d=\"{data}\" fill=\"{}\" fill-rule=\"{rule}\"",
                    get("fillColor").map_or_else(|| "none".to_owned(), color)
                );
                if let Some(alpha) = set("fillAlpha") {
                    out += &format!(" fill-opacity=\"{alpha}\"");
                }
                if let Some(stroke) = set("strokeColor") {
                    out += &format!(
                        " stroke=\"{}\" stroke-width=\"{}\" stroke-linecap=\"{}\" stroke-linejoin=\"{}\"",
                        color(stroke),
                        or("strokeWidth", "0"),
                        or("strokeLineCap", "butt"),
                        or("strokeLineJoin", "miter")
                    );
                    if let Some(alpha) = set("strokeAlpha") {
                        out += &format!(" stroke-opacity=\"{alpha}\"");
                    }
                }
                out += "/>";
            }
            _ => {}
        }
    }
    None
}

fn file_url(path: &Path) -> String {
    let text = path.to_string_lossy().replace('\\', "/");
    let mut out = "file://".to_owned();
    if !text.starts_with('/') {
        out.push('/');
    }
    for byte in text.bytes() {
        if byte <= 0x20 || byte >= 0x7f || b"\"#%<>?`{}[]^|~".contains(&byte) {
            out += &format!("%{byte:02X}");
        } else {
            out.push(byte as char);
        }
    }
    out
}

pub fn generate(root: &Path) -> Result<bool> {
    let resources = native(root, "worktree/TMessagesProj/src/main/res");
    let tags = Regex::new(r#"<(/?)((?-u:[\w-])+)((?:\s+(?-u:[\w:])+="[^"]*")*)\s*(/?)>"#)?;
    let attributes = Regex::new(r#"((?-u:[\w:])+)="([^"]*)""#)?;
    let mut icons: IndexMap<String, String> = IndexMap::new();
    for density in DENSITIES {
        let dir = resources.join(density);
        for (file, _) in names(&dir)? {
            let mut parts = file.split('.');
            let name = parts.next().unwrap_or("");
            if icons.contains_key(name) {
                continue;
            }
            let path = dir.join(&file);
            match parts.next() {
                Some("xml") => {
                    if let Some(markup) = svg(&read(&path)?, &tags, &attributes) {
                        icons.insert(name.to_owned(), markup);
                    }
                }
                Some("webp" | "png") => {
                    let markup = format!("<img loading=\"lazy\" src=\"{}\">", file_url(&path));
                    icons.insert(name.to_owned(), markup);
                }
                _ => {}
            }
        }
    }
    icons.sort_by(|a, _, b, _| locale(a, b));
    let cells = icons
        .iter()
        .map(|(name, markup)| {
            format!("<figure data-name=\"{name}\">{markup}<figcaption>{name}</figcaption></figure>")
        })
        .collect::<Vec<_>>();
    let page = format!(
        "{HEAD}  <input type=\"search\" placeholder=\"filter {} icons, click to copy the name\" autofocus>
  <button onclick=\"document.body.classList.toggle('light')\">background</button>
</header>
<main>{}</main>
{SCRIPT}",
        cells.len(),
        cells.join("\n")
    );
    let folder = root.join("out");
    fs::create_dir_all(&folder)?;
    let file = folder.join("icons.html");
    fs::write(&file, page)?;
    println!("{} icons -> {}", cells.len(), file.display());
    Ok(true)
}
