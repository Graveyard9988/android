use crate::{
    Result,
    links::{ensure_exclude, remove_link},
    repo::step,
};
use regex::Regex;
use serde_json::Value;
use std::{collections::HashMap, fs, path::Path, sync::LazyLock};

const ICON_DP: u32 = 24;

pub type Attrs = HashMap<String, String>;

pub struct Shape {
    pub d: String,
    pub attrs: Attrs,
}

// entiny: follows javascript Number(), where an empty string is zero and junk is not a number
pub fn number(text: &str) -> f64 {
    let text = text.trim();
    if text.is_empty() {
        0.0
    } else {
        text.parse().unwrap_or(f64::NAN)
    }
}

pub fn fmt(n: f64) -> Result<String> {
    if !n.is_finite() {
        return Err(format!("Invalid number: {n}").into());
    }
    let rounded = if n.fract() == 0.0 {
        n
    // entiny: javascript toFixed rounds an exact tie away from zero, rust rounds it to even
    } else if (n * 32.0).fract() == 0.0 && (n.abs() * 10000.0).fract() == 0.5 {
        ((n.abs() * 10000.0).floor() + 1.0).copysign(n) / 10000.0
    } else {
        format!("{n:.4}").parse()?
    };
    Ok(if rounded == 0.0 {
        "0".to_owned()
    } else {
        rounded.to_string()
    })
}

fn get(attrs: &Attrs, key: &str) -> f64 {
    attrs.get(key).map_or(f64::NAN, |v| number(v))
}

fn rect(a: &Attrs) -> Result<String> {
    let optional = |first: &str, second: &str| {
        a.get(first)
            .or_else(|| a.get(second))
            .map_or(0.0, |v| number(v))
    };
    let x = a.get("x").map_or(0.0, |v| number(v));
    let y = a.get("y").map_or(0.0, |v| number(v));
    let w = get(a, "width");
    let h = get(a, "height");
    let rx = optional("rx", "ry");
    let ry = optional("ry", "rx");
    if rx == 0.0 && ry == 0.0 {
        return Ok(format!(
            "M{},{}h{}v{}h{}z",
            fmt(x)?,
            fmt(y)?,
            fmt(w)?,
            fmt(h)?,
            fmt(-w)?
        ));
    }
    let arc = |px: f64, py: f64| -> Result<String> {
        Ok(format!(
            "A{},{} 0 0 1 {},{}",
            fmt(rx)?,
            fmt(ry)?,
            fmt(px)?,
            fmt(py)?
        ))
    };
    Ok([
        format!("M{},{}", fmt(x + rx)?, fmt(y)?),
        format!("H{}", fmt(x + w - rx)?),
        arc(x + w, y + ry)?,
        format!("V{}", fmt(y + h - ry)?),
        arc(x + w - rx, y + h)?,
        format!("H{}", fmt(x + rx)?),
        arc(x, y + h - ry)?,
        format!("V{}", fmt(y + ry)?),
        arc(x + rx, y)?,
        "z".to_owned(),
    ]
    .concat())
}

fn ellipse(cx: f64, cy: f64, rx: f64, ry: f64) -> Result<String> {
    let (r, s) = (fmt(rx)?, fmt(ry)?);
    Ok(format!(
        "M{},{}a{r},{s} 0 1,0 {},0a{r},{s} 0 1,0 {},0z",
        fmt(cx - rx)?,
        fmt(cy)?,
        fmt(2.0 * rx)?,
        fmt(-2.0 * rx)?
    ))
}

fn poly(a: &Attrs, closed: bool) -> Result<String> {
    let points = a.get("points").map_or("", String::as_str).trim();
    static SEPARATORS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[,\s]+").unwrap());
    let numbers = SEPARATORS
        .split(points)
        .map(number)
        .filter(|n| n.is_finite())
        .collect::<Vec<_>>();
    if numbers.len() < 4 {
        return Ok(String::new());
    }
    let mut d = format!("M{},{}", fmt(numbers[0])?, fmt(numbers[1])?);
    for pair in numbers[2..].chunks(2) {
        let y = pair.get(1).copied().unwrap_or(f64::NAN);
        d += &format!("L{},{}", fmt(pair[0])?, fmt(y)?);
    }
    if closed {
        d.push('z');
    }
    Ok(d)
}

