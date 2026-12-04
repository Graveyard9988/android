use crate::{
    Result,
    release::{GROUPS, Sections, strip_links},
};
use regex::Regex;
use serde_json::{Value, json};

const GROUP_TITLE: [[&str; 3]; 2] = [
    ["Нове", "Виправлено", "Прибрано"],
    ["New", "Fixed", "Removed"],
];
pub const UK: usize = 0;
pub const EN: usize = 1;
const CAPTION_LIMIT: usize = 1000;
const MESSAGE_LIMIT: usize = 3800;
const RICH_LIMIT: usize = 32000;
const BETA_WARNING: &str =
    "Pre-release build for testing. It is unstable and may crash or misbehave.";
const DONATE: &[(&str, &str)] = &[
    ("Boosty", "https://boosty.to/entaytion/donate"),
    (
        "Telegram",
        "https://t.me/sendgrams?to=entaytion&amount=0.1&text=thx+for+entiny",
    ),
    ("monobank", "https://send.monobank.ua/jar/RGYa8zo8y"),
    ("Patreon", "https://www.patreon.com/c/Entaytion"),
    ("Website", "https://entaytion.is-a.dev/donate"),
];
const SITE_LABEL: &str = "Усі нові функції на сайті / All new features on the website";

pub struct Info {
    pub base: String,
    pub label: String,
    pub beta: bool,
    pub repo: String,
    pub tag: String,
    pub prev_tag: String,
}

impl Info {
    fn name(&self) -> String {
        format!("entinyGram {} · {}", self.base, self.label)
    }

    // entiny: UpdateHelper.kt searches for these exact tags and clips its dialog to the first blockquote
    fn track_tag(&self) -> &'static str {
        if self.beta { "#prerelease" } else { "#release" }
    }

    fn diff_url(&self) -> Option<String> {
        (!self.tag.is_empty() && !self.prev_tag.is_empty() && self.tag != self.prev_tag).then(
            || {
                format!(
                    "https://github.com/{}/compare/{}...{}",
                    self.repo, self.prev_tag, self.tag
                )
            },
        )
    }
}

fn site_url() -> String {
    std::env::var("SITE_CHANGELOG_URL")
        .unwrap_or_else(|_| "https://entaytion.is-a.dev/entinygram/changelog".into())
}

fn length(text: &str) -> usize {
    text.encode_utf16().count()
}

#[derive(Clone, PartialEq)]
pub enum Style {
    Bold,
    Italic,
    Quote,
    Link(String),
}

#[derive(Clone)]
pub struct Span {
    pub style: Style,
    pub offset: usize,
    pub length: usize,
}

#[derive(Clone, Default)]
pub struct Rich {
    pub text: String,
    pub spans: Vec<Span>,
}

impl Rich {
    fn plain(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            spans: Vec::new(),
        }
    }

    fn wrap(mut self, style: Style) -> Self {
        let length = length(&self.text);
        if length > 0 {
            self.spans.insert(
                0,
                Span {
                    style,
                    offset: 0,
                    length,
                },
            );
        }
        self
    }

    fn push(mut self, other: Rich) -> Self {
        let shift = length(&self.text);
        self.text.push_str(&other.text);
        self.spans.extend(other.spans.into_iter().map(|mut span| {
            span.offset += shift;
            span
        }));
        self
    }

    pub fn json(&self) -> Value {
        let spans = self
            .spans
            .iter()
            .map(|span| {
                let (kind, url) = match &span.style {
                    Style::Bold => ("bold", None),
                    Style::Italic => ("italic", None),
                    Style::Quote => ("quote", None),
                    Style::Link(url) => ("link", Some(url)),
                };
                json!({ "kind": kind, "offset": span.offset, "length": span.length, "url": url })
            })
            .collect::<Vec<_>>();
        json!({ "text": self.text, "entities": spans })
    }
}

