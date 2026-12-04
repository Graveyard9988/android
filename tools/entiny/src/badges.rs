use crate::{
    Result,
    native_deps::download,
    repo::{native, step, success},
};
use serde_json::{Value, json};
use std::{
    fs,
    path::Path,
    time::{SystemTime, UNIX_EPOCH},
};

const ENDPOINT: &str = "https://entaytion.is-a.dev/api/entinygram/badges";
const TARGET: &str = "src/res/raw/inu_badges_bundled.json";

// entiny: javascript writes a whole float without the fraction
fn whole_numbers(value: &mut Value) {
    match value {
        Value::Number(number) if number.is_f64() => {
            let float = number.as_f64().unwrap_or(0.0);
            if float.fract() == 0.0 && float.abs() < 9_007_199_254_740_992.0 {
                *value = json!(float as i64);
            }
        }
        Value::Array(items) => items.iter_mut().for_each(whole_numbers),
        Value::Object(map) => map.values_mut().for_each(whole_numbers),
        _ => {}
    }
}

// entiny: refreshes the badge fallback BadgeRegistry.kt parses before its first fetch and offline
pub fn sync(root: &Path) -> Result<bool> {
    step(&format!("Fetching {ENDPOINT}"));
    // entiny: the CDN serves the manifest for up to an hour, the query keeps a stale copy out
    let stamp = SystemTime::now().duration_since(UNIX_EPOCH)?.as_millis();
    let body = download(&format!("{ENDPOINT}?t={stamp}"))?;
    let mut manifest: Value = serde_json::from_slice(&body)?;
    let count = |key: &str| manifest.get(key).and_then(Value::as_array).map(Vec::len);
    let (Some(badges), Some(holders)) = (count("badges"), count("holders")) else {
        return Err(
            "Response is missing badges[]/holders[] - refusing to overwrite the bundled fallback"
                .into(),
        );
    };
    whole_numbers(&mut manifest);
    fs::write(
        native(root, TARGET),
        format!("{}\n", serde_json::to_string_pretty(&manifest)?),
    )?;
    success(&format!(
        "Wrote {badges} badges / {holders} holders to {TARGET}"
    ));
    Ok(true)
}
