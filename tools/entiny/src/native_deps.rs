use crate::{
    Result, config,
    patch_stack::{command, run},
    repo::{native, read, step},
};
use regex::Regex;
use sha2::{Digest, Sha256};
use std::{fs, path::Path};

fn patch_path(root: &Path, name: &str) -> String {
    root.join("patches-native")
        .join(format!("{name}.patch"))
        .to_string_lossy()
        .into_owned()
}

pub fn sync_submodules(
    root: &Path,
    repo_dir: &Path,
    excluded: &[&str],
    shallow: bool,
) -> Result<bool> {
    if !repo_dir.join(".gitmodules").exists() {
        return Ok(false);
    }
    let listing = command(
        repo_dir,
        "git",
        &["config", "-f", ".gitmodules", "--get-regexp", "path"],
    )?;
    let paths = listing
        .lines()
        .filter_map(|line| line.split(' ').nth(1))
        .filter(|path| !path.is_empty() && !excluded.contains(path))
        .collect::<Vec<_>>();
    if paths.is_empty() {
        return Ok(false);
    }
    let mut status = vec!["submodule", "status", "--"];
    status.extend(&paths);
    let status = command(repo_dir, "git", &status)?;
    // entiny: status prefixes are ' ' in sync, '-' uninitialized, '+' sha mismatch, 'U' conflicted
    let stale = status
        .lines()
        .filter(|line| !line.is_empty() && !line.starts_with(' '))
        .collect::<Vec<_>>();
    if stale.is_empty() {
        return Ok(false);
    }
    // entiny: a patched working tree blocks checking out the new pin, the patches are reapplied later
    let changed = stale
        .iter()
        .filter_map(|line| line[1..].split_whitespace().nth(1))
        .collect::<Vec<_>>();
    for (submodule, name) in config::SUBMODULE_PATCHES.iter().rev() {
        if !changed.contains(submodule) {
            continue;
        }
        let dir = repo_dir.join(submodule);
        let patch = patch_path(root, name);
        if command(&dir, "git", &["apply", "--reverse", "--check", &patch]).is_ok() {
            command(&dir, "git", &["apply", "--reverse", &patch])?;
        }
    }
    step(&format!(
        "Syncing {} submodule(s), this will take a while",
        stale.len()
    ));
    let skips = config::SKIPPED_SUBMODULES
        .iter()
        .map(|name| format!("submodule.{name}.update=none"))
        .collect::<Vec<_>>();
    let mut update = vec!["-c", "core.longpaths=true"];
    for skip in &skips {
        update.extend(["-c", skip]);
    }
    update.extend(["submodule", "update", "--init", "--recursive"]);
    if shallow {
        update.extend(["--depth", "1"]);
    } else {
        update.push("--filter=blob:none");
    }
    update.push("--");
    update.extend(&paths);
    command(repo_dir, "git", &update)?;
    Ok(true)
}

#[derive(PartialEq)]
enum PatchState {
    Applied,
    Pristine,
    Modified,
}

pub struct TempDir(pub std::path::PathBuf);

