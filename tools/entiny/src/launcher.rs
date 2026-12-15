use crate::{
    Result,
    icons::{Converter, Shape, fill, fmt, number, stroke},
    repo::{native, read, step, success},
};
use regex::Regex;
use std::{f64::consts::SQRT_2, fs, path::Path};

const ADAPTIVE: f64 = 108.0;
const FOREGROUND_SAFE: f64 = 46.0;
const BG_COLOR: &str = "#FFF20C3C";
const OLD_BG_BOTTOM: &str = "#FFA00320";
const BADGE_COLOR: &str = "#FFFFFFFF";
// entiny: beta glyph from Material Design Icons (Apache-2.0), viewBox 0 0 24 24
const BETA_PATH: &str = "M9.23 17.59v5.53H6.88V6.72c0-1.45.43-2.59 1.28-3.44C9 2.43 10.17 2 11.61 2c1.39 0 2.46.34 3.26 1c.79.68 1.18 1.62 1.18 2.81c0 .82-.26 1.59-.78 2.3s-1.19 1.2-2.02 1.47v.04c1.25.2 2.22.65 2.88 1.38c.66.71.99 1.62.99 2.74c0 1.32-.46 2.4-1.37 3.23c-.92.83-2.12 1.24-3.62 1.24c-1.06 0-2.03-.21-2.9-.62m1.49-6.84V8.83c.87-.11 1.58-.43 2.15-.97c.56-.55.84-1.16.84-1.86c0-1.38-.71-2.08-2.11-2.08c-.76 0-1.35.24-1.76.73s-.61 1.17-.61 2.06v8.79c.91.53 1.8.79 2.66.79c.84 0 1.5-.22 1.97-.65c.47-.44.7-1.06.7-1.85c0-1.79-1.28-2.79-3.84-3.04";
const GLYPH_VIEWBOX: f64 = 24.0;
// entiny: the beta ink box leans bottom right in its viewBox, so the badge centers on the box
const BETA_BOX: (f64, f64, f64, f64) = (6.88, 2.0, 10.24, 21.12);
const BADGE_SIZE: f64 = 26.0;
const BADGE_RADIUS: f64 = 12.0;
const BADGE_PADDING: f64 = 5.0;
const BADGE_OUTLINE: f64 = 4.0;

const DRAWABLE: &str = "src/res/launcher/generated/drawable";
const MIPMAP: &str = "src/res/launcher/generated/mipmap";
const DEBUG_MIPMAP: &str = "src/res/launcher/generated/mipmap-debug";

struct Art {
    shapes: Vec<Shape>,
    width: f64,
    height: f64,
}

fn load(root: &Path, converter: &Converter, view_box: &Regex, name: &str) -> Result<Art> {
    let path = format!("src/res/launcher/{name}.svg");
    let svg = read(&native(root, &path))?;
    let view = view_box
        .captures(&svg)
        .ok_or_else(|| format!("{path} missing viewBox starting at 0 0"))?;
    Ok(Art {
        shapes: converter.shapes(&svg)?,
        width: number(&view[1]),
        height: number(&view[2]),
    })
}

fn path_xml(shape: &Shape, monochrome: bool) -> Result<Option<String>> {
    let fill = fill(&shape.attrs)?;
    let stroke = stroke(&shape.attrs)?;
    if fill.is_none() && stroke.is_none() {
        return Ok(None);
    }
    let paint = |color: &str| {
        if monochrome {
            "#FFFFFFFF".to_owned()
        } else {
            color.to_owned()
        }
    };
    let mut attrs = vec![format!("android:pathData=\"{}\"", shape.d)];
    if let Some(fill) = fill {
        attrs.push(format!("android:fillColor=\"{}\"", paint(&fill)));
    }
    if let Some(stroke) = stroke {
        attrs.push(format!("android:strokeColor=\"{}\"", paint(&stroke)));
        let width = shape.attrs.get("stroke-width").map_or(1.0, |v| number(v));
        attrs.push(format!("android:strokeWidth=\"{}\"", fmt(width)?));
        for (key, name) in [
            ("stroke-linecap", "strokeLineCap"),
            ("stroke-linejoin", "strokeLineJoin"),
        ] {
            if let Some(value) = shape.attrs.get(key).filter(|v| !v.is_empty()) {
                attrs.push(format!("android:{name}=\"{value}\""));
            }
        }
    }
    Ok(Some(format!(
        "        <path\n            {} />",
        attrs.join("\n            ")
    )))
}

