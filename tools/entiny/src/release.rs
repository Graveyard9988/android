use crate::{
    Result,
    repo::{native, read, walk, warn},
};
use regex::Regex;
use serde_json::{Map, Value, json};
use std::{
    env, fs,
    io::Write,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::{SystemTime, UNIX_EPOCH},
};

pub const GROUPS: [&str; 3] = ["new", "fixed", "removed"];
pub const LANGS: [&str; 2] = ["uk", "en"];
const SERVICE_AREAS: &[&str] = &["docs", "ci", "build", "merge", "rebase", "release"];
const POST_CHARS: usize = 3600;
// entiny: a base that fell out of history must not collapse the list to one commit
const FALLBACK_COUNT: u32 = 30;
const SITE_API: &str = "https://entiny.tech/api/entinygram/changelog";

const TEMPLATE: &str = "<!-- One bullet per user-facing change in both languages. Link a setting in uk as [label](tg://entinySettings/<slug>); en stays plain. Optional ### new, ### fixed, ### removed split a language. Delete a bullet if the change is reverted. -->

## uk

## en
";

pub type Groups = [Vec<String>; 3];

#[derive(Default, Clone)]
pub struct Sections(pub [Groups; 2]);

impl Sections {
    pub fn count(&self, lang: usize) -> usize {
        self.0[lang].iter().map(Vec::len).sum()
    }

    fn flat(&self, lang: usize) -> Vec<&str> {
        self.0[lang].iter().flatten().map(String::as_str).collect()
    }
}

fn parse_changelog(raw: &str) -> Result<Sections> {
    let comments = Regex::new(r"(?s)<!--.*?-->")?;
    let language = Regex::new(r"(?i)^##\s+(uk|en)\s*$")?;
    let group = Regex::new(r"(?i)^###\s+(new|fixed|removed)\s*$")?;
    let bullet = Regex::new(r"^\s*[-*•–]\s+(\S.*)$")?;
    let mut out = Sections::default();
    let mut lang = None;
    let mut current = 0;
    for line in comments.replace_all(raw, "").lines() {
        if let Some(found) = language.captures(line) {
            lang = LANGS.iter().position(|l| l.eq_ignore_ascii_case(&found[1]));
            current = 0;
        } else if let Some(found) = group.captures(line) {
            current = GROUPS
                .iter()
                .position(|g| g.eq_ignore_ascii_case(&found[1]))
                .unwrap_or(0);
        } else if let (Some(lang), Some(found)) = (lang, bullet.captures(line)) {
            out.0[lang][current].push(found[1].trim().to_owned());
        }
    }
    Ok(out)
}

fn bullets(items: &[String]) -> String {
    items
        .iter()
        .map(|b| format!("- {b}"))
        .collect::<Vec<_>>()
        .join("\n")
}

fn render_changelog(sections: &Sections) -> String {
    let language = |lang: usize| {
        let groups = &sections.0[lang];
        let used = (0..3)
            .filter(|g| !groups[*g].is_empty())
            .collect::<Vec<_>>();
        if used == [0] {
            return bullets(&groups[0]);
        }
        used.iter()
            .map(|g| format!("### {}\n{}", GROUPS[*g], bullets(&groups[*g])))
            .collect::<Vec<_>>()
            .join("\n\n")
    };
    format!("## uk\n{}\n\n## en\n{}\n", language(0), language(1))
}

pub fn strip_links(text: &str) -> Result<String> {
    Ok(Regex::new(r"\[([^\]]+)\]\([^)]*\)")?
        .replace_all(text, "$1")
        .into_owned())
}

fn today() -> Result<String> {
    let days = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs() / 86_400;
    let shifted = days + 719_468;
    let era = shifted / 146_097;
    let day_of_era = shifted % 146_097;
    let year_of_era =
        (day_of_era - day_of_era / 1460 + day_of_era / 36_524 - day_of_era / 146_096) / 365;
    let day_of_year = day_of_era - (365 * year_of_era + year_of_era / 4 - year_of_era / 100);
    let month_index = (5 * day_of_year + 2) / 153;
    let day = day_of_year - (153 * month_index + 2) / 5 + 1;
    let month = if month_index < 10 {
        month_index + 3
    } else {
        month_index - 9
    };
    let year = year_of_era + era * 400 + u64::from(month <= 2);
    Ok(format!("{year}{month:02}{day:02}"))
}

fn variable(name: &str) -> String {
    env::var(name).unwrap_or_default()
}

