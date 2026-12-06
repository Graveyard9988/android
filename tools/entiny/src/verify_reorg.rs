use crate::{
    Result,
    config::Profile,
    native_deps::TempDir,
    patch_stack::{self as stack, Manifest, Metadata, git, run as execute},
    repo::{self, success},
};
use std::{collections::BTreeMap, fs, path::Path};

struct Snapshot {
    dir: std::path::PathBuf,
    base: String,
    patches: Manifest,
}

impl Snapshot {
    fn read(root: &Path, scratch: &Path, tree: &str, name: &str) -> Result<Self> {
        let archive = scratch.join(format!("{name}.zip"));
        let output = format!("--output={}", archive.display());
        git(
            root,
            &[
                "archive",
                "--format=zip",
                &output,
                tree,
                "patches",
                "patches.toml",
                "FEATURES.md",
                "upstream-commit",
            ],
        )?;
        let dir = scratch.join(name);
        zip::ZipArchive::new(fs::File::open(archive)?)?.extract(&dir)?;
        let base = repo::pinned_upstream(&dir)?;
        let patches = stack::read_manifest(&dir)?;
        Ok(Self { dir, base, patches })
    }

    fn replay(&self, repo: &Path, index: &Path, profile: Profile) -> Result<String> {
        let env = [("GIT_INDEX_FILE", index.as_os_str())];
        execute(repo, "git", &["read-tree", &self.base], &env, None)?;
        for path in self.patches.keys().filter(|path| profile.includes(path)) {
            stack::apply_patch(&self.dir, repo, path, Some(index), profile)
                .map_err(|error| format!("{} replay at {path}: {error}", profile.name()))?;
        }
        Ok(execute(repo, "git", &["write-tree"], &env, None)?
            .trim()
            .into())
    }

    fn inventory(&self) -> Result<BTreeMap<&str, &Metadata>> {
        let mut by_name = BTreeMap::new();
        for (path, metadata) in &self.patches {
            let name = path.split_once('/').expect("validated patch path").1;
            if by_name.insert(name, metadata).is_some() {
                return Err(format!("Ambiguous patch name: {name}").into());
            }
        }
        Ok(by_name)
    }

    fn ids(&self) -> Result<BTreeMap<String, String>> {
        let mut ids = BTreeMap::new();
        let row = regex::Regex::new(r"(?m)^\|\s*([EI][0-9]+)\s*\|\s*([^|]+?)\s*\|")?;
        for entry in row.captures_iter(&repo::read(&self.dir.join("FEATURES.md"))?) {
            let id = entry[1].to_owned();
            if ids.insert(id.clone(), entry[2].to_owned()).is_some() {
                return Err(format!("Duplicate patch ID: {id}").into());
            }
        }
        if ids.is_empty() {
            return Err("No patch IDs in FEATURES.md".into());
        }
        Ok(ids)
    }
}

pub fn run(root: &Path, args: &[String]) -> Result<bool> {
    let mut refs = Vec::new();
    let mut stock = root.join(Profile::Plugins.checkout());
    for arg in args {
        if let Some(path) = arg.strip_prefix("--stack=").filter(|s| !s.is_empty()) {
            stock = root.join(path);
        } else if !arg.starts_with('-') {
            refs.push(arg.as_str());
        } else {
            return Err(format!("Unknown verify-reorg argument: {arg}").into());
        }
    }
    let (before, after) = match refs.as_slice() {
        [before] => (*before, "HEAD"),
        [before, after] => (*before, *after),
        _ => {
            return Err(
                "Usage: cargo entiny verify-reorg <before> [after] [--stack=<repository>]".into(),
            );
        }
    };
    for var in [
        "GIT_DIR",
        "GIT_COMMON_DIR",
        "GIT_WORK_TREE",
        "GIT_INDEX_FILE",
        "GIT_OBJECT_DIRECTORY",
        "GIT_QUARANTINE_PATH",
    ] {
        if std::env::var_os(var).is_some() {
            return Err(format!("Unset {var} before running verify-reorg").into());
        }
    }
    let tree = |revision: &str| {
        git(
            root,
            &[
                "rev-parse",
                "--verify",
                "--end-of-options",
                &format!("{revision}^{{tree}}"),
            ],
        )
    };
    let before_tree = tree(before)?;
    let after_tree = tree(after)?;
    let objects = stack::stack_file(&stock, "objects")?;
    let scratch = TempDir::new("entiny-verify-reorg-")?;
    let store = scratch.0.join("stock");
    fs::create_dir(&store)?;
    git(&store, &["init", "--bare", "--quiet"])?;
    fs::write(
        store.join("objects/info/alternates"),
        format!("{}\n", objects.display()),
    )?;

    let before = Snapshot::read(root, &scratch.0, &before_tree, "before")?;
    let after = Snapshot::read(root, &scratch.0, &after_tree, "after")?;
    if before.base != after.base {
        return Err("Pinned stock bases differ".into());
    }

    let mut passed = true;
    if before.ids()? != after.ids()? {
        repo::warn("Patch IDs or their names in FEATURES.md differ");
        passed = false;
    }
    let old = before.inventory()?;
    let new = after.inventory()?;
    if old != new {
        for name in old
            .keys()
            .chain(new.keys().filter(|name| !old.contains_key(*name)))
        {
            if old.get(name) != new.get(name) {
                repo::warn(&format!("Patch or author/date/message differs: {name}"));
            }
        }
        passed = false;
    }
    let external = git(
        root,
        &[
            "diff",
            "--no-ext-diff",
            "--name-status",
            &before_tree,
            &after_tree,
            "--",
            "src",
            "patches-native",
            "tools/entiny/src/config.rs",
        ],
    )?;
    if !external.is_empty() {
        repo::warn(&format!("Sources or native patches differ:\n{external}"));
        passed = false;
    }

    for profile in Profile::ALL {
        let left = before.replay(&store, &scratch.0.join("before.index"), profile)?;
        let right = after.replay(&store, &scratch.0.join("after.index"), profile)?;
        if left == right {
            success(&format!("{}: identical stock tree {left}", profile.name()));
        } else {
            let diff = git(
                &store,
                &[
                    "diff",
                    "--no-ext-diff",
                    "--name-status",
                    &left,
                    &right,
                    "--",
                ],
            )?;
            repo::warn(&format!("{}: stock tree differs:\n{diff}", profile.name()));
            passed = false;
        }
    }
    if passed {
        success("Patch IDs, authors, dates, messages and linked sources match");
    }
    Ok(passed)
}