fn debug_badge() -> Result<String> {
    // entiny: the outer corner sits on the circular launcher mask
    let far = ADAPTIVE / 2.0 + (ADAPTIVE / 2.0) / SQRT_2;
    let near = far - BADGE_SIZE;
    let r = BADGE_RADIUS;
    let badge = format!(
        "M{},{} H{} V{} H{} V{} A{},{} 0 0 1 {},{} Z",
        fmt(near + r)?,
        fmt(near)?,
        fmt(far)?,
        fmt(far)?,
        fmt(near)?,
        fmt(near + r)?,
        fmt(r)?,
        fmt(r)?,
        fmt(near + r)?,
        fmt(near)?
    );
    let scale = (BADGE_SIZE - 2.0 * BADGE_PADDING) / GLYPH_VIEWBOX;
    let center = (near + far) / 2.0;
    let x = center - (BETA_BOX.0 + BETA_BOX.2 / 2.0) * scale;
    let y = center - (BETA_BOX.1 + BETA_BOX.3 / 2.0) * scale;
    Ok(format!(
        r#"
    <path
        android:pathData="{badge}"
        android:fillColor="{BADGE_COLOR}"
        android:strokeColor="{BG_COLOR}"
        android:strokeWidth="{}" />
    <group
        android:translateX="{}"
        android:translateY="{}"
        android:scaleX="{}"
        android:scaleY="{}">
        <path
            android:pathData="{BETA_PATH}"
            android:fillColor="{BG_COLOR}" />
    </group>"#,
        fmt(BADGE_OUTLINE)?,
        fmt(x)?,
        fmt(y)?,
        fmt(scale)?,
        fmt(scale)?
    ))
}

fn scaled(
    art: &Art,
    monochrome: bool,
    size: f64,
    viewport: f64,
    safe: f64,
    overlay: &str,
) -> Result<String> {
    let inset = (viewport - safe) / 2.0;
    let scale = safe / art.width.max(art.height);
    let x = inset + (safe - art.width * scale) / 2.0;
    let y = inset + (safe - art.height * scale) / 2.0;
    let mut paths = Vec::new();
    for shape in &art.shapes {
        paths.extend(path_xml(shape, monochrome)?);
    }
    Ok(format!(
        r#"<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{size}dp"
    android:height="{size}dp"
    android:viewportWidth="{viewport}"
    android:viewportHeight="{viewport}">
    <group
        android:translateX="{}"
        android:translateY="{}"
        android:scaleX="{}"
        android:scaleY="{}">
{}
    </group>{overlay}
</vector>
"#,
        fmt(x)?,
        fmt(y)?,
        fmt(scale)?,
        fmt(scale)?,
        paths.join("\n")
    ))
}

fn adaptive(foreground: &str, background: &str, monochrome: &str) -> String {
    format!(
        r#"<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/{background}" />
    <foreground android:drawable="@drawable/{foreground}" />
    <monochrome android:drawable="@drawable/{monochrome}" />
</adaptive-icon>
"#
    )
}

fn background() -> String {
    format!(
        r#"<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{ADAPTIVE}dp"
    android:height="{ADAPTIVE}dp"
    android:viewportWidth="{ADAPTIVE}"
    android:viewportHeight="{ADAPTIVE}">
    <path
        android:pathData="M0,0h{ADAPTIVE}v{ADAPTIVE}h-{ADAPTIVE}z"
        android:fillColor="{BG_COLOR}" />
</vector>
"#
    )
}

