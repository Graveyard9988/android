use crate::{
    Result,
    post::{self, Apk, EN, Info, MainPost, Rich, Style},
    release::{GROUPS, LANGS, Sections},
    repo::warn,
};
use grammers_client::{
    Client, SenderPool,
    media::InputMedia,
    message::{InputMessage, InputRichMessage},
    session::{Session, SessionData, storages::MemorySession, types::PeerRef},
    tl,
};
use serde_json::{Value, json};
use std::{
    env, fs,
    io::Write,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::Arc,
};

const APK_MIME: &str = "application/vnd.android.package-archive";
const SESSION_PREFIX: &str = "entiny1";

struct Release {
    out: PathBuf,
    info: Info,
    notes: Sections,
    commits: Vec<String>,
    files: Vec<String>,
    ci_only: bool,
    rich: bool,
    extra: String,
    cover: String,
    cover_file: Option<PathBuf>,
    ci_channel: String,
    main_channel: String,
}

fn setting(name: &str) -> Option<String> {
    env::var(name).ok().filter(|value| !value.is_empty())
}

fn text(value: &Value, key: &str) -> Result<String> {
    Ok(value[key]
        .as_str()
        .ok_or_else(|| format!("build-info.json has no {key}"))?
        .to_owned())
}

fn strings(value: &Value) -> Vec<String> {
    value
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| item.as_str().map(str::to_owned))
        .collect()
}

fn read_json(out: &Path, name: &str) -> Result<Value> {
    let path = out.join(name);
    let raw = fs::read_to_string(&path)
        .map_err(|error| format!("cannot read {}: {error}", path.display()))?;
    Ok(serde_json::from_str(&raw)?)
}

fn apk_files(out: &Path, build: &Value) -> Result<Vec<String>> {
    fn file(value: &Value) -> Option<&str> {
        value["file"].as_str()
    }
    // entiny: display order, the plugin builds go first
    let files = [
        file(&build["pluginsApk"]),
        file(&build["pluginsArm7Apk"]),
        file(&build["apkFiles"][0]),
        file(&build["apkFiles"][1]),
    ]
    .into_iter()
    .flatten()
    .collect::<Vec<_>>();
    if files.is_empty() {
        return Err("build-info.json lists no apk".into());
    }
    let listed = build["apkFiles"].as_array().into_iter().flatten();
    for name in listed.filter_map(file).chain(files.iter().copied()) {
        if !out.join(name).is_file() {
            return Err(format!("missing apk {name}").into());
        }
    }
    Ok(files.into_iter().map(str::to_owned).collect())
}

fn load(args: &[String]) -> Result<Release> {
    let out = PathBuf::from(
        args.iter()
            .find(|arg| !arg.starts_with("--"))
            .map_or("out", String::as_str),
    );
    let build = read_json(&out, "build-info.json")?;
    let written = read_json(&out, "release-notes.json")?;
    let mut notes = Sections::default();
    for (lang, name) in LANGS.iter().enumerate() {
        for (group, key) in GROUPS.iter().enumerate() {
            notes.0[lang][group] = strings(&written[name][key]);
        }
    }
    let files = apk_files(&out, &build)?;
    let ci_only = args.iter().any(|arg| arg == "--ci-only");
    let beta = text(&build, "track")? == "beta";
    let cover = if ci_only || beta {
        String::new()
    } else {
        setting("RELEASE_COVER_URL").map_or(String::new(), |url| url.trim().to_owned())
    };
    let rich = env::var("RICH_POST").is_ok_and(|value| value == "1");
    let base = text(&build, "base")?;
    let cover_file = (rich
        && !ci_only
        && !beta
        && cover.is_empty()
        && base.chars().all(|c| c.is_ascii_digit() || c == '.'))
    .then(|| PathBuf::from(format!("assets/releases/{base}.png")))
    .filter(|path| path.is_file());
    let channel = |value: String| value.trim_start_matches('@').to_owned();
    Ok(Release {
        info: Info {
            base,
            label: text(&build, "label")?,
            beta,
            repo: text(&build, "repo")?,
            tag: setting("RELEASE_TAG").unwrap_or_default(),
            prev_tag: setting("PREV_RELEASE_TAG").unwrap_or_default(),
        },
        commits: strings(&written["commits"]),
        notes,
        files,
        ci_only,
        rich,
        cover_file,
        extra: setting("RELEASE_EXTRA").map_or(String::new(), |extra| extra.trim().to_owned()),
        cover,
        ci_channel: channel(
            setting("TELEGRAM_CI_CHANNEL")
                .or_else(|| setting("TELEGRAM_CHANNEL"))
                .unwrap_or_else(|| "entinyGramCI".into()),
        ),
        main_channel: channel(
            setting("TELEGRAM_MAIN_CHANNEL").unwrap_or_else(|| "entinyGram".into()),
        ),
        out,
    })
}