fn join(parts: impl IntoIterator<Item = Rich>, separator: &str) -> Rich {
    parts
        .into_iter()
        .enumerate()
        .fold(Rich::default(), |all, (index, part)| {
            let all = if index > 0 {
                all.push(Rich::plain(separator))
            } else {
                all
            };
            all.push(part)
        })
}

fn bold(text: impl Into<String>) -> Rich {
    Rich::plain(text).wrap(Style::Bold)
}

fn link(text: impl Into<String>, url: impl Into<String>) -> Rich {
    Rich::plain(text).wrap(Style::Link(url.into()))
}

fn donate() -> Rich {
    Rich::plain("Підтримати / Donate: ").push(join(
        DONATE.iter().map(|(name, url)| link(*name, *url)),
        " · ",
    ))
}

/// `[text](url)` becomes a link and `**text**` bold, line by line.
fn markup(lines: &[String]) -> Result<Rich> {
    let pattern = Regex::new(r"\[([^\]]+)\]\(([^)]+)\)|\*\*([^*]+)\*\*")?;
    let text = lines.join("\n");
    let rendered = text
        .split('\n')
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .map(|line| {
            let mut out = Rich::default();
            let mut last = 0;
            for found in pattern.captures_iter(line) {
                let whole = found.get(0).map(|m| m.range()).unwrap_or_default();
                out = out.push(Rich::plain(&line[last..whole.start]));
                out = out.push(match found.get(1) {
                    Some(label) => link(label.as_str(), &found[2]),
                    None => bold(&found[3]),
                });
                last = whole.end;
            }
            out.push(Rich::plain(&line[last..]))
        })
        .collect::<Vec<_>>();
    Ok(join(rendered, "\n"))
}

fn note_text(item: &str, links: bool) -> Result<String> {
    if links {
        Ok(item.to_owned())
    } else {
        strip_links(item)
    }
}

/// Note lines for one language, with group titles only when it uses more than `new`.
pub fn note_lines(sections: &Sections, lang: usize, links: bool) -> Result<Vec<String>> {
    let groups = &sections.0[lang];
    let used = (0..GROUPS.len())
        .filter(|group| !groups[*group].is_empty())
        .collect::<Vec<_>>();
    let mut lines = Vec::new();
    for &group in &used {
        if used != [0] {
            lines.push(format!("**{}**", GROUP_TITLE[lang][group]));
        }
        for item in &groups[group] {
            lines.push(format!("– {}", note_text(item, links)?));
        }
    }
    Ok(lines)
}

fn caption_for(info: &Info, notes: &[String]) -> Result<Rich> {
    let mut footer = Vec::new();
    if let Some(url) = info.diff_url() {
        footer.push(link("Full diff on GitHub", url));
    }
    footer.push(Rich::plain(format!(
        "{} · @entinyGram · @entinyGramChat",
        info.track_tag()
    )));
    footer.push(donate());
    let mut parts = vec![bold(info.name())];
    if info.beta {
        parts.push(Rich::plain(BETA_WARNING).wrap(Style::Italic));
    }
    parts.push(markup(notes)?.wrap(Style::Quote));
    parts.push(join(footer, "\n"));
    Ok(join(parts, "\n\n"))
}

fn ends(lines: &[String], count: usize) -> Vec<String> {
    let mut out = lines[..count].to_vec();
    out.push("...".into());
    out.extend_from_slice(&lines[lines.len() - count..]);
    out
}

/// Caption under the apk, keeping the first and last lines until it fits the telegram limit.
pub fn caption(info: &Info, notes: &[String]) -> Result<Rich> {
    let full = caption_for(info, notes)?;
    if length(&full.text) <= CAPTION_LIMIT {
        return Ok(full);
    }
    for count in (1..=notes.len() / 2).rev() {
        let cut = caption_for(info, &ends(notes, count))?;
        if length(&cut.text) <= CAPTION_LIMIT {
            return Ok(cut);
        }
    }
    caption_for(info, &[format!("Update {}", info.base)])
}

pub struct MainPost {
    pub first: Rich,
    pub reply: Option<Rich>,
}

