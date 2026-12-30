use crate::{
    Result,
    repo::{self, read},
};
use indexmap::{IndexMap, IndexSet};
use regex::Regex;
use std::{collections::HashSet, path::Path};

const SHARED_TERMS: &str = "
    InuAppIconAurora InuAppIconAvatar InuAppIconBlush InuAppIconLunar
    InuAppIconMono InuAppIconNothing InuAppIconRadar InuChatExportMb
    InuContactChangeLine InuDeletedMessageIdFormat InuDialogsFab InuLiquidGlass
    InuMapProviderGoogle InuMessageDesignForwardSender InuMsgDetailFps
    InuPillStack InuPillStackDcPingValue InuPillStackProxyPing InuPillStackRam InuPillStackRatePreview
    InuProfileId InuProfileIdModeBotApi InuProfileIdModeTelegram
    InuTranslateProviderGoogle InuTranslateProviderTelegram InuVersion";

const SAME_SPELLING: &[(&str, &str)] = &[
    (
        "es",
        "
        InuAiProviderTagChat InuAiRoleDefaultEditor InuAiRoles InuBetaPill
        InuChats InuClownAvatarEmoji InuCommunityDisplayModeInvisible InuContactFieldBio
        InuGhostPresenceModeNormal InuLocalNameWas InuMarketTagChat InuMd3PlayerInstrumental
        InuMsgDetailMono InuNo InuParanoiaCount InuPillStackProxy
        InuPillStackRateBase InuPluginsDevChip InuRootChats InuSystemFolderBots InuTextSpoilerModeSimple
        InuTypingSpoofChats InuVersionBetaSuffix",
    ),
    (
        "fil",
        "
        InuBetaPill InuMessageDesignStickerSender InuMsgDetailMono InuPillStackProxy
        InuVersionBetaSuffix",
    ),
    (
        "it",
        "
        InuAiProviderTagChat InuAiRoleDefaultEditor InuBetaPill InuChatExportMediaProgress
        InuChatExportSectionMedia InuClownAvatarEmoji InuClownAvatarEmojiClown InuContactFieldBio
        InuLayout InuLogs InuMarketTagMedia
        InuMarketTagPrivacy InuMsgDetailBitrate InuMsgDetailMono InuMsgDetailStereo
        InuMsgDetailVideoStandard InuNo InuPillStackProxy InuPillStackRateBase
        InuPluginAssetsCount_one InuPluginGrantSqlite InuPluginsDevChip InuRootPrivacy
        InuRoundAudioSourceStandard InuUnifiedPushGateway InuVersionBetaSuffix",
    ),
    ("ja", "InuAiChatTitle"),
    ("ru", "InuPluginsDevChip"),
    (
        "sw",
        "
        InuBetaPill InuCallInfoVideo InuMessageDesignStickerSender InuMsgDetailVideoStandard
        InuVersionBetaSuffix",
    ),
    (
        "tk",
        "
        InuAiTranscribeModel InuBetaPill InuChatExportSectionFormat
        InuMessageDesignStickerSender InuMsgDetailMono InuMsgDetailStereo InuTranslateLlmModel
        InuVersionBetaSuffix",
    ),
    (
        "tr",
        "
        InuAiTranscribeModel InuBetaPill InuClownAvatarEmoji
        InuFontScriptLatin InuGhostPresenceModeNormal InuMsgDetailMono InuMsgDetailStereo
        InuMsgDetailVideoStandard InuPillStackProxy InuTranslateLlmModel InuVersionBetaSuffix",
    ),
    ("uk", "InuAiChatTitle InuPluginsDevChip"),
    (
        "uz",
        "
        InuAiProviderTagChat InuAiTranscribeModel InuBetaPill InuChatExportSectionFormat
        InuCallInfoVideo InuMsgDetailChat InuMsgDetailMono InuMsgDetailStereo
        InuMsgDetailVideoStandard InuTranslateLlmModel InuVersionBetaSuffix",
    ),
    (
        "vi",
        "
        InuCallInfoVideo InuMessageDesignStickerSender InuMsgDetailVideoStandard",
    ),
    ("zh-rCN", "InuAiChatTitle"),
];

struct Strings {
    values: IndexMap<String, String>,
    brand: HashSet<String>,
    broken: bool,
}

struct Rules {
    string: Regex,
    opened: Regex,
    placeholder: Regex,
    position: Regex,
    plural: Regex,
}

