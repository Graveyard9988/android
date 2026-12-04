use crate::{
    Result,
    repo::{names, native, step, success},
};
use filetime::{FileTime, set_file_times};
use std::{fs, path::Path, process::Command};

// entiny: zip stores local mtimes, they and the timezone are pinned to keep archives reproducible
const EPOCH: i64 = 1_577_836_800;

pub fn generate(root: &Path) -> Result<bool> {
    let source = native(root, "src/res/icon-packs");
    let out = native(root, "src/res/assets/icon_packs");
    fs::create_dir_all(&out)?;
    for (name, _) in names(&source)? {
        let dir = source.join(&name);
        let mut files = names(&dir)?.into_iter().map(|e| e.0).collect::<Vec<_>>();
        files.sort();
        let epoch = FileTime::from_unix_time(EPOCH, 0);
        for file in &files {
            set_file_times(dir.join(file), epoch, epoch)?;
        }
        let archive = out.join(format!("{name}.icons"));
        match fs::remove_file(&archive) {
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => return Err(error.into()),
            _ => {}
        }
        step(&format!("Packing {name} ({} files)", files.len()));
        let status = Command::new("zip")
            .current_dir(&dir)
            .env("TZ", "UTC")
            .args(["-X", "-q", "-9"])
            .arg(&archive)
            .args(&files)
            .status()
            .map_err(|e| format!("run zip: {e}"))?;
        if !status.success() {
            return Err(format!("zip failed for {name} ({status})").into());
        }
    }
    success(&format!("Icon packs written to {}", out.display()));
    Ok(true)
}
