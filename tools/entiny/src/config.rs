pub const UPSTREAM_URL: &str = "https://github.com/TelegramMessenger/Telegram-Android";

pub const LSPLANT: &str = "TMessagesProj_App/jni/lsplant";
pub const WALLET: &str = "TMessagesProj/jni/wallet-engine";
const MEDIA: &str = "TMessagesProj_Modules/media";

// entiny: lsplant's test deps are private ssh repos, so these nested submodules are never fetched
pub const SKIPPED_SUBMODULES: &[&str] = &[
    "test/src/main/jni/external/lsparself",
    "test/src/main/jni/external/lsprism",
];

// entiny: patches of one submodule must stay adjacent, they are checked and applied as a group
pub const SUBMODULE_PATCHES: &[(&str, &str)] = &[
    (LSPLANT, "lsplant-c-abi"),
    (LSPLANT, "lsplant-unhook-backup-id"),
    (LSPLANT, "lsplant-hook-backup-race"),
    (WALLET, "wallet-engine-private-key"),
    (MEDIA, "media-auto-quality"),
    (MEDIA, "media-format-document-id"),
];

pub struct Crate {
    pub name: &'static str,
    pub version: &'static str,
    pub sha256: &'static str,
    pub patch: &'static str,
}

pub const ICON_PACK_URL: &str =
    "https://raw.githubusercontent.com/lezneve/entiny-icons/v1.4.0/icons.json";
pub const ICON_PACK_SHA256: &str =
    "3c5dfd3072cc7f8e315c92c1c26e39d4cb528e15944d10035abb9249736cf20f";
pub const ICON_PACK_CACHE: &str = ".cache/entiny-icons-1.4.0.json";

pub const VENDORED_CRATES: &[Crate] = &[Crate {
    name: "rquickjs-sys",
    version: "0.14.0",
    sha256: "cee271d0eeba64f0915b846cb7ae02e16faf3dfdffdca91731101d9d30fe3423",
    patch: "patches-native/rquickjs-sys-security.patch",
}];

pub struct Link {
    pub source: String,
    pub target: String,
    pub directory: bool,
    pub plugins_only: bool,
}

fn link(source: &str, target: &str) -> Link {
    Link {
        source: source.to_owned(),
        target: target.to_owned(),
        directory: false,
        plugins_only: false,
    }
}

fn dir(source: &str, target: &str) -> Link {
    Link {
        directory: true,
        ..link(source, target)
    }
}

fn plugins(entry: Link) -> Link {
    Link {
        plugins_only: true,
        ..entry
    }
}

fn res(source: &str, folder: &str) -> Link {
    link(
        &format!("src/res/{source}"),
        &format!("TMessagesProj/src/main/res/{folder}"),
    )
}

// entiny: a new locale needs strings_inu.xml, an entry here and localeFilters in TMessagesProj_App/build.gradle
const LOCALES: &[&str] = &["ru", "uk", "ja", "zh-rCN", "tr", "ar", "fa", "es", "it"];