fn path_data(tag: &str, a: &Attrs) -> Result<Option<String>> {
    Ok(match tag {
        "path" => a.get("d").cloned(),
        "rect" => Some(rect(a)?),
        "circle" => Some(ellipse(
            get(a, "cx"),
            get(a, "cy"),
            get(a, "r"),
            get(a, "r"),
        )?),
        "ellipse" => Some(ellipse(
            get(a, "cx"),
            get(a, "cy"),
            get(a, "rx"),
            get(a, "ry"),
        )?),
        "line" => Some(format!(
            "M{},{}L{},{}",
            fmt(get(a, "x1"))?,
            fmt(get(a, "y1"))?,
            fmt(get(a, "x2"))?,
            fmt(get(a, "y2"))?
        )),
        "polyline" => Some(poly(a, false)?),
        "polygon" => Some(poly(a, true)?),
        _ => None,
    })
}

fn color(value: &str) -> Result<String> {
    let hex = if value == "currentColor" {
        return Ok("#FFFFFFFF".to_owned());
    } else if let Some(hex) = value.strip_prefix('#') {
        hex.to_uppercase()
    } else {
        match value.to_lowercase().as_str() {
            "white" => "FFFFFF",
            "black" => "000000",
            "red" => "FF0000",
            "green" => "008000",
            "blue" => "0000FF",
            "transparent" => "00000000",
            _ => return Err(format!("Unsupported SVG color: {value}").into()),
        }
        .to_owned()
    };
    let hex = if hex.len() == 3 {
        hex.chars().flat_map(|c| [c, c]).collect()
    } else {
        hex
    };
    Ok(if hex.len() == 6 {
        format!("#FF{hex}")
    } else {
        format!("#{hex}")
    })
}

pub struct Converter {
    tag: Regex,
    attr: Regex,
}

