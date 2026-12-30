use crate::{
    Result,
    release::{Sections, strip_links},
};
use regex::Regex;
use serde_json::{Value, json};
use std::sync::LazyLock;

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
const DONATE_URL: &str = "https://entaytion.is-a.dev/donate";
const DONATE: &[(&str, &str)] = &[
    ("monobank", "https://send.monobank.ua/jar/RGYa8zo8y"),
    ("Boosty", "https://boosty.to/entaytion/donate"),
    ("Patreon", "https://www.patreon.com/c/Entaytion"),
    (
        "Telegram",
        "https://t.me/sendgrams?to=entaytion&amount=0.1&text=thx+for+entiny",
    ),
];
const SITE_LABEL: &str = "усі зміни · full changelog";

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

    fn release_url(&self) -> Option<String> {
        (!self.beta && !self.tag.is_empty() && !self.repo.is_empty())
            .then(|| format!("https://github.com/{}/releases/tag/{}", self.repo, self.tag))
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
    std::env::var("SITE_CHANGELOG_URL").unwrap_or_else(|_| "https://entinygram.exp.dog/changelog".into())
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
        if other.spans.is_empty() {
            self.text.push_str(&other.text);
            return self;
        }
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
    let mut out = Rich::default();
    for (index, part) in parts.into_iter().enumerate() {
        if index > 0 {
            out.text.push_str(separator);
        }
        out = out.push(part);
    }
    out
}

fn bold(text: impl Into<String>) -> Rich {
    Rich::plain(text).wrap(Style::Bold)
}

fn link(text: impl Into<String>, url: impl Into<String>) -> Rich {
    Rich::plain(text).wrap(Style::Link(url.into()))
}

fn donate() -> Rich {
    link("Support", DONATE_URL)
        .push(Rich::plain(" ("))
        .push(join(
            DONATE.iter().map(|(name, url)| link(*name, *url)),
            " · ",
        ))
        .push(Rich::plain(")"))
}

fn strip_attribution(item: &str) -> (&str, Option<&str>) {
    static ATTRIBUTION: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"(?i)\s*[-–—]\s*\*(?:inspired by|ported from|натхнення з)\s+([^*]+?)\*\s*$")
            .unwrap()
    });
    if let Some(cap) = ATTRIBUTION.captures(item) {
        let end = cap.get(0).unwrap().start();
        let credit = cap.get(1).unwrap().as_str().trim();
        return (item[..end].trim_end(), Some(credit));
    }
    (item, None)
}

fn extract_credits(sections: &Sections) -> Vec<&str> {
    let mut out = vec!["inugram"];
    for item in sections.0.iter().flatten().flatten() {
        if let (_, Some(credit)) = strip_attribution(item)
            && !out.iter().any(|c| c.eq_ignore_ascii_case(credit))
        {
            out.push(credit);
        }
    }
    out
}

enum NoteFormat {
    Telegram { links: bool },
    GitHub,
}

fn compact_note_lines(sections: &Sections, lang: usize, format: NoteFormat) -> Result<Vec<String>> {
    let (bullet, links) = match format {
        NoteFormat::Telegram { links } => ("–", links),
        NoteFormat::GitHub => ("-", false),
    };
    let groups = &sections.0[lang];
    let mut lines = Vec::new();
    for (group, items) in groups.iter().enumerate() {
        if items.is_empty() {
            continue;
        }
        if group > 0 {
            if matches!(format, NoteFormat::GitHub) && !lines.is_empty() {
                lines.push(String::new());
            }
            lines.push(format!("**{}:**", GROUP_TITLE[lang][group]));
        }
        for item in items {
            let (clean, _) = strip_attribution(item);
            lines.push(format!("{bullet} {}", note_text(clean, links)?));
        }
    }
    Ok(lines)
}