impl TempDir {
    pub fn new(prefix: &str) -> Result<Self> {
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos();
        let path = std::env::temp_dir().join(format!("{prefix}{}-{stamp}", std::process::id()));
        fs::create_dir(&path)?;
        Ok(Self(path))
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

// entiny: one submodule's patches can overlap, a single one may neither apply nor reverse alone
fn patch_state(dir: &Path, patches: &[String]) -> Result<PatchState> {
    let header = Regex::new(r"(?mR)^diff --git a/(\S+) b/(\S+)$")?;
    let mut paths: Vec<String> = Vec::new();
    for patch in patches {
        let text = read(Path::new(patch))?;
        for found in header.captures_iter(&text) {
            for path in [&found[1], &found[2]] {
                if !paths.iter().any(|p| p == path) {
                    paths.push(path.to_owned());
                }
            }
        }
    }
    let temp = TempDir::new("inu-index-")?;
    let tree = |index: &str, steps: &[Vec<&str>]| -> Result<String> {
        let index = temp.0.join(index);
        let env = [("GIT_INDEX_FILE", index.as_os_str())];
        run(dir, "git", &["read-tree", "HEAD"], &env, None)?;
        for args in steps {
            run(dir, "git", args, &env, None)?;
        }
        Ok(run(dir, "git", &["write-tree"], &env, None)?
            .trim()
            .to_owned())
    };
    let applies = patches
        .iter()
        .map(|p| vec!["apply", "--cached", p.as_str()])
        .collect::<Vec<_>>();
    let expected = tree("expected", &applies)?;
    let mut update = vec!["update-index", "--add", "--remove", "--"];
    update.extend(paths.iter().map(String::as_str));
    let actual = tree("actual", &[update])?;
    if actual == expected {
        return Ok(PatchState::Applied);
    }
    let head = command(dir, "git", &["rev-parse", "HEAD^{tree}"])?;
    Ok(if actual == head.trim() {
        PatchState::Pristine
    } else {
        PatchState::Modified
    })
}

pub fn apply_submodule_patches(root: &Path, repo_dir: &Path, excluded: &[&str]) -> Result<bool> {
    let mut applied = false;
    for group in config::SUBMODULE_PATCHES.chunk_by(|a, b| a.0 == b.0) {
        let submodule = group[0].0;
        let dir = repo_dir.join(submodule);
        if excluded.contains(&submodule) || !dir.exists() {
            continue;
        }
        let patches = group
            .iter()
            .map(|(_, name)| patch_path(root, name))
            .collect::<Vec<_>>();
        match patch_state(&dir, &patches)? {
            PatchState::Applied => continue,
            PatchState::Modified => {
                return Err(format!(
                    "{submodule} has changes to patched files that match neither its pin nor its patches"
                )
                .into());
            }
            PatchState::Pristine => {}
        }
        step(&format!("Patching {submodule}"));
        for patch in &patches {
            command(&dir, "git", &["apply", patch])?;
        }
        applied = true;
    }
    Ok(applied)
}

pub fn download(url: &str) -> Result<Vec<u8>> {
    let output = std::process::Command::new("curl")
        .args(["--fail", "--silent", "--show-error", "--location", url])
        .output()
        .map_err(|e| format!("run curl: {e}"))?;
    if !output.status.success() {
        return Err(format!(
            "Failed to download {url}: {}",
            String::from_utf8_lossy(&output.stderr).trim()
        )
        .into());
    }
    Ok(output.stdout)
}

pub fn icon_pack(root: &Path) -> Result<Vec<u8>> {
    let cache = native(root, config::ICON_PACK_CACHE);
    let valid = |bytes: &[u8]| {
        let digest = Sha256::digest(bytes);
        let hex = digest
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>();
        hex == config::ICON_PACK_SHA256
    };
    if let Ok(bytes) = fs::read(&cache)
        && valid(&bytes)
    {
        return Ok(bytes);
    }
    step("Downloading the entiny icon pack");
    let bytes = download(config::ICON_PACK_URL)?;
    if !valid(&bytes) {
        return Err("entiny icon pack checksum mismatch".into());
    }
    if let Some(parent) = cache.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(&cache, &bytes)?;
    Ok(bytes)
}

pub fn prepare_vendored_crates(root: &Path) -> Result<bool> {
    let vendor = root.join("src/native/vendor");
    let mut prepared = false;
    for item in config::VENDORED_CRATES {
        let dir = vendor.join(format!("{}-{}", item.name, item.version));
        let stamp_file = dir.join(".inu-stamp");
        let patch = root.join(item.patch);
        let mut hash = Sha256::new();
        hash.update(item.sha256);
        hash.update(fs::read(&patch)?);
        let stamp = hash
            .finalize()
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>();
        if fs::read_to_string(&stamp_file).is_ok_and(|s| s == stamp) {
            continue;
        }
        step(&format!("Vendoring {} {}", item.name, item.version));
        let archive = download(&format!(
            "https://static.crates.io/crates/{0}/{0}-{1}.crate",
            item.name, item.version
        ))?;
        let actual = crate::patch_stack::sha256(&archive);
        if actual != item.sha256 {
            return Err(format!(
                "{} {}: sha256 {actual}, expected {}",
                item.name, item.version, item.sha256
            )
            .into());
        }
        if dir.exists() {
            fs::remove_dir_all(&dir)?;
        }
        fs::create_dir_all(&vendor)?;
        run(&vendor, "tar", &["-xzf", "-"], &[], Some(&archive))?;
        command(
            &dir,
            "patch",
            &["-s", "-p1", "-i", &patch.to_string_lossy()],
        )?;
        fs::write(&stamp_file, stamp)?;
        prepared = true;
    }
    Ok(prepared)
}

pub fn ensure_adguard_filter(root: &Path) -> Result<()> {
    let target = root.join("src/res/assets/adguard_url_tracking.txt");
    if target.exists() {
        return Ok(());
    }
    step(&format!(
        "Downloading AdGuard URL Tracking filter -> {}",
        target.display()
    ));
    let bytes = download("https://filters.adtidy.org/android/filters/17.txt")?;
    let text = String::from_utf8_lossy(&bytes);
    fs::create_dir_all(root.join("src/res/assets"))?;
    fs::write(&target, text.strip_prefix('\u{feff}').unwrap_or(&text))?;
    Ok(())
}