pub fn version(root: &Path) -> Result<bool> {
    // entiny: plugin only matrix legs have no pluginless worktree, the version props match in both
    let mut properties = root.join("worktree-pluginless/gradle.properties");
    if !properties.exists() {
        properties = root.join("worktree/gradle.properties");
    }
    let properties = read(&properties)?;
    let find = |pattern: &str| -> Result<String> {
        Ok(Regex::new(pattern)?
            .captures(&properties)
            .ok_or("failed to read APP_VERSION_NAME / APP_VERSION_CODE")?[1]
            .to_owned())
    };
    let base = find(r"(?m)^APP_VERSION_NAME=([^\r\n]+)")?;
    let app_code = find(r"(?m)^APP_VERSION_CODE=([0-9]+)\r?$")?;

    let track = if variable("PRERELEASE") == "true" {
        "beta"
    } else {
        "release"
    };
    let short = variable("GITHUB_SHA").chars().take(7).collect::<String>();
    let date = today()?;

    // entiny: INU_DAY_STATE is "YYYYMMDD:N", the number of builds shipped today
    let day_state = variable("INU_DAY_STATE");
    let mut parts = day_state.split(':');
    let same_day = parts.next() == Some(date.as_str());
    let raw = parts.next().unwrap_or("0").trim();
    let counter: u64 = if !same_day || raw.is_empty() {
        0
    } else {
        raw.parse()
            .map_err(|_| format!("invalid INU_DAY_STATE: {day_state}"))?
    };
    if counter > 9 {
        return Err(format!(
            "10+ builds already shipped today ({counter}), versionCode slot exhausted, wait for UTC midnight"
        )
        .into());
    }

    let track_state = variable("INU_TRACK_STATE");
    let (mut beta, mut release) = (0u64, 0u64);
    if !track_state.trim().is_empty() {
        let found = Regex::new(r"^(\S+)\s+beta:([0-9]+)\s+release:([0-9]+)$")?
            .captures(track_state.trim())
            .ok_or_else(|| format!("invalid INU_TRACK_STATE: {track_state}"))?;
        if found[1] == base {
            beta = found[2].parse()?;
            release = found[3].parse()?;
        }
    }
    let number = if track == "beta" {
        beta += 1;
        beta
    } else {
        release += 1;
        release
    };

    // entiny: the updater reads the version code from the file name, it never derives it again
    let code = date.parse::<u64>()? * 100 + counter * 10;
    let infix = if track == "beta" { "-beta" } else { "" };
    let apk = |abi: &str| format!("entinygram{infix}-{abi}-{base}-{code}.apk");
    let fields = [
        ("app-ver-name", base.clone()),
        ("app-ver-code", app_code),
        ("ver-name", format!("{base}-{short}")),
        ("ver-code", code.to_string()),
        ("day-counter", counter.to_string()),
        ("date", date.clone()),
        ("track", track.to_owned()),
        ("track-number", number.to_string()),
        ("label", format!("{track} {number}")),
        (
            "track-state",
            format!("{base} beta:{beta} release:{release}"),
        ),
        ("apk-arm64", apk("arm64")),
        ("apk-arm7", apk("armeabi-v7a")),
        ("tag", format!("v{base}-{track}.{number}")),
    ];
    let out = fields
        .iter()
        .map(|(key, value)| ((*key).to_owned(), json!(value)))
        .collect::<Map<_, _>>();
    let pretty = serde_json::to_string_pretty(&out)?;
    fs::create_dir_all("out")?;
    fs::write("out/version.json", format!("{pretty}\n"))?;
    let output = variable("GITHUB_OUTPUT");
    if !output.is_empty() {
        let lines = fields
            .iter()
            .map(|(key, value)| format!("{key}={value}"))
            .collect::<Vec<_>>()
            .join("\n");
        let mut file = fs::OpenOptions::new()
            .append(true)
            .create(true)
            .open(output)?;
        writeln!(file, "{lines}")?;
    }
    println!("{pretty}");
    Ok(true)
}