impl Rules {
    fn new() -> Result<Self> {
        Ok(Self {
            string: Regex::new(r#"<string\s+name="([^"]+)"([^>]*)>([\s\S]*?)</string>"#)?,
            opened: Regex::new(r"<string[\s>]")?,
            placeholder: Regex::new(r"%(?:[0-9]+\$)?[sdf]")?,
            position: Regex::new(r"^%[0-9]+\$")?,
            plural: Regex::new(r"_(zero|one|two|few|many|other)$")?,
        })
    }

    fn parse(&self, path: &Path) -> Result<Strings> {
        let text = read(path)?;
        let mut values = IndexMap::new();
        let mut brand = HashSet::new();
        for found in self.string.captures_iter(&text) {
            values.insert(found[1].to_string(), found[3].to_string());
            if found[2].contains("translatable=\"false\"") {
                brand.insert(found[1].to_string());
            }
        }
        let opened = self.opened.find_iter(&text).count();
        let closed = text.matches("</string>").count();
        let broken = opened != closed || !text.contains("</resources>");
        Ok(Strings {
            values,
            brand,
            broken,
        })
    }

    fn placeholders(&self, value: &str) -> String {
        let mut found = self
            .placeholder
            .find_iter(value)
            .map(|m| self.position.replace(m.as_str(), "%").into_owned())
            .collect::<Vec<_>>();
        found.sort();
        found.join(" ")
    }

    fn stem<'a>(&self, key: &'a str) -> &'a str {
        self.plural.find(key).map_or(key, |m| &key[..m.start()])
    }
}

pub fn run(root: &Path, only: &[String]) -> Result<bool> {
    let rules = Rules::new()?;
    let res = root.join("src/res");
    let base = rules.parse(&res.join("values/strings_inu.xml"))?;
    let mut locales = IndexMap::new();
    for (name, kind) in repo::names(&res)? {
        let Some(iso) = name.strip_prefix("values-").filter(|iso| !iso.is_empty()) else {
            continue;
        };
        if !kind.is_dir() {
            continue;
        }
        if let Ok(strings) = rules.parse(&res.join(&name).join("strings_inu.xml")) {
            locales.insert(iso.to_string(), strings);
        }
    }
    let mut selected = locales
        .keys()
        .filter(|iso| only.is_empty() || only.contains(iso))
        .collect::<Vec<_>>();
    selected.sort();
    if selected.is_empty() {
        eprintln!("check-translations: no locales found");
        return Ok(false);
    }

    let keys = base
        .values
        .keys()
        .filter(|k| !base.brand.contains(*k))
        .collect::<Vec<_>>();
    let base_stems = keys.iter().map(|k| rules.stem(k)).collect::<HashSet<_>>();
    let shared = SHARED_TERMS.split_whitespace().collect::<HashSet<_>>();
    // entiny: a value no locale translates is a brand name or a code, not a missing translation
    let shared_everywhere = |key: &str| {
        locales.values().all(|l| {
            l.values
                .get(key)
                .is_none_or(|v| Some(v) == base.values.get(key))
        })
    };

    let mut problems = 0;
    for iso in &selected {
        let locale = &locales[iso.as_str()];
        let spelled = SAME_SPELLING
            .iter()
            .find(|(name, _)| name == iso)
            .map(|(_, keys)| keys.split_whitespace().collect::<HashSet<_>>())
            .unwrap_or_default();
        let mut lines = Vec::new();
        if locale.broken {
            lines.push("broken       unbalanced <string> tags or no </resources>".to_string());
        }
        let stems = locale
            .values
            .keys()
            .map(|k| rules.stem(k))
            .collect::<IndexSet<_>>();
        for key in &keys {
            let key = key.as_str();
            let plural = rules.plural.is_match(key);
            let Some(value) = locale.values.get(key) else {
                if !(plural && stems.contains(rules.stem(key))) {
                    lines.push(format!("missing      {key}"));
                }
                continue;
            };
            let english = &base.values[key];
            if value == english
                && !shared.contains(key)
                && !spelled.contains(key)
                && !shared_everywhere(key)
            {
                lines.push(format!("same as en   {key}"));
            }
            // entiny: plural forms other than `other` may spell the number out, so only `other` is compared
            if !plural || key.ends_with("_other") {
                let expected = rules.placeholders(english);
                let actual = rules.placeholders(value);
                if expected != actual {
                    lines.push(format!(
                        "placeholders {key}: \"{expected}\" in en, \"{actual}\" here"
                    ));
                }
            }
        }
        for key in locale.values.keys() {
            if !base.values.contains_key(key)
                && !(rules.plural.is_match(key) && base_stems.contains(rules.stem(key)))
            {
                lines.push(format!("extra        {key}"));
            }
        }
        problems += lines.len();
        match lines.len() {
            0 => println!("{iso}: ok"),
            n => println!("{iso}: {n} problem{}", if n == 1 { "" } else { "s" }),
        }
        for line in lines {
            println!("  {line}");
        }
    }
    println!(
        "\n{} locales, {} keys, {problems} problem{}",
        selected.len(),
        keys.len(),
        if problems == 1 { "" } else { "s" }
    );
    Ok(problems == 0)
}