/// `[text](url)` becomes a link and `**text**` bold, line by line.
fn markup<'a>(lines: impl IntoIterator<Item = &'a str>) -> Rich {
    static MARKUP: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"\[([^\]]+)\]\(([^)]+)\)|\*\*([^*]+)\*\*").unwrap());
    let rendered = lines
        .into_iter()
        .flat_map(|line| line.split('\n'))
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .map(|line| {
            let mut out = Rich::default();
            let mut last = 0;
            for found in MARKUP.captures_iter(line) {
                let whole = found.get(0).unwrap().range();
                out.text.push_str(&line[last..whole.start]);
                out = out.push(match found.get(1) {
                    Some(label) => link(label.as_str(), &found[2]),
                    None => bold(&found[3]),
                });
                last = whole.end;
            }
            out.text.push_str(&line[last..]);
            out
        });
    join(rendered, "\n")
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
    let titles = groups.iter().skip(1).any(|items| !items.is_empty());
    let mut lines = Vec::new();
    for (group, items) in groups.iter().enumerate() {
        if items.is_empty() {
            continue;
        }
        if titles {
            lines.push(format!("**{}**", GROUP_TITLE[lang][group]));
        }
        for item in items {
            lines.push(format!("– {}", note_text(item, links)?));
        }
    }
    Ok(lines)
}

fn caption_for<'a>(info: &Info, notes: impl IntoIterator<Item = &'a str>) -> Rich {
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
    parts.push(markup(notes).wrap(Style::Quote));
    parts.push(join(footer, "\n"));
    join(parts, "\n\n")
}

fn ends(lines: &[String], count: usize) -> impl Iterator<Item = &str> {
    lines[..count]
        .iter()
        .map(String::as_str)
        .chain(["..."])
        .chain(lines[lines.len() - count..].iter().map(String::as_str))
}

/// Caption under the apk, keeping the first and last lines until it fits the telegram limit.
pub fn caption(info: &Info, notes: &[String]) -> Result<Rich> {
    let full = caption_for(info, notes.iter().map(String::as_str));
    if length(&full.text) <= CAPTION_LIMIT {
        return Ok(full);
    }
    for count in (1..=notes.len() / 2).rev() {
        let cut = caption_for(info, ends(notes, count));
        if length(&cut.text) <= CAPTION_LIMIT {
            return Ok(cut);
        }
    }
    Ok(caption_for(
        info,
        [format!("Update {}", info.base).as_str()],
    ))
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

/// Compact exteraGram-style native post: header, bulleted links, UK + EN lists, credits and tags.
pub fn main_post(
    info: &Info,
    notes: &Sections,
    download: &str,
    extra: &str,
    cover: &str,
) -> Result<MainPost> {
    let mut head = if cover.is_empty() {
        Rich::default()
    } else {
        link("\u{200B}", cover)
    };
    head = head.push(Rich::plain("📡 ")).push(bold(info.name()));

    let mut link_rows = Vec::new();
    let mut dl_row = vec![link("Download", download)];
    if let Some(url) = info.release_url() {
        dl_row.push(link("GitHub", url));
    }
    link_rows.push(Rich::plain("• ").push(join(dl_row, " · ")));

    let mut web_row = vec![link("Website", site_url())];
    if let Some(url) = info.diff_url() {
        web_row.push(link("Full diff", url));
    }
    link_rows.push(Rich::plain("• ").push(join(web_row, " · ")));
    link_rows.push(Rich::plain("• ").push(donate()));
    let links_block = join(link_rows, "\n");

    let uk = compact_note_lines(notes, UK, NoteFormat::Telegram { links: true })?;
    let en = compact_note_lines(notes, EN, NoteFormat::Telegram { links: false })?;
    let uk_body = markup(uk.iter().map(String::as_str));
    let en_body = markup(en.iter().map(String::as_str)).wrap(Style::Quote);
    let uk_block = Rich::plain("🇺🇦 ")
        .push(bold("UK:"))
        .push(Rich::plain("\n"))
        .push(uk_body);
    let en_header = Rich::plain("🇺🇸 ").push(bold("EN:")).push(Rich::plain("\n"));

    let credits = bold("Thanks to: ").push(Rich::plain(extract_credits(notes).join(", ")));
    let tags = "#release · @entinyGram · @entinyGramChat";

    let mut opening = vec![head, links_block];
    if !extra.is_empty() {
        opening.push(Rich::plain(extra));
    }
    opening.push(uk_block);
    let opening = join(opening, "\n\n");
    let closing = join([credits, Rich::plain(tags)], "\n\n");
    let size = [&opening, &en_header, &en_body, &closing]
        .iter()
        .map(|part| length(&part.text))
        .sum::<usize>();
    if size + 2 * length("\n\n") <= MESSAGE_LIMIT {
        return Ok(MainPost {
            first: join([opening, en_header.push(en_body), closing], "\n\n"),
            reply: None,
        });
    }

    let reply = Rich::plain("🇺🇸 ")
        .push(bold(format!("{} · EN", info.name())))
        .push(Rich::plain("\n\n"))
        .push(en_body);
    Ok(MainPost {
        first: join([opening, closing], "\n\n"),
        reply: Some(join([reply, Rich::plain(tags)], "\n\n")),
    })
}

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

fn variant(file: &str) -> String {
    static VARIANT: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"-(plugins-)?(arm64|armeabi-v7a)-").unwrap());
    let Some(found) = VARIANT.captures(file) else {
        return file.to_owned();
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
    format!("{arch}{plugins}")
}