pub fn commits(args: &[String]) -> Result<bool> {
    let base = args.first().map(String::as_str);
    let head = args
        .get(1)
        .map(String::as_str)
        .ok_or("usage: release-commits <base> <head>")?;
    let known = |sha: &str| {
        Command::new("git")
            .args(["cat-file", "-e", &format!("{sha}^{{commit}}")])
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status()
            .is_ok_and(|status| status.success())
    };
    let mut log = vec!["log".to_owned(), "--first-parent".to_owned()];
    match base {
        Some(base) if base == head => log.extend(["-1".to_owned(), head.to_owned()]),
        Some(base) if !base.is_empty() && known(base) => log.push(format!("{base}..{head}")),
        _ => {
            eprintln!(
                "commits: base \"{}\" is not in history, using the last {FALLBACK_COUNT} commits",
                base.unwrap_or("")
            );
            log.extend([format!("-{FALLBACK_COUNT}"), head.to_owned()]);
        }
    }
    log.push("--pretty=format:%H%x00%ae%x00%B%x00%x00".to_owned());
    let output = Command::new("git")
        .args(&log)
        .stderr(Stdio::inherit())
        .output()?;
    if !output.status.success() {
        return Err(format!("git log failed ({})", output.status).into());
    }
    let text = String::from_utf8_lossy(&output.stdout);
    let found = text
        .split("\0\0")
        .filter(|chunk| !chunk.is_empty())
        .filter_map(|chunk| {
            let mut parts = chunk.splitn(3, '\0');
            let sha = parts.next().unwrap_or("").trim();
            let email = parts.next().unwrap_or("").trim();
            let message = parts.next().unwrap_or("").trim();
            (!sha.is_empty() && email != "ci@entinygram")
                .then(|| json!({ "sha": sha, "email": email, "message": message }))
        })
        .collect::<Vec<_>>();
    println!("{}", serde_json::to_string(&found)?);
    Ok(true)
}

fn commit_lines(commits: &[Value]) -> Result<Vec<String>> {
    let area = Regex::new(r"(?i)^\[([a-z-]+)\]\s*(.+)$")?;
    let noise =
        Regex::new(r"(?i)^(?:crowdin|export patches|export stgit|temp(?:orary)? debug|debug)")?;
    let mut out = Vec::new();
    for commit in commits.iter().rev() {
        let message = commit.get("message").and_then(Value::as_str).unwrap_or("");
        let first = message.split('\n').next().unwrap_or("").trim();
        let found = area.captures(first);
        if found
            .as_ref()
            .is_some_and(|f| SERVICE_AREAS.contains(&f[1].to_lowercase().as_str()))
        {
            continue;
        }
        let subject = found
            .as_ref()
            .and_then(|f| f.get(2))
            .map_or(first, |m| m.as_str())
            .trim();
        if subject.is_empty() || noise.is_match(subject) {
            continue;
        }
        let mut chars = subject.chars();
        if let Some(head) = chars.next() {
            out.push(head.to_uppercase().chain(chars).collect());
        }
    }
    Ok(out)
}

