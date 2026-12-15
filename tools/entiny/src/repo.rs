use crate::Result;
use std::{
    fs,
    io::IsTerminal,
    path::{Path, PathBuf},
};

pub fn root() -> Result<PathBuf> {
    let start = std::env::current_dir()?;
    start
        .ancestors()
        .find(|dir| dir.join("patches.toml").is_file())
        .map(Path::to_path_buf)
        .ok_or_else(|| "run inside the repository: patches.toml not found".into())
}

pub fn hex(bytes: &[u8]) -> String {
    use std::fmt::Write;
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        write!(out, "{byte:02x}").unwrap();
    }
    out
}

pub fn read(path: &Path) -> Result<String> {
    let bytes = fs::read(path).map_err(|e| format!("{}: {e}", path.display()))?;
    Ok(match String::from_utf8(bytes) {
        Ok(text) => text,
        Err(error) => String::from_utf8_lossy(error.as_bytes()).into_owned(),
    })
}

pub fn names(dir: &Path) -> Result<Vec<(String, fs::FileType)>> {
    let mut out = Vec::new();
    for entry in fs::read_dir(dir).map_err(|e| format!("{}: {e}", dir.display()))? {
        let entry = entry?;
        out.push((
            entry.file_name().to_string_lossy().into_owned(),
            entry.file_type()?,
        ));
    }
    // entiny: like node, windows keeps the ntfs order (it decides .git/info/exclude) and unix sorts bytes
    if cfg!(unix) {
        out.sort_by(|a, b| a.0.cmp(&b.0));
    }
    Ok(out)
}

// entiny: links and junctions are listed but never followed, the worktree links back into src
pub fn walk(dir: &Path, extensions: &[&str], out: &mut Vec<PathBuf>) -> Result<()> {
    for (name, kind) in names(dir)? {
        let path = dir.join(&name);
        if kind.is_dir() {
            walk(&path, extensions, out)?;
        } else if extensions.iter().any(|ext| name.ends_with(ext)) {
            out.push(path);
        }
    }
    Ok(())
}

// entiny: printed paths use the platform separator, like node's path.join
pub fn native(base: &Path, path: &str) -> PathBuf {
    let mut out = base.to_path_buf();
    out.extend(path.split('/'));
    out
}

pub fn relative(base: &Path, path: &Path) -> String {
    path.strip_prefix(base)
        .unwrap_or(path)
        .to_string_lossy()
        .replace('\\', "/")
}

fn tagged(tag: &str, color: &str, message: &str) {
    println!("{} {message}", paint(color, tag));
}

pub fn paint(color: &str, text: &str) -> String {
    colored(std::io::stdout().is_terminal(), color, text)
}

pub fn paint_err(color: &str, text: &str) -> String {
    colored(std::io::stderr().is_terminal(), color, text)
}

fn colored(terminal: bool, color: &str, text: &str) -> String {
    if terminal {
        format!("\x1b[{color}m{text}\x1b[39m")
    } else {
        text.to_owned()
    }
}

pub fn step(message: &str) {
    tagged("==>", "34", message);
}

pub fn pinned_upstream(root: &Path) -> Result<String> {
    let table = read(&root.join("patches.toml"))?.parse::<toml::Table>()?;
    let value = table
        .get("upstream")
        .and_then(toml::Value::as_str)
        .unwrap_or_default()
        .to_owned();
    if !(7..=40).contains(&value.len()) || !value.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err("Set upstream in patches.toml to a real commit hash first".into());
    }
    Ok(value)
}

pub fn success(message: &str) {
    tagged("ok", "32", message);
}

pub fn warn(message: &str) {
    tagged("warn", "33", message);
}