impl MainPost {
    pub fn json(&self) -> Value {
        json!({ "first": self.first.json(), "reply": self.reply.as_ref().map(Rich::json) })
    }
}

/// Ukrainian text with english in a collapsed quote, split into a reply when too long.
pub fn main_post(info: &Info, notes: &Sections, download: &str, extra: &str) -> Result<MainPost> {
    let head = bold(info.name())
        .push(Rich::plain(" — "))
        .push(link("Завантажити / Download", download));
    let site = link(SITE_LABEL, site_url());
    let tags = Rich::plain("#release · @entinyGram · @entinyGramChat");
    let uk = markup(&note_lines(notes, UK, true)?)?;
    let en = markup(&note_lines(notes, EN, false)?)?.wrap(Style::Quote);
    let mut opening = vec![head];
    if !extra.is_empty() {
        opening.push(Rich::plain(extra));
    }
    opening.push(uk);
    let closing = [site, tags.clone(), donate()];
    let english = Rich::plain("English:\n").push(en.clone());
    let whole = join(
        opening
            .iter()
            .cloned()
            .chain([english])
            .chain(closing.iter().cloned()),
        "\n\n",
    );
    if length(&whole.text) <= MESSAGE_LIMIT {
        return Ok(MainPost {
            first: whole,
            reply: None,
        });
    }
    let reply = bold(info.name())
        .push(Rich::plain(" · English\n\n"))
        .push(en);
    Ok(MainPost {
        first: join(opening.into_iter().chain(closing), "\n\n"),
        reply: Some(join([reply, tags], "\n\n")),
    })
}

#[derive(Clone)]
pub struct Section {
    title: String,
    lines: Vec<String>,
}

pub fn rich_sections(sections: &Sections, lang: usize, links: bool) -> Result<Vec<Section>> {
    let mut out = Vec::new();
    for (group, items) in sections.0[lang].iter().enumerate() {
        if items.is_empty() {
            continue;
        }
        out.push(Section {
            title: GROUP_TITLE[lang][group].into(),
            lines: items
                .iter()
                .map(|item| note_text(item, links))
                .collect::<Result<_>>()?,
        });
    }
    Ok(out)
}

pub fn commit_section(info: &Info, commits: &[String]) -> Vec<Section> {
    let lines = if commits.is_empty() {
        vec![format!("Update {}", info.base)]
    } else {
        commits.to_vec()
    };
    vec![Section {
        title: "New".into(),
        lines,
    }]
}

pub struct Apk {
    pub id: String,
    pub file: String,
}

pub fn rich_apks(files: &[String]) -> Vec<Apk> {
    files
        .iter()
        .enumerate()
        .map(|(index, file)| Apk {
            id: format!("apk{index}"),
            file: file.clone(),
        })
        .collect()
}

fn variant(file: &str) -> Result<String> {
    let pattern = Regex::new(r"-(plugins-)?(arm64|armeabi-v7a)-")?;
    let Some(found) = pattern.captures(file) else {
        return Ok(file.to_owned());
    };
    let arch = if &found[2] == "arm64" {
        "arm64"
    } else {
        "arm7"
    };
    let plugins = if found.get(1).is_some() {
        " · plugins"
    } else {
        ""
    };
    Ok(format!("{arch}{plugins}"))
}

fn escape(text: &str) -> String {
    text.replace('<', "&lt;").replace('>', "&gt;")
}

fn details(title: &str, sections: &[Section], open: bool) -> String {
    let mut body = sections
        .iter()
        .filter(|section| !section.lines.is_empty())
        .map(|section| {
            let lines = section
                .lines
                .iter()
                .map(|line| format!("- {}", escape(line)))
                .collect::<Vec<_>>()
                .join("\n");
            format!("### {}\n{lines}", section.title)
        })
        .collect::<Vec<_>>()
        .join("\n\n");
    if body.is_empty() {
        body = "- ...".into();
    }
    let open = if open { " open" } else { "" };
    format!("<details{open}><summary><strong>{title}</strong></summary>\n\n{body}\n\n</details>")
}

