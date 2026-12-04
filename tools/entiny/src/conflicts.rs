use crate::{
    Result,
    patch_stack::{self as stack, git},
    repo::{native, read, success, walk},
};
use regex::Regex;
use std::{collections::BTreeSet, path::Path};

const JAVA: &str = "worktree/TMessagesProj/src/main/java";

/// The patch a stopped rebase sits on and the files it still has to resolve.
pub fn stopped(root: &Path) -> Result<bool> {
    let dir = root.join("worktree");
    if !stack::rebasing(&dir)? {
        success("No rebase in progress");
        return Ok(true);
    }
    println!(
        "{}",
        git(&dir, &["log", "-1", "--format=%h %s", "REBASE_HEAD"])?
    );
    println!(
        "{}",
        git(&dir, &["diff", "--name-only", "--diff-filter=U"])?
    );
    Ok(false)
}

fn last_line(text: &str, pattern: &str) -> Result<Option<usize>> {
    let pattern = Regex::new(pattern)?;
    Ok(text
        .lines()
        .enumerate()
        .filter(|(_, line)| pattern.is_match(line))
        .map(|(index, _)| index + 1)
        .last())
}

/// Every `INDEXED BY` in stock has to name an index the schema still creates.
// entiny: checkSQLException swallows the prepare error, so a missing index silently disables the query
pub fn forced_indexes(root: &Path) -> Result<bool> {
    let java = native(root, JAVA);
    let storage = read(&native(
        &java,
        "org/telegram/messenger/MessagesStorage.java",
    ))?;
    let migrations = read(&native(
        &java,
        "org/telegram/messenger/DatabaseMigrationHelper.java",
    ))?;
    let mut files = Vec::new();
    walk(&java, &[".java"], &mut files)?;
    let forced = Regex::new(r"INDEXED BY (\w+)")?;
    let mut indexes = BTreeSet::new();
    for file in files {
        indexes.extend(
            forced
                .captures_iter(&read(&file)?)
                .map(|found| found[1].to_owned()),
        );
    }
    let mut passed = true;
    let mut broken = |message: String| {
        println!("{message}");
        passed = false;
    };
    for index in &indexes {
        let create = format!(r"CREATE INDEX IF NOT EXISTS {index} ON");
        if !Regex::new(&create)?.is_match(&storage) {
            broken(format!(
                "{index}: not created in MessagesStorage.createTables"
            ));
        }
        let created = last_line(&migrations, &create)?;
        let dropped = last_line(&migrations, &format!(r"DROP INDEX IF EXISTS {index}\b"))?;
        if created.is_none() {
            broken(format!("{index}: never created by a migration"));
        }
        if dropped.is_some_and(|dropped| created.unwrap_or(0) < dropped) {
            broken(format!(
                "{index}: dropped by a migration after its last creation"
            ));
        }
    }
    success(&format!("{} forced indexes checked", indexes.len()));
    Ok(passed)
}