impl Release {
    fn written(&self) -> bool {
        self.notes.count(EN) > 0
    }

    fn caption(&self) -> Result<Rich> {
        // entiny: beta shows the commit list, release the written notes
        let mut lines = if self.info.beta || !self.written() {
            self.commits.iter().map(|c| format!("– {c}")).collect()
        } else {
            post::note_lines(&self.notes, EN, false)?
        };
        if lines.is_empty() {
            lines = vec![format!("Update {}", self.info.base)];
        }
        post::caption(&self.info, &lines)
    }

    fn download(&self, id: i32) -> String {
        format!("https://t.me/{}/{id}", self.ci_channel)
    }

    fn main_post(&self, id: i32) -> Result<MainPost> {
        post::main_post(
            &self.info,
            &self.notes,
            &self.download(id),
            &self.extra,
            &self.cover,
        )
    }

    fn rich_ci(&self, apks: &[Apk]) -> Result<String> {
        let sections = if !self.info.beta && self.written() {
            post::rich_sections(&self.notes, EN, false)?
        } else {
            post::commit_section(&self.info, &self.commits)
        };
        post::rich_ci(&self.info, &sections, apks)
    }

    fn rich_main(&self, apks: &[Apk]) -> Result<String> {
        post::rich_main(
            &self.info,
            &self.notes,
            apks,
            &self.extra,
            self.cover_file.is_some() || !self.cover.is_empty(),
        )
    }

    fn preview(&self) -> Result<Value> {
        let apks = post::rich_apks(&self.files);
        Ok(json!({
            "caption": self.caption()?.json(),
            "main": self.main_post(1)?.json(),
            "richCi": self.rich_ci(&apks)?,
            "richMain": self.rich_main(&apks)?,
        }))
    }

    fn ci_only(&self) -> bool {
        self.ci_only || self.info.beta
    }

    fn stops_at_ci(&self) -> bool {
        let stop = self.ci_only();
        if stop {
            println!("CI channel only: skipping the main channel post.");
        }
        stop
    }
}

fn check_cover(url: &str) -> Result<()> {
    let host = url
        .strip_prefix("https://")
        .and_then(|rest| rest.split(['/', '?', '#']).next());
    if !url.is_empty() && !host.is_some_and(|host| !host.is_empty() && !host.contains('@')) {
        return Err("RELEASE_COVER_URL must be a public HTTPS image URL".into());
    }
    Ok(())
}

fn parse_session(saved: &str) -> Option<(i32, [u8; 256])> {
    let mut parts = saved.trim().split(':');
    if parts.next()? != SESSION_PREFIX {
        return None;
    }
    let dc = parts.next()?.parse().ok()?;
    let digits = parts.next()?;
    if digits.len() != 512 || !digits.is_ascii() {
        return None;
    }
    let mut key = [0; 256];
    for (index, byte) in key.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&digits[index * 2..index * 2 + 2], 16).ok()?;
    }
    Some((dc, key))
}

fn restore_session(saved: Option<&str>) -> MemorySession {
    let mut data = SessionData::default();
    if let Some(saved) = saved {
        if let Some((dc, key)) = parse_session(saved)
            && let Some(option) = data.dc_options.get_mut(&dc)
        {
            data.home_dc = dc;
            option.auth_key = Some(key);
        } else {
            warn("MTPROTO_SESSION is not in the expected format, signing in again");
        }
    }
    MemorySession::from(data)
}

fn export_session(session: &MemorySession) -> Result<Option<String>> {
    let dc = session.home_dc_id()?;
    Ok(session
        .dc_option(dc)?
        .and_then(|option| option.auth_key)
        .map(|key| format!("{SESSION_PREFIX}:{dc}:{}", crate::repo::hex(&key))))
}

fn persist_session(session: &str) -> Result<()> {
    let (Some(token), Some(repository)) = (setting("GH_VARS_TOKEN"), setting("GITHUB_REPOSITORY"))
    else {
        warn("GH_VARS_TOKEN or GITHUB_REPOSITORY missing, skipping session persist");
        return Ok(());
    };
    let mut child = Command::new("gh")
        .args(["secret", "set", "MTPROTO_SESSION", "-R", &repository])
        .env("GH_TOKEN", token)
        .stdin(Stdio::piped())
        .spawn()?;
    child
        .stdin
        .take()
        .ok_or("gh has no stdin")?
        .write_all(session.as_bytes())?;
    let status = child.wait()?;
    if !status.success() {
        return Err(format!("gh exited with {status}").into());
    }
    Ok(())
}