#[derive(Clone, Copy)]
enum Cut {
    Nothing,
    Ends(usize),
    Everything,
}

impl Cut {
    fn apply(self, sections: &[Section]) -> Vec<Section> {
        sections
            .iter()
            .map(|section| {
                let lines = match self {
                    Cut::Ends(count) if section.lines.len() > count * 2 => {
                        ends(&section.lines, count)
                    }
                    Cut::Everything => vec!["...".into()],
                    _ => section.lines.clone(),
                };
                Section {
                    title: section.title.clone(),
                    lines,
                }
            })
            .collect()
    }
}

fn fit(longest: usize, render: impl Fn(Cut) -> String) -> String {
    std::iter::once(Cut::Nothing)
        .chain((1..=longest / 2).rev().map(Cut::Ends))
        .map(&render)
        .find(|text| length(text) <= RICH_LIMIT)
        .unwrap_or_else(|| render(Cut::Everything))
}

fn longest(groups: &[&[Section]]) -> usize {
    groups
        .iter()
        .flat_map(|sections| sections.iter())
        .map(|section| section.lines.len())
        .max()
        .unwrap_or(0)
}

fn markdown_donate(prefix: &str) -> String {
    let links = DONATE
        .iter()
        .map(|(name, url)| format!("[{name}]({url})"))
        .collect::<Vec<_>>()
        .join(" · ");
    format!("{prefix}: {links}")
}

fn rich_head(items: impl IntoIterator<Item = Option<String>>) -> String {
    items
        .into_iter()
        .flatten()
        .map(|item| format!("- {item}"))
        .collect::<Vec<_>>()
        .join("\n")
}

fn rich_files(apks: &[Apk]) -> Result<String> {
    Ok(apks
        .iter()
        .map(|apk| {
            Ok(format!(
                "![](tg://document?id={} \"{}\")",
                apk.id,
                variant(&apk.file)?
            ))
        })
        .collect::<Result<Vec<_>>>()?
        .join("\n"))
}

fn blocks(items: &[String]) -> String {
    items
        .iter()
        .filter(|item| !item.is_empty())
        .cloned()
        .collect::<Vec<_>>()
        .join("\n\n")
}

fn footer(tag: &str) -> String {
    format!("<footer>{tag} · @entinyGram · @entinyGramChat</footer>")
}

pub fn rich_ci(info: &Info, sections: &[Section], apks: &[Apk]) -> Result<String> {
    let head = rich_head([
        Some(markdown_donate("Donate")),
        info.diff_url()
            .map(|url| format!("[Full diff on GitHub]({url})")),
        info.beta.then(|| format!("*{BETA_WARNING}*")),
    ]);
    let files = rich_files(apks)?;
    Ok(fit(longest(&[sections]), |cut| {
        blocks(&[
            format!("##### {}", info.name()),
            head.clone(),
            files.clone(),
            details("What's new", &cut.apply(sections), true),
            footer(info.track_tag()),
        ])
    }))
}

pub fn rich_main(
    info: &Info,
    notes: &Sections,
    apks: &[Apk],
    extra: &str,
    cover: bool,
) -> Result<String> {
    let uk = rich_sections(notes, UK, true)?;
    let en = rich_sections(notes, EN, false)?;
    let head = rich_head([
        Some(markdown_donate("Підтримати")),
        info.diff_url()
            .map(|url| format!("[Повний diff на GitHub]({url})")),
        Some(format!("[{SITE_LABEL}]({})", site_url())),
    ]);
    let files = rich_files(apks)?;
    Ok(fit(longest(&[&uk, &en]), |cut| {
        blocks(&[
            format!("##### {}", info.name()),
            if cover {
                "![](tg://photo?id=cover)".into()
            } else {
                String::new()
            },
            head.clone(),
            escape(extra),
            files.clone(),
            details("Що нового", &cut.apply(&uk), true),
            details("What's new", &cut.apply(&en), false),
            footer("#release"),
        ])
    }))
}