pub fn changelog(root: &Path) -> Result<bool> {
    let folder = root.join("changelogs");
    let draft_path = folder.join("unreleased.md");
    let draft = parse_changelog(&fs::read_to_string(&draft_path).unwrap_or_default())?;
    if draft.count(0) == 0 && draft.count(1) == 0 {
        eprintln!("changelog: changelogs/unreleased.md has no bullets, nothing to release");
        return Ok(false);
    }
    if draft.count(0) != draft.count(1) {
        eprintln!(
            "changelog: uk has {} bullets and en has {}, they should match",
            draft.count(0),
            draft.count(1)
        );
    }
    let declared = Regex::new(r#"(?:slug\s*=\s*|Entry\(\s*)"([A-Za-z0-9_-]+)""#)?;
    let mut files = Vec::new();
    walk(&native(root, "src/fork/ui/settings"), &[".kt"], &mut files)?;
    let mut slugs = std::collections::HashSet::new();
    for file in files {
        slugs.extend(
            declared
                .captures_iter(&read(&file)?)
                .map(|c| c[1].to_owned()),
        );
    }
    let linked = Regex::new(r"tg://entinySettings/([A-Za-z0-9_-]+)")?;
    for found in linked.captures_iter(&draft.flat(0).join("\n")) {
        if !slugs.contains(&found[1]) {
            eprintln!("changelog: unknown settings slug \"{}\"", &found[1]);
        }
    }

    let date = today()?;
    let target = folder.join(format!("{date}.md"));
    let mut merged = parse_changelog(&fs::read_to_string(&target).unwrap_or_default())?;
    for lang in 0..2 {
        for group in 0..3 {
            let fresh = draft.0[lang][group]
                .iter()
                .filter(|b| !merged.0[lang][group].contains(b))
                .cloned()
                .collect::<Vec<_>>();
            merged.0[lang][group].extend(fresh);
        }
    }
    fs::write(&target, render_changelog(&merged))?;
    fs::write(&draft_path, TEMPLATE)?;

    let visible = strip_links(&[merged.flat(0), merged.flat(1)].concat().join("\n"))?
        .encode_utf16()
        .count();
    println!(
        "changelog: wrote changelogs/{date}.md ({} uk, {} en bullets) and reset the draft",
        merged.count(0),
        merged.count(1)
    );
    if visible > POST_CHARS {
        eprintln!(
            "changelog: bullets are {visible} characters, over the {POST_CHARS} a single post can hold"
        );
    }
    println!(
        "next: git add changelogs/{date}.md, commit and push, then run the Build APK workflow"
    );
    Ok(true)
}

fn markdown(groups: &Groups, lang: usize) -> Result<String> {
    let titles = [
        ["Нове", "Виправлено", "Прибрано"],
        ["New", "Fixed", "Removed"],
    ];
    let list = |items: &[String]| -> Result<String> {
        let stripped = items
            .iter()
            .map(|b| strip_links(b))
            .collect::<Result<Vec<_>>>()?;
        Ok(bullets(&stripped))
    };
    let used = (0..3)
        .filter(|g| !groups[*g].is_empty())
        .collect::<Vec<_>>();
    if used.len() <= 1 && used.first().is_none_or(|g| *g == 0) {
        return list(&groups[0]);
    }
    let mut out = Vec::new();
    for group in used {
        out.push(format!(
            "### {}\n{}",
            titles[lang][group],
            list(&groups[group])?
        ));
    }
    Ok(out.join("\n\n"))
}

fn card(items: &[&str]) -> Result<Value> {
    let mut fixes = Vec::new();
    for item in items.iter().take(8) {
        let plain = strip_links(item)?.replace(['*', '_', '`'], "");
        let mut units = 0;
        fixes.push(
            plain
                .chars()
                .take_while(|c| {
                    units += c.len_utf16();
                    units <= 80
                })
                .collect::<String>(),
        );
    }
    Ok(json!({ "headline": "", "highlights": [], "fixes": fixes }))
}

fn out_dir(args: &[String]) -> Result<PathBuf> {
    let given = args
        .iter()
        .find(|a| !a.starts_with("--"))
        .map_or("out", String::as_str);
    Ok(std::path::absolute(given)?)
}

fn load(path: &Path) -> Result<Value> {
    Ok(serde_json::from_str(&read(path)?)?)
}

pub fn notes(root: &Path, args: &[String]) -> Result<bool> {
    let out = out_dir(args)?;
    let info = load(&out.join("build-info.json"))?;
    let track = if variable("PRERELEASE") == "true" {
        "beta"
    } else {
        "release"
    };
    let lines = commit_lines(
        info.get("commits")
            .and_then(Value::as_array)
            .map_or(&[], Vec::as_slice),
    )?;
    let mut sections = None;
    if track == "release" {
        let date = info.get("buildDate").and_then(Value::as_str);
        for name in date
            .into_iter()
            .chain(["unreleased"])
            .filter(|n| !n.is_empty())
        {
            let path = root.join("changelogs").join(format!("{name}.md"));
            let Ok(text) = fs::read_to_string(path) else {
                continue;
            };
            let found = parse_changelog(&text)?;
            if found.count(0) > 0 || found.count(1) > 0 {
                println!("notes: using changelogs/{name}.md");
                sections = Some(found);
                break;
            }
        }
        if sections.is_none() {
            warn(
                "notes: no changelog with bullets for this build, falling back to the commit list",
            );
            let mut fallback = Sections::default();
            fallback.0[0][0] = lines.clone();
            fallback.0[1][0] = lines.clone();
            sections = Some(fallback);
        }
    }
    let mut sections = sections.unwrap_or_default();
    if sections.count(0) == 0 {
        sections.0[0] = sections.0[1].clone();
    }
    if sections.count(1) == 0 {
        sections.0[1] = sections.0[0].clone();
    }
    let groups = |lang: usize| {
        let g = &sections.0[lang];
        json!({ "new": g[0], "fixed": g[1], "removed": g[2] })
    };
    let notes = json!({
        "track": track,
        "commits": lines,
        "uk": groups(0),
        "en": groups(1),
        "md": { "uk": markdown(&sections.0[0], 0)?, "en": markdown(&sections.0[1], 1)? },
        "site": { "en": card(&sections.flat(1))?, "uk": card(&sections.flat(0))? },
    });
    let pretty = serde_json::to_string_pretty(&notes)?;
    fs::create_dir_all(&out)?;
    fs::write(out.join("release-notes.json"), &pretty)?;
    println!("{pretty}");
    Ok(true)
}

fn publish(out: &Path, token: &str) -> Result<()> {
    let info = load(&out.join("build-info.json"))?;
    let notes = load(&out.join("release-notes.json"))?;
    let tag = variable("RELEASE_TAG");
    let mut body = Map::new();
    let version = if tag.is_empty() {
        info.get("verName").cloned()
    } else {
        Some(json!(tag.strip_prefix('v').unwrap_or(&tag)))
    };
    let url = if tag.is_empty() {
        String::new()
    } else {
        let repo = info.get("repo").and_then(Value::as_str).unwrap_or("");
        format!("https://github.com/{repo}/releases/tag/{tag}")
    };
    let beta = notes.get("track").and_then(Value::as_str) == Some("beta");
    for (key, value) in [
        ("version", version),
        ("prerelease", Some(json!(beta))),
        ("url", Some(json!(url))),
        ("site", notes.get("site").cloned()),
        ("md", notes.get("md").cloned()),
    ] {
        if let Some(value) = value {
            body.insert(key.to_owned(), value);
        }
    }
    let payload = out.join("site-payload.json");
    fs::write(&payload, serde_json::to_string(&body)?)?;
    let endpoint = env::var("SITE_API_URL").unwrap_or_else(|_| SITE_API.to_owned());
    // entiny: the token goes through stdin so it never shows up in a process list
    let mut child = Command::new("curl")
        .args([
            "--silent",
            "--show-error",
            "--max-time",
            "20",
            "--request",
            "POST",
        ])
        .args([
            "--header",
            "Content-Type: application/json",
            "--header",
            "@-",
        ])
        .arg("--data-binary")
        .arg(format!("@{}", payload.display()))
        .args(["--write-out", "\n%{http_code}", &endpoint])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()?;
    if let Some(mut stdin) = child.stdin.take() {
        writeln!(stdin, "Authorization: Bearer {token}")?;
    }
    let output = child.wait_with_output()?;
    fs::remove_file(&payload)?;
    if !output.status.success() {
        return Err(String::from_utf8_lossy(&output.stderr).trim().into());
    }
    let text = String::from_utf8_lossy(&output.stdout);
    let (answer, status) = text.rsplit_once('\n').unwrap_or(("", &text));
    println!("site: {status} {answer}");
    Ok(())
}

// entiny: best effort, a missing token or an unreachable site must never fail a release
pub fn site(args: &[String]) -> Result<bool> {
    let token = variable("CHANGELOG_TOKEN");
    if token.is_empty() {
        eprintln!("site: CHANGELOG_TOKEN not set, skipping");
        return Ok(true);
    }
    if let Err(error) = publish(&out_dir(args)?, &token) {
        eprintln!("site: failed ({error})");
    }
    Ok(true)
}

fn json_strings(value: &Value) -> Vec<String> {
    value
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| item.as_str().map(str::to_owned))
        .collect()
}

