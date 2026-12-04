use crate::{
    Result,
    repo::{native, paint_err, step, success, warn},
};
use std::{
    fs,
    path::{Path, PathBuf},
    process::{Command, Output},
    thread::sleep,
    time::{Duration, SystemTime},
};

const APP: &str = "ua.entaytion.entinygram";
const OVERRIDE_DIR: &str = "theme-override";
const RELOAD: &str = "desu.inugram.RELOAD_THEME";
const THEMES: &[(&str, &str)] = &[
    ("light", "monet_light.attheme"),
    ("dark", "monet_dark.attheme"),
    ("amoled", "monet_amoled.attheme"),
];

struct Device {
    serial: Vec<String>,
    remote: String,
    assets: PathBuf,
}

impl Device {
    fn run(&self, args: &[&str]) -> Result<Output> {
        Ok(Command::new("adb")
            .args(&self.serial)
            .args(args)
            .output()
            .map_err(|e| format!("run adb: {e}"))?)
    }

    fn adb(&self, args: &[&str]) -> Result<()> {
        let output = self.run(args)?;
        if output.status.success() {
            return Ok(());
        }
        Err(format!(
            "adb {} failed ({}): {}",
            args.join(" "),
            output.status,
            String::from_utf8_lossy(&output.stderr).trim()
        )
        .into())
    }

    fn broadcast(&self) -> Result<()> {
        let pid = self.run(&["shell", "pidof", APP])?;
        if !pid.status.success() || String::from_utf8_lossy(&pid.stdout).trim().is_empty() {
            warn(&format!(
                "{APP} is not running — override applies on next launch"
            ));
            return Ok(());
        }
        self.adb(&["shell", "am", "broadcast", "-a", RELOAD, "-p", APP])?;
        success("theme reloaded");
        Ok(())
    }

    fn push(&self, targets: &[&str]) -> Result<()> {
        self.adb(&["shell", "mkdir", "-p", &self.remote])?;
        for asset in targets {
            let local = self.assets.join(asset).to_string_lossy().into_owned();
            self.adb(&["push", &local, &format!("{}/{asset}", self.remote)])?;
        }
        step(&format!("pushed {}", targets.join(", ")));
        self.broadcast()
    }
}

fn modified(path: &Path) -> Option<SystemTime> {
    fs::metadata(path).and_then(|m| m.modified()).ok()
}

// entiny: editors write in several steps, a push waits until the files stay quiet for one interval
fn watch(device: &Device, targets: &[&str]) -> Result<bool> {
    step(&format!("watching {} (ctrl-c to stop)", targets.join(", ")));
    let stamps = || {
        targets
            .iter()
            .map(|asset| modified(&device.assets.join(asset)))
            .collect::<Vec<_>>()
    };
    let mut seen = stamps();
    let mut dirty = vec![false; targets.len()];
    loop {
        sleep(Duration::from_millis(150));
        let now = stamps();
        if now != seen {
            for (at, flag) in dirty.iter_mut().enumerate() {
                *flag |= now[at] != seen[at];
            }
            seen = now;
            continue;
        }
        let changed = targets
            .iter()
            .zip(&dirty)
            .filter(|(_, flag)| **flag)
            .map(|(asset, _)| *asset)
            .collect::<Vec<_>>();
        if changed.is_empty() {
            continue;
        }
        dirty.fill(false);
        if let Err(error) = device.push(&changed) {
            eprintln!("{}", paint_err("31", &error.to_string()));
        }
    }
}

pub fn push(root: &Path, args: &[String]) -> Result<bool> {
    let flag = |names: &[&str]| args.iter().any(|a| names.contains(&a.as_str()));
    let serial = args.iter().position(|a| a == "-s");
    let value = serial.and_then(|at| args.get(at + 1));
    let selected = args
        .iter()
        .enumerate()
        .filter(|(at, arg)| !arg.starts_with('-') && serial.is_none_or(|s| *at != s + 1))
        .map(|(_, arg)| arg.as_str())
        .collect::<Vec<_>>();
    let find = |name: &str| THEMES.iter().find(|t| t.0 == name).map(|t| t.1);
    let unknown = selected
        .iter()
        .copied()
        .filter(|name| find(name).is_none())
        .collect::<Vec<_>>();
    if !unknown.is_empty() {
        let known = THEMES.iter().map(|t| t.0).collect::<Vec<_>>();
        return Err(format!(
            "Unknown theme(s): {} (expected {})",
            unknown.join(", "),
            known.join("/")
        )
        .into());
    }
    let targets = if selected.is_empty() {
        THEMES.iter().map(|t| t.1).collect::<Vec<_>>()
    } else {
        selected.iter().filter_map(|name| find(name)).collect()
    };
    let device = Device {
        serial: value.map_or_else(Vec::new, |v| vec!["-s".to_owned(), v.clone()]),
        remote: format!("/sdcard/Android/data/{APP}/files/{OVERRIDE_DIR}"),
        assets: native(root, "src/res/assets"),
    };
    if flag(&["--clear"]) {
        device.adb(&["shell", "rm", "-rf", &device.remote])?;
        step("removed override, back to bundled assets");
        device.broadcast()?;
        return Ok(true);
    }
    for asset in &targets {
        let path = device.assets.join(asset);
        if modified(&path).is_none() {
            return Err(format!("missing theme: {}", path.display()).into());
        }
    }
    device.push(&targets)?;
    if flag(&["--watch", "-w"]) {
        return watch(&device, &targets);
    }
    Ok(true)
}