pub fn fork_links() -> Vec<Link> {
    let mut links = vec![
        res("xml/provider_paths.xml", "xml"),
        dir("src/fork", "TMessagesProj/src/inu/kotlin/desu/inugram"),
        dir(
            "src/fork-app",
            "TMessagesProj_App/src/main/kotlin/desu/inugram",
        ),
        dir(
            "src/kotlin-osmdroid",
            "TMessagesProj/src/main/kotlin-osmdroid/desu/inugram/helpers/maps/osm",
        ),
        dir("src/core", "InuCore"),
        plugins(dir("src/native", "TMessagesProj_App/native")),
        // entiny: without the baseline profile the plugin bridge runs interpreted, 5-8x slower
        plugins(link(
            "src/profile/baseline-prof.txt",
            "TMessagesProj_App/src/main",
        )),
        dir(
            "src/vendor/google_material",
            "TMessagesProj/src/main/java/google_material",
        ),
        res("animator/*.xml", "animator"),
    ];
    for folder in ["values", "values-night-v31", "values-v34"] {
        links.push(res(&format!("{folder}/colors_inu_splash.xml"), folder));
    }
    links.extend([
        res("values-v31/*_inu_splash.xml", "values-v31"),
        res(
            "mipmap-anydpi-v26/inu_splash_concept_*.xml",
            "mipmap-anydpi-v26",
        ),
        res("values/strings_inu.xml", "values"),
        res("values/ids_inu.xml", "values"),
        res("values/styles_inu.xml", "values"),
    ]);
    for iso in LOCALES {
        links.push(res(
            &format!("values-{iso}/strings_inu.xml"),
            &format!("values-{iso}"),
        ));
    }
    links.extend([
        res("values-night/styles.xml", "values-night"),
        res("drawable/icplaceholder.jpg", "drawable"),
        res("drawable/sticker.webp", "drawable"),
        res("drawable-xxhdpi/*", "drawable-xxhdpi"),
        res("drawable/solar/*", "drawable"),
        res("drawable/*.xml", "drawable"),
        res("drawable-anydpi-v26/*.xml", "drawable-anydpi-v26"),
        dir(
            "src/res/assets/icon_packs",
            "TMessagesProj/src/main/assets/icon_packs",
        ),
        link(
            "src/res/assets/cast/default.png",
            "TMessagesProj/src/main/assets/cast",
        ),
        link("src/res/assets/*", "TMessagesProj/src/main/assets"),
        res("raw/*", "raw"),
        res("launcher/generated/drawable/*", "drawable"),
        res("launcher/generated/mipmap/*", "mipmap-anydpi-v26"),
        res("launcher/concepts/webp/*", "drawable-nodpi"),
        res("launcher/concepts/generated/mipmap/*", "mipmap-anydpi-v26"),
        res("launcher/legacy/*", "mipmap-anydpi-v21"),
        link(
            "src/res/launcher/generated/mipmap-debug/*",
            "TMessagesProj_App/src/debug/res/mipmap-anydpi-v26",
        ),
        link("src/google-services.json", "TMessagesProj"),
        link("src/google-services.json", "TMessagesProj_App"),
    ]);
    links
}

pub const AREAS: &[&str] = &[
    "chat",
    "media",
    "appearance",
    "dialogs",
    "profile",
    "accounts",
    "notifications",
    "settings",
    "network",
    "storage",
    "premium",
    "privacy",
    "archive",
    "calls",
    "build",
    "translation",
    "feed",
    "plugins",
    "diagnostics",
];

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Profile {
    Plugins,
    Pluginless,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum PatchRole {
    PluginHost,
    PluginContext,
}

fn patch_role(path: &str) -> Option<PatchRole> {
    match path {
        "feature/plugins.patch" | "plugins/plugins.patch" => Some(PatchRole::PluginHost),
        "entiny/currency-lens.patch"
        | "translation/currency-lens.patch"
        | "privacy/ghost-live-anonymous.patch"
        | "privacy/ghost-share-order.patch"
        | "chat/rich-forward.patch"
        | "media/rename-documents.patch"
        | "feed/custom-feed.patch" => Some(PatchRole::PluginContext),
        _ => None,
    }
}

impl Profile {
    pub const ALL: [Self; 2] = [Self::Plugins, Self::Pluginless];

    pub fn from_args(args: &[String]) -> crate::Result<Self> {
        let mut profile = None;
        for arg in args {
            let selected = match arg.as_str() {
                "--pluginless" | "--variant=pluginless" => Self::Pluginless,
                "--variant=plugins" => Self::Plugins,
                option if option.starts_with("--variant=") => {
                    return Err(format!("Unknown variant: {option}").into());
                }
                _ => continue,
            };
            if profile.is_some_and(|previous| previous != selected) {
                return Err("Conflicting build variants".into());
            }
            profile = Some(selected);
        }
        Ok(profile.unwrap_or(Self::Plugins))
    }

    pub fn name(self) -> &'static str {
        match self {
            Self::Plugins => "plugins",
            Self::Pluginless => "pluginless",
        }
    }

    pub fn checkout(self) -> &'static str {
        match self {
            Self::Plugins => "worktree",
            Self::Pluginless => "worktree-pluginless",
        }
    }

    pub fn includes(self, path: &str) -> bool {
        self == Self::Plugins || patch_role(path) != Some(PatchRole::PluginHost)
    }

    pub fn rewrites(self, path: &str) -> bool {
        self == Self::Pluginless && patch_role(path) == Some(PatchRole::PluginContext)
    }
}