fn entities(spans: Vec<post::Span>) -> Vec<tl::enums::MessageEntity> {
    spans
        .into_iter()
        .map(|span| {
            let offset = span.offset as i32;
            let length = span.length as i32;
            match span.style {
                Style::Bold => tl::types::MessageEntityBold { offset, length }.into(),
                Style::Italic => tl::types::MessageEntityItalic { offset, length }.into(),
                Style::Quote => tl::types::MessageEntityBlockquote {
                    collapsed: true,
                    offset,
                    length,
                }
                .into(),
                Style::Link(url) => tl::types::MessageEntityTextUrl {
                    offset,
                    length,
                    url,
                }
                .into(),
            }
        })
        .collect()
}

fn formatted(rich: Rich) -> InputMessage {
    InputMessage::new()
        .text(rich.text)
        .fmt_entities(entities(rich.spans))
}

struct Sender<'a> {
    client: Client,
    release: &'a Release,
}

impl Sender<'_> {
    async fn channel(&self, name: &str) -> Result<PeerRef> {
        let peer = self
            .client
            .resolve_username(name)
            .await?
            .ok_or_else(|| format!("channel {name} not found"))?;
        peer.to_ref()
            .await
            .map_err(|error| error.to_string())?
            .ok_or_else(|| format!("channel {name} is not accessible").into())
    }

    async fn apk(&self, file: &str) -> Result<tl::enums::InputMedia> {
        println!("uploading {file}");
        let uploaded = self.client.upload_file(self.release.out.join(file)).await?;
        Ok(tl::types::InputMediaUploadedDocument {
            nosound_video: false,
            force_file: true,
            spoiler: false,
            file: uploaded.raw,
            thumb: None,
            mime_type: APK_MIME.into(),
            attributes: vec![
                tl::types::DocumentAttributeFilename {
                    file_name: file.into(),
                }
                .into(),
            ],
            stickers: None,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
        }
        .into())
    }

    async fn store(
        &self,
        peer: PeerRef,
        media: tl::enums::InputMedia,
    ) -> Result<tl::enums::MessageMedia> {
        Ok(self
            .client
            .invoke(&tl::functions::messages::UploadMedia {
                business_connection_id: None,
                peer: peer.into(),
                media,
            })
            .await?)
    }

    async fn attachments(
        &self,
        peer: PeerRef,
        apks: &[Apk],
    ) -> Result<Vec<tl::enums::InputRichFile>> {
        let mut files = Vec::with_capacity(apks.len());
        for apk in apks {
            let media = self.apk(&apk.file).await?;
            let tl::enums::MessageMedia::Document(stored) = self.store(peer, media).await? else {
                return Err(format!("telegram did not store {} as a document", apk.file).into());
            };
            let Some(tl::enums::Document::Document(document)) = stored.document else {
                return Err(format!("telegram returned no document for {}", apk.file).into());
            };
            files.push(
                tl::types::InputRichFileDocument {
                    id: apk.id.clone(),
                    document: tl::types::InputDocument {
                        id: document.id,
                        access_hash: document.access_hash,
                        file_reference: document.file_reference,
                    }
                    .into(),
                }
                .into(),
            );
        }
        Ok(files)
    }

    async fn cover(&self, peer: PeerRef) -> Result<tl::enums::InputRichFile> {
        let media = if let Some(path) = &self.release.cover_file {
            tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: self.client.upload_file(path).await?.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            }
            .into()
        } else {
            tl::types::InputMediaPhotoExternal {
                spoiler: false,
                url: self.release.cover.clone(),
                ttl_seconds: None,
            }
            .into()
        };
        let tl::enums::MessageMedia::Photo(stored) = self.store(peer, media).await? else {
            return Err("telegram did not store the cover as a photo".into());
        };
        let Some(tl::enums::Photo::Photo(photo)) = stored.photo else {
            return Err("telegram returned no photo for the cover".into());
        };
        Ok(tl::types::InputRichFilePhoto {
            id: "cover".into(),
            photo: tl::types::InputPhoto {
                id: photo.id,
                access_hash: photo.access_hash,
                file_reference: photo.file_reference,
            }
            .into(),
        }
        .into())
    }

    async fn send_markdown(
        &self,
        peer: PeerRef,
        markdown: String,
        files: Vec<tl::enums::InputRichFile>,
    ) -> Result<()> {
        let rich = InputRichMessage {
            raw: tl::types::InputRichMessageMarkdown {
                rtl: false,
                noautolink: false,
                markdown,
                files: Some(files),
            }
            .into(),
        };
        self.client
            .send_message(peer, InputMessage::new().rich_message(rich))
            .await?;
        Ok(())
    }

    async fn publish_rich(&self) -> Result<()> {
        let release = self.release;
        let apks = post::rich_apks(&release.files);
        let ci = self.channel(&release.ci_channel).await?;
        let files = self.attachments(ci, &apks).await?;
        let mut main_files = if release.ci_only() {
            Vec::new()
        } else {
            files.clone()
        };
        self.send_markdown(ci, release.rich_ci(&apks)?, files)
            .await?;
        if release.stops_at_ci() {
            return Ok(());
        }
        let main = self.channel(&release.main_channel).await?;
        if release.cover_file.is_some() || !release.cover.is_empty() {
            main_files.push(self.cover(main).await?);
        }
        self.send_markdown(main, release.rich_main(&apks)?, main_files)
            .await
    }

    async fn send_apks(&self, ci: PeerRef, caption: Rich) -> Result<i32> {
        let files = &self.release.files;
        if let [file] = files.as_slice() {
            let media = self.apk(file).await?;
            return Ok(self
                .client
                .send_message(ci, formatted(caption).media(media))
                .await?
                .id());
        }
        let mut album = Vec::with_capacity(files.len());
        for file in files {
            album.push(InputMedia::new().media(self.apk(file).await?));
        }
        // entiny: album captions render under their own file, so it goes on the last one
        if let Some(last) = album.pop() {
            album.push(
                last.caption(caption.text)
                    .fmt_entities(entities(caption.spans)),
            );
        }
        let sent = self.client.send_album(ci, album).await?;
        Ok(sent
            .first()
            .and_then(Option::as_ref)
            .map_or(0, |message| message.id()))
    }

    async fn publish_plain(&self) -> Result<()> {
        let release = self.release;
        let caption = release.caption()?;
        let ci = self.channel(&release.ci_channel).await?;
        let first = self.send_apks(ci, caption).await?;
        if release.stops_at_ci() {
            return Ok(());
        }
        if first == 0 {
            return Err("the ci channel message id is unknown, main post not sent".into());
        }
        let main = self.channel(&release.main_channel).await?;
        let MainPost { first, reply } = release.main_post(first)?;
        let has_cover = !release.cover.is_empty();
        let sent = self
            .client
            .send_message(
                main,
                formatted(first)
                    .link_preview(has_cover)
                    .invert_media(has_cover),
            )
            .await?;
        if let Some(reply) = reply {
            let message = formatted(reply)
                .link_preview(false)
                .reply_to(Some(sent.id()));
            self.client.send_message(main, message).await?;
        }
        Ok(())
    }
}