fn escape(text: &str) -> String {
    text.replace('<', "&lt;").replace('>', "&gt;")
}

fn details(title: &str, sections: &[Section], open: bool, cut: Cut) -> String {
    let mut body = sections
        .iter()
        .filter(|section| matches!(cut, Cut::Everything) || !section.lines.is_empty())
        .map(|section| {
            let lines = cut
                .lines(&section.lines)
                .into_iter()
                .map(|line| format!("- {}", escape(line)))
                .collect::<Vec<_>>()
                .join("\n");
            format!("### {}\n{lines}", section.title.to_lowercase())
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
    fn lines(self, lines: &[String]) -> Vec<&str> {
        match self {
            Cut::Ends(count) if lines.len() > count * 2 => ends(lines, count).collect(),
            Cut::Everything => vec!["..."],
            _ => lines.iter().map(String::as_str).collect(),
        }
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

fn donate_links() -> String {
    DONATE
        .iter()
        .map(|(name, url)| format!("[{name}]({url})"))
        .collect::<Vec<_>>()
        .join(" · ")
}

fn markdown_donate(prefix: &str) -> String {
    format!("{prefix}: {}", donate_links())
}

fn rich_head(items: impl IntoIterator<Item = Option<String>>) -> String {
    items
        .into_iter()
        .flatten()
        .map(|item| format!("- {item}"))
        .collect::<Vec<_>>()
        .join("\n")
}

fn rich_files(apks: &[Apk]) -> String {
    apks.iter()
        .map(|apk| {
            format!(
                "![](tg://document?id={} \"{}\")",
                apk.id,
                variant(&apk.file)
            )
        })
        .collect::<Vec<_>>()
        .join("\n")
}

fn blocks(items: &[&str]) -> String {
    items
        .iter()
        .copied()
        .filter(|item| !item.is_empty())
        .collect::<Vec<_>>()
        .join("\n\n")
}

fn footer(tag: &str) -> String {
    format!("<footer>{tag} · @entinyGram · @entinyGramChat</footer>")
}

pub fn rich_ci(info: &Info, sections: &[Section], apks: &[Apk]) -> Result<String> {
    let head = rich_head([
        Some(markdown_donate("support")),
        info.diff_url()
            .map(|url| format!("[full diff on GitHub]({url})")),
        info.beta.then(|| format!("*{BETA_WARNING}*")),
    ]);
    let title = format!("##### {}", info.name());
    let files = rich_files(apks);
    let footer = footer(info.track_tag());
    Ok(fit(longest(&[sections]), |cut| {
        blocks(&[
            &title,
            &head,
            &files,
            &details("what's new", sections, true, cut),
            &footer,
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
        Some(markdown_donate("підтримати")),
        info.diff_url()
            .map(|url| format!("[зміни на GitHub]({url})")),
        Some(format!("[{SITE_LABEL}]({})", site_url())),
    ]);
    let cover = if cover {
        "![](tg://photo?id=cover)"
    } else {
        ""
    };
    let title = format!("### {}", info.name());
    let extra = escape(extra);
    let files = rich_files(apks);
    let footer = footer("#release");
    Ok(fit(longest(&[&uk, &en]), |cut| {
        blocks(&[
            cover,
            &title,
            &extra,
            &files,
            &head,
            &details("що нового", &uk, true, cut),
            &details("what's new", &en, false, cut),
            &footer,
        ])
    }))
}

pub fn github_release(info: &Info, notes: &Sections) -> Result<String> {
    let repo = if info.repo.is_empty() {
        "entinyGram/android"
    } else {
        info.repo.as_str()
    };
    let banner = format!(
        "<p align=\"center\">\n  <img src=\"https://raw.githubusercontent.com/{repo}/main/assets/banner.svg\" width=\"100%\" alt=\"entinyGram\" />\n</p>"
    );

    let mut top_links = vec![
        format!("<a href=\"{}\">Website</a>", site_url()),
        "<a href=\"https://t.me/entinyGram\">Channel</a>".into(),
        "<a href=\"https://t.me/entinyGramChat\">Chat</a>".into(),
    ];
    if let Some(url) = info.diff_url() {
        top_links.push(format!("<a href=\"{url}\">Full diff</a>"));
    }
    top_links.push(format!("<a href=\"{DONATE_URL}\">Support</a>"));
    let links_bar = format!("<p align=\"center\">\n  {}\n</p>", top_links.join(" ·\n  "));

    let mut en_lines = compact_note_lines(notes, EN, NoteFormat::GitHub)?;
    if en_lines.is_empty() {
        let fallback = if !info.tag.is_empty() {
            format!("Release {}", info.tag)
        } else {
            format!("Update {}", info.base)
        };
        en_lines.push(format!("- {fallback}"));
    }
    let en_section = format!("### What's New\n\n{}", en_lines.join("\n"));

    let uk_lines = compact_note_lines(notes, UK, NoteFormat::GitHub)?;
    let uk_section = if !uk_lines.is_empty() && uk_lines != en_lines {
        format!(
            "<details>\n<summary>Українською</summary>\n\n{}\n\n</details>",
            uk_lines.join("\n")
        )
    } else {
        String::new()
    };

    let apk_guide = [
        "<details>",
        "<summary>Which APK to install?</summary>",
        "",
        "| Build | Architecture | Android | Notes |",
        "| --- | --- | --- | --- |",
        "| `plugins-arm64` | 64-bit (recommended) | 8.0+ | Includes plugin engine |",
        "| `plugins-armeabi-v7a` | 32-bit | 8.0+ | Includes plugin engine |",
        "| `arm64` | 64-bit | 7.0+ | Lightweight, no plugins |",
        "| `armeabi-v7a` | 32-bit | 7.0+ | Lightweight, no plugins |",
        "",
        "</details>",
    ]
    .join("\n");

    let donate_links = donate_links();
    let mut footer_lines = vec![
        format!("**Thanks to:** {}", extract_credits(notes).join(", ")),
        format!("**Support:** {donate_links}"),
    ];
    if let Some(url) = info.diff_url() {
        footer_lines.push(format!("**Full Changelog:** {url}"));
    }
    let footer_block = format!("---\n\n{}", footer_lines.join("  \n"));

    Ok(format!(
        "{}\n",
        blocks(&[
            &banner,
            &links_bar,
            &en_section,
            &uk_section,
            &apk_guide,
            &footer_block
        ])
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn markup_preserves_utf16_offsets_across_lines() {
        let rendered = markup(["🚀 **new**\n", " [link](tg://test) "]);
        assert_eq!(rendered.text, "🚀 new\nlink");
        let offsets: Vec<_> = rendered
            .spans
            .iter()
            .map(|s| (s.offset, s.length))
            .collect();
        assert_eq!(offsets, [(3, 3), (7, 4)]);
    }

    #[test]
    fn rich_release_keeps_both_files_and_update_sections() {
        let info = Info {
            base: "13.4.6".into(),
            label: "release 2".into(),
            beta: false,
            repo: "entinyGram/android".into(),
            tag: String::new(),
            prev_tag: String::new(),
        };
        let mut notes = Sections::default();
        notes.0[UK][0].push("Фото з архіву.".into());
        notes.0[EN][0].push("Photos from the archive.".into());
        let files = rich_apks(&[
            "app-arm64-test.apk".into(),
            "app-armeabi-v7a-test.apk".into(),
        ]);
        let main = rich_main(&info, &notes, &files, "", true).unwrap();
        assert!(main.starts_with("![](tg://photo?id=cover)"));
        assert!(main.contains("що нового"));
        assert!(main.contains("what's new"));
        let ci = rich_ci(&info, &rich_sections(&notes, EN, false).unwrap(), &files).unwrap();
        for text in [main, ci] {
            assert!(text.contains("tg://document?id=apk0"));
            assert!(text.contains("tg://document?id=apk1"));
            assert!(text.contains("<footer>#release"));
            assert!(length(&text) <= RICH_LIMIT);
        }
    }

    #[test]
    fn main_post_renders_compact_exteragram_layout_and_extracts_credits() {
        let info = Info {
            base: "13.4.6".into(),
            label: "release 1".into(),
            beta: false,
            repo: "entinyGram/android".into(),
            tag: "v13.4.6-1".into(),
            prev_tag: "v13.4.0-1".into(),
        };
        let mut notes = Sections::default();
        notes.0[UK][0] = vec![
            "[Forward Pro](tg://entinySettings/forward-pro) отримав нове поле. - *inspired by Forward Pro+ (@fox77e)*".into(),
        ];
        notes.0[UK][1] = vec!["Виправлено жест «Назад».".into()];
        notes.0[EN][0] = vec![
            "Forward Pro editor grows with text. - *inspired by Forward Pro+ (@fox77e)*".into(),
        ];
        notes.0[EN][1] = vec!["Fixed Back gesture.".into()];

        let post = main_post(&info, &notes, "https://t.me/entinyGramCI/42", "", "").unwrap();
        assert!(post.reply.is_none());
        assert!(post.first.text.starts_with("📡 entinyGram 13.4.6 · release 1\n\n• Download · GitHub\n• Website · Full diff\n• Support ("));
        assert!(post.first.text.contains(
            "🇺🇦 UK:\n– Forward Pro отримав нове поле.\nВиправлено:\n– Виправлено жест «Назад»."
        ));
        assert!(post.first.text.contains(
            "🇺🇸 EN:\n– Forward Pro editor grows with text.\nFixed:\n– Fixed Back gesture."
        ));
        assert!(
            post.first
                .text
                .contains("Thanks to: inugram, Forward Pro+ (@fox77e)")
        );
        assert!(!post.first.text.contains("inspired by"));
        assert!(
            post.first
                .spans
                .iter()
                .any(|s| s.style == Style::Link("tg://entinySettings/forward-pro".into()))
        );
        assert!(
            post.first
                .spans
                .iter()
                .any(|s| s.style == Style::Link("https://entinygram.exp.dog/changelog".into()))
        );
        assert!(post.first.spans.iter().any(|s| s.style == Style::Quote));
    }

    #[test]
    fn github_release_renders_banner_clean_notes_uk_details_and_credits() {
        let info = Info {
            base: "13.4.6".into(),
            label: "release 1".into(),
            beta: false,
            repo: "entinyGram/android".into(),
            tag: "v13.4.6-release.1".into(),
            prev_tag: "v13.4.0-release.1".into(),
        };
        let mut notes = Sections::default();
        notes.0[UK][0] = vec![
            "[Forward Pro](tg://entinySettings/forward-pro) повернувся. - *inspired by Forward Pro+ (@fox77e)*".into(),
        ];
        notes.0[EN][0] = vec![
            "Forward Pro returns with chat categories. - *inspired by Forward Pro+ (@fox77e)*"
                .into(),
        ];

        let md = github_release(&info, &notes).unwrap();
        assert!(md.contains(
            "https://raw.githubusercontent.com/entinyGram/android/main/assets/banner.svg"
        ));
        assert!(md.contains("### What's New\n\n- Forward Pro returns with chat categories."));
        assert!(md.contains("<summary>Українською</summary>\n\n- Forward Pro повернувся."));
        assert!(!md.contains("tg://entinySettings"));
        assert!(!md.contains("inspired by"));
        assert!(md.contains("<summary>Which APK to install?</summary>"));
        assert!(md.contains("**Thanks to:** inugram, Forward Pro+ (@fox77e)"));
        assert!(md.contains("**Support:** [monobank]"));
        assert!(md.contains("**Full Changelog:** https://github.com/entinyGram/android/compare/v13.4.0-release.1...v13.4.6-release.1"));
    }
}