impl Converter {
    pub fn new() -> Result<Self> {
        Ok(Self {
            tag: Regex::new(r"(?i)<(/)?([a-z]+)([^>]*)>")?,
            attr: Regex::new(r#"(?i)([a-z][A-Za-z0-9_-]*)\s*=\s*"([^"]*)""#)?,
        })
    }

    pub fn shapes(&self, body: &str) -> Result<Vec<Shape>> {
        let mut stack = vec![Attrs::new()];
        let mut shapes = Vec::new();
        for found in self.tag.captures_iter(body) {
            let tag = &found[2];
            if found.get(1).is_some() {
                if tag == "g" {
                    stack.pop();
                }
                continue;
            }
            let rest = &found[3];
            let self_closing = rest.trim_end().ends_with('/');
            let text = match rest.rfind('/') {
                Some(end) if self_closing => &rest[..end],
                _ => rest,
            };
            let attrs = self
                .attr
                .captures_iter(text)
                .map(|c| (c[1].to_owned(), c[2].to_owned()))
                .collect::<Attrs>();
            let merge = |attrs: Attrs| {
                let Some(parent) = stack.last().filter(|p| !p.is_empty()) else {
                    return attrs;
                };
                let mut merged = parent.clone();
                merged.extend(attrs);
                merged
            };
            if tag == "g" {
                if !self_closing {
                    stack.push(merge(attrs));
                }
                continue;
            }
            let Some(d) = path_data(tag, &attrs)?.filter(|d| !d.is_empty()) else {
                continue;
            };
            shapes.push(Shape {
                d,
                attrs: merge(attrs),
            });
        }
        Ok(shapes)
    }

    fn drawable(&self, body: &str, width: f64, height: f64) -> Result<String> {
        let paths = self
            .shapes(body)?
            .iter()
            .map(|s| path(&s.d, &s.attrs))
            .collect::<Result<Vec<_>>>()?;
        Ok(format!(
            r#"<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{ICON_DP}dp"
    android:height="{ICON_DP}dp"
    android:viewportWidth="{}"
    android:viewportHeight="{}">
    <group
        android:translateX="0"
        android:translateY="0">
{}
    </group>
</vector>
"#,
            fmt(width)?,
            fmt(height)?,
            paths.join("\n")
        ))
    }
}

pub fn fill(attrs: &Attrs) -> Result<Option<String>> {
    match attrs.get("fill").map(String::as_str) {
        Some("none") => Ok(None),
        None | Some("") => Ok(Some("#FFFFFFFF".to_owned())),
        Some(v) => color(v).map(Some),
    }
}

pub fn stroke(attrs: &Attrs) -> Result<Option<String>> {
    match attrs.get("stroke").map(String::as_str) {
        None | Some("" | "none") => Ok(None),
        Some(v) => color(v).map(Some),
    }
}

fn path(d: &str, merged: &Attrs) -> Result<String> {
    let value = |key: &str| {
        merged
            .get(key)
            .map(String::as_str)
            .filter(|v| !v.is_empty())
    };
    let mut attrs = vec![format!("android:pathData=\"{d}\"")];
    let fill = fill(merged)?;
    let stroke = stroke(merged)?;
    if let Some(fill) = &fill {
        attrs.push(format!("android:fillColor=\"{fill}\""));
        if value("fill-rule") == Some("evenodd") {
            attrs.push("android:fillType=\"evenOdd\"".to_owned());
        }
        let alpha = merged.get("fill-opacity").or_else(|| merged.get("opacity"));
        if let Some(alpha) = alpha.filter(|a| !a.is_empty()) {
            attrs.push(format!("android:fillAlpha=\"{alpha}\""));
        }
    }
    if let Some(stroke) = stroke {
        let width = merged.get("stroke-width").map_or(1.0, |v| number(v));
        attrs.push(format!("android:strokeColor=\"{stroke}\""));
        let alpha = merged
            .get("stroke-opacity")
            .or_else(|| merged.get("opacity"));
        if let Some(alpha) = alpha.filter(|a| !a.is_empty()) {
            attrs.push(format!("android:strokeAlpha=\"{alpha}\""));
        }
        attrs.push(format!("android:strokeWidth=\"{}\"", fmt(width)?));
        if let Some(cap) = value("stroke-linecap") {
            attrs.push(format!("android:strokeLineCap=\"{cap}\""));
        }
        if let Some(join) = value("stroke-linejoin") {
            attrs.push(format!("android:strokeLineJoin=\"{join}\""));
        }
    }
    Ok(format!(
        "    <path\n        {} />",
        attrs.join("\n        ")
    ))
}

pub fn generate(root: &Path, repo_dir: &Path) -> Result<bool> {
    let folder = "TMessagesProj/src/main/res/drawable";
    let out = repo_dir.join(folder);
    fs::create_dir_all(&out)?;
    let pack: Value = serde_json::from_slice(&crate::native_deps::icon_pack(root)?)?;
    let icons = pack
        .get("icons")
        .and_then(Value::as_object)
        .ok_or("icons.json has no icons")?;
    let converter = Converter::new()?;
    let mut dirty = false;
    for (name, icon) in icons {
        let size = |key: &str| {
            icon.get(key)
                .or_else(|| pack.get(key))
                .and_then(Value::as_f64)
                .unwrap_or(16.0)
        };
        let body = icon
            .get("body")
            .and_then(Value::as_str)
            .ok_or_else(|| format!("Icon not found: entiny:{name}"))?;
        let xml = converter.drawable(body, size("width"), size("height"))?;
        let file = format!("entiny_{}.xml", name.replace('-', "_"));
        let path = out.join(&file);
        let kind = fs::symlink_metadata(&path).ok().map(|m| m.file_type());
        if kind.is_some_and(|k| k.is_symlink()) {
            remove_link(&path)?;
        }
        let current = kind
            .filter(|k| k.is_file())
            .and_then(|_| fs::read(&path).ok());
        if current.as_deref() != Some(xml.as_bytes()) {
            step(&format!("Generating {file}"));
            fs::write(&path, &xml)?;
            dirty = true;
        }
        ensure_exclude(repo_dir, &format!("{folder}/{file}"))?;
    }
    Ok(dirty)
}