async fn publish(release: &Release) -> Result<()> {
    let api_id = setting("TELEGRAM_API_ID").and_then(|id| id.parse::<i32>().ok());
    let (Some(api_id), Some(api_hash), Some(token)) = (
        api_id,
        setting("TELEGRAM_API_HASH"),
        setting("TELEGRAM_BOT_TOKEN"),
    ) else {
        return Err("TELEGRAM_API_ID, TELEGRAM_API_HASH and TELEGRAM_BOT_TOKEN must be set".into());
    };
    let saved = setting("MTPROTO_SESSION");
    let session = Arc::new(restore_session(saved.as_deref()));
    let SenderPool {
        runner,
        updates: _,
        handle,
    } = SenderPool::new(Arc::clone(&session), api_id);
    let sender = Sender {
        client: Client::new(handle.clone()),
        release,
    };
    let running = tokio::spawn(runner.run());
    let result = async {
        if !sender.client.is_authorized().await? {
            sender.client.bot_sign_in(&token, &api_hash).await?;
        }
        if release.rich {
            sender.publish_rich().await
        } else {
            sender.publish_plain().await
        }
    }
    .await;
    match export_session(&session) {
        Ok(Some(exported)) if saved.as_deref() != Some(exported.as_str()) => {
            if let Err(error) = persist_session(&exported) {
                warn(&format!("failed to persist session: {error}"));
            }
        }
        Ok(_) => {}
        Err(error) => warn(&format!("failed to export session: {error}")),
    }
    handle.quit();
    running.await?;
    result
}

pub fn run(args: &[String]) -> Result<bool> {
    let release = load(args)?;
    check_cover(&release.cover)?;
    if args.iter().any(|arg| arg == "--dry-run") {
        println!("{}", serde_json::to_string_pretty(&release.preview()?)?);
        return Ok(true);
    }
    tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?
        .block_on(publish(&release))?;
    Ok(true)
}