pub fn github(args: &[String]) -> Result<bool> {
    let changelog_arg = args
        .windows(2)
        .find(|w| w[0] == "--changelog")
        .map(|w| w[1].as_str());

    let (info, notes) = if let Some(path) = changelog_arg {
        let mut sections = parse_changelog(&read(Path::new(path))?)?;
        if sections.count(0) == 0 {
            sections.0[0] = sections.0[1].clone();
        }
        if sections.count(1) == 0 {
            sections.0[1] = sections.0[0].clone();
        }
        let repo = {
            let r = variable("RELEASE_REPO");
            if r.is_empty() { "entinyGram/android".into() } else { r }
        };
        let info = crate::post::Info {
            base: variable("RELEASE_BASE"),
            label: variable("RELEASE_LABEL"),
            beta: false,
            repo,
            tag: variable("RELEASE_TAG"),
            prev_tag: variable("PREV_RELEASE_TAG"),
        };
        (info, sections)
    } else {
        let out = out_dir(args)?;
        let build = load(&out.join("build-info.json"))?;
        let written = load(&out.join("release-notes.json"))?;
        let mut sections = Sections::default();
        for (lang, name) in LANGS.iter().enumerate() {
            for (group, key) in GROUPS.iter().enumerate() {
                sections.0[lang][group] = json_strings(&written[name][key]);
            }
        }
        let info = crate::post::Info {
            base: build["base"].as_str().unwrap_or("").to_owned(),
            label: build["label"].as_str().unwrap_or("").to_owned(),
            beta: build["track"].as_str() == Some("beta"),
            repo: build["repo"].as_str().unwrap_or("entinyGram/android").to_owned(),
            tag: variable("RELEASE_TAG"),
            prev_tag: variable("PREV_RELEASE_TAG"),
        };
        (info, sections)
    };

    print!("{}", crate::post::github_release(&info, &notes)?);
    Ok(true)
}