fn old_background() -> String {
    format!(
        r#"<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient
        android:angle="270"
        android:startColor="{BG_COLOR}"
        android:endColor="{OLD_BG_BOTTOM}" />
</shape>
"#
    )
}

pub fn generate(root: &Path) -> Result<bool> {
    let converter = Converter::new()?;
    let view_box = Regex::new(r#"viewBox\s*=\s*"\s*0\s+0\s+([0-9.]+)\s+([0-9.]+)\s*""#)?;
    let art = |name: &str| load(root, &converter, &view_box, name);
    let (fg, mono) = (art("icon")?, art("icon-mono")?);
    let (old_fg, old_mono) = (art("icon-old")?, art("icon-old-mono")?);

    let foreground = |art: &Art, monochrome: bool, overlay: &str| {
        scaled(
            art,
            monochrome,
            ADAPTIVE,
            ADAPTIVE,
            FOREGROUND_SAFE,
            overlay,
        )
    };
    // entiny: settings icons are 24dp in a 72 viewport and notification icons fill 24, like stock
    let settings = scaled(&mono, true, 24.0, 72.0, 80.0, "")?;
    let notification = |art: &Art| scaled(art, true, 24.0, 24.0, 24.0, "");
    let badge = debug_badge()?;
    let regular = foreground(&fg, false, "")?;
    let release = adaptive(
        "icon_foreground_inu",
        "icon_background_inu",
        "icon_plane_inu",
    );
    let debug = adaptive(
        "icon_foreground_inu_debug",
        "icon_background_inu",
        "icon_plane_inu",
    );
    let old = adaptive(
        "icon_foreground_old_inu",
        "icon_background_old_inu",
        "icon_plane_old_inu",
    );
    let old_debug = adaptive(
        "icon_foreground_old_inu_debug",
        "icon_background_old_inu",
        "icon_plane_old_inu",
    );

    let targets = [
        (DRAWABLE, "icon_background_inu", &background()),
        (DRAWABLE, "icon_plane_inu", &foreground(&mono, true, "")?),
        (DRAWABLE, "icon_foreground_inu", &regular),
        (DRAWABLE, "icon_foreground_inu_round", &regular),
        (
            DRAWABLE,
            "icon_foreground_inu_debug",
            &foreground(&fg, false, &badge)?,
        ),
        (DRAWABLE, "icon_settings_inu", &settings),
        (DRAWABLE, "icon_notification_inu", &notification(&mono)?),
        (DRAWABLE, "icon_background_old_inu", &old_background()),
        (
            DRAWABLE,
            "icon_foreground_old_inu",
            &foreground(&old_fg, false, "")?,
        ),
        (
            DRAWABLE,
            "icon_foreground_old_inu_debug",
            &foreground(&old_fg, false, &badge)?,
        ),
        (
            DRAWABLE,
            "icon_plane_old_inu",
            &foreground(&old_mono, true, "")?,
        ),
        (
            DRAWABLE,
            "icon_notification_old_inu",
            &notification(&old_mono)?,
        ),
        (MIPMAP, "ic_launcher", &release),
        (MIPMAP, "ic_launcher_round", &release),
        (MIPMAP, "ic_launcher_old", &old),
        (DEBUG_MIPMAP, "ic_launcher", &debug),
        (DEBUG_MIPMAP, "ic_launcher_round", &debug),
        (DEBUG_MIPMAP, "ic_launcher_old", &old_debug),
    ];

    let mut dirty = false;
    for (folder, name, content) in targets {
        let relative = format!("{folder}/{name}.xml");
        let file = native(root, &relative);
        fs::create_dir_all(native(root, folder))?;
        if fs::read(&file).is_ok_and(|current| current == content.as_bytes()) {
            continue;
        }
        step(&format!("Generating {relative}"));
        fs::write(&file, content)?;
        dirty = true;
    }
    success(if dirty {
        "Launcher icons generated"
    } else {
        "Launcher icons already up to date"
    });
    Ok(true)
}
