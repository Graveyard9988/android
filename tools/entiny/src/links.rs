use crate::{
    Result, config,
    repo::{self, step},
};
use std::{
    fs,
    path::{Component, Path, PathBuf},
};

pub fn ensure_exclude(repo_dir: &Path, relative: &str) -> Result<()> {
    let info = repo_dir.join(".git/info");
    if !info.is_dir() {
        return Ok(());
    }
    let file = info.join("exclude");
    let entry = relative.replace('\\', "/");
    let current = fs::read(&file)
        .map(|b| String::from_utf8_lossy(&b).into_owned())
        .unwrap_or_default();
    if current.lines().any(|line| line == entry) {
        return Ok(());
    }
    step(&format!("Adding {entry} to .git/info/exclude"));
    let separator = if current.is_empty() || current.ends_with('\n') {
        ""
    } else {
        "\n"
    };
    fs::write(&file, format!("{current}{separator}{entry}\n"))
        .map_err(|e| format!("{}: {e}", file.display()))?;
    Ok(())
}

fn normalize(path: &Path) -> PathBuf {
    let mut out = PathBuf::new();
    for part in path.components() {
        match part {
            Component::CurDir => {}
            Component::ParentDir => {
                out.pop();
            }
            other => out.push(other),
        }
    }
    out
}

fn comparable(path: &Path) -> String {
    let text = normalize(path).to_string_lossy().into_owned();
    if cfg!(windows) {
        text.to_lowercase()
    } else {
        text
    }
}

// entiny: resolved lexically on purpose, canonicalize would follow a chain of links
fn link_target(path: &Path) -> Result<PathBuf> {
    let raw = fs::read_link(path).map_err(|e| format!("{}: {e}", path.display()))?;
    let text = raw.to_string_lossy();
    let plain = text
        .strip_prefix(r"\\?\")
        .or_else(|| text.strip_prefix(r"\??\"))
        .map(PathBuf::from)
        .unwrap_or(raw);
    Ok(normalize(
        &path.parent().unwrap_or(Path::new("")).join(plain),
    ))
}

fn relative_from(base: &Path, target: &Path) -> PathBuf {
    let base = normalize(base);
    let target = normalize(target);
    let a = base.components().collect::<Vec<_>>();
    let b = target.components().collect::<Vec<_>>();
    let shared = a.iter().zip(&b).take_while(|(x, y)| x == y).count();
    let mut out = PathBuf::new();
    for _ in shared..a.len() {
        out.push("..");
    }
    for part in &b[shared..] {
        out.push(part);
    }
    out
}

fn is_link(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.file_type().is_symlink())
}

fn points_at(path: &Path, source: &Path) -> Result<bool> {
    Ok(is_link(path) && comparable(&link_target(path)?) == comparable(source))
}

// entiny: windows removes directory links with remove_dir and file links with remove_file
pub fn remove_link(path: &Path) -> Result<()> {
    fs::remove_file(path)
        .or_else(|_| fs::remove_dir(path))
        .map_err(|e| format!("remove link {}: {e}", path.display()).into())
}

#[cfg(windows)]
pub(crate) fn symlink(target: &Path, link: &Path, directory: bool) -> std::io::Result<()> {
    if directory {
        std::os::windows::fs::symlink_dir(target, link)
    } else {
        std::os::windows::fs::symlink_file(target, link)
    }
}

#[cfg(unix)]
pub(crate) fn symlink(target: &Path, link: &Path, _directory: bool) -> std::io::Result<()> {
    std::os::unix::fs::symlink(target, link)
}

fn ensure_symlink(target: &Path, source: &Path, directory: bool) -> Result<bool> {
    let parent = target.parent().ok_or("link has no parent")?;
    fs::create_dir_all(parent)?;
    if fs::symlink_metadata(target).is_ok() {
        if points_at(target, source)? {
            return Ok(false);
        }
        if !is_link(target) {
            return Err(format!(
                "Expected a free path for the fork link: {}",
                target.display()
            )
            .into());
        }
        remove_link(target)?;
    }
    symlink(&relative_from(parent, source), target, directory)
        .map_err(|e| format!("link {}: {e}", target.display()))?;
    Ok(true)
}

fn link_entry(
    repo_dir: &Path,
    source: &Path,
    relative: &str,
    directory: bool,
    skip: bool,
) -> Result<bool> {
    let target = repo_dir.join(native(relative));
    if skip {
        if !points_at(&target, source)? {
            return Ok(false);
        }
        remove_link(&target)?;
        return Ok(true);
    }
    ensure_exclude(repo_dir, relative)?;
    let created = ensure_symlink(&target, source, directory)?;
    if created {
        step(&format!("Symlinking {}", target.display()));
    }
    Ok(created)
}

fn native(relative: &str) -> PathBuf {
    relative.split('/').collect()
}

fn prune_dead(root: &Path, dir: &Path) -> Result<bool> {
    let Ok(entries) = repo::names(dir) else {
        return Ok(false);
    };
    let mut pruned = false;
    for (name, _) in entries {
        let path = dir.join(name);
        if !is_link(&path) || path.exists() {
            continue;
        }
        if !comparable(&link_target(&path)?).starts_with(&comparable(root)) {
            continue;
        }
        remove_link(&path)?;
        step(&format!("Removing dead link {}", path.display()));
        pruned = true;
    }
    Ok(pruned)
}

fn matches(root: &Path, pattern: &str) -> Result<Vec<PathBuf>> {
    let (folder, name) = pattern.rsplit_once('/').ok_or("pattern has no folder")?;
    let folder = root.join(native(folder));
    let Some((prefix, suffix)) = name.split_once('*') else {
        let path = folder.join(name);
        return Ok(if path.is_file() {
            vec![path]
        } else {
            Vec::new()
        });
    };
    if !folder.is_dir() {
        return Ok(Vec::new());
    }
    Ok(repo::names(&folder)?
        .into_iter()
        .filter(|(file, _)| {
            (!file.starts_with('.') || prefix.starts_with('.'))
                && file.len() >= prefix.len() + suffix.len()
                && file.starts_with(prefix)
                && file.ends_with(suffix)
        })
        .map(|(file, _)| folder.join(file))
        .filter(|path| path.is_file())
        .collect())
}

pub fn link_fork_source(root: &Path, repo_dir: &Path, pluginless: bool) -> Result<bool> {
    let mut dirty = false;
    let old = repo_dir.join(native("TMessagesProj/src/main/kotlin/desu/inugram"));
    if points_at(&old, &root.join("src/fork"))? {
        remove_link(&old)?;
        dirty = true;
    }
    for entry in config::fork_links() {
        let skip = pluginless && entry.plugins_only;
        if entry.directory {
            let source = root.join(native(&entry.source));
            dirty |= link_entry(repo_dir, &source, &entry.target, true, skip)?;
            continue;
        }
        dirty |= prune_dead(root, &repo_dir.join(native(&entry.target)))?;
        for source in matches(root, &entry.source)? {
            let name = source
                .file_name()
                .ok_or("source has no file name")?
                .to_string_lossy()
                .into_owned();
            let relative = format!("{}/{name}", entry.target);
            dirty |= link_entry(repo_dir, &source, &relative, false, skip)?;
        }
    }
    Ok(dirty)
}
