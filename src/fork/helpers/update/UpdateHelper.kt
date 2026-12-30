package desu.inugram.helpers.update

import android.os.Build
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.security.ParanoiaHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BetaUpdate
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.BuildVars
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.RichMessageLayout
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import java.io.File
import kotlin.math.max
import kotlin.math.min
import org.telegram.tlgen.*

object UpdateHelper {
    const val USERNAME = "entinyGramCI"
    private const val CHECK_INTERVAL_MS = 4L * 60 * 60 * 1000
    private const val INFLIGHT_TIMEOUT_MS = 60L * 1000
    private const val RESOLVE_BACKOFF_MS = 30L * 60 * 1000

    private val apkNames = mapOf(
        false to Regex("^entinygram(?:-beta)?-(arm64|armeabi-v7a)-(.+)-(\\d+)\\.apk$"),
        true to Regex("^entinygram(?:-beta)?-plugins-(arm64|armeabi-v7a)-(.+)-(\\d+)\\.apk$"),
    )

    private val deviceAbi: String by lazy {
        if ("arm64-v8a" in Build.SUPPORTED_64_BIT_ABIS) "arm64" else "armeabi-v7a"
    }

    @Volatile
    private var resolvedChannelId: Long? = null

    val packageInfo by lazy {
        ApplicationLoader.applicationContext.packageManager.getPackageInfo(
            ApplicationLoader.applicationContext.packageName, 0
        )
    }

    private val commitSuffix = Regex("-([0-9a-f]{7})$")

    @JvmStatic
    val stockVersionName by lazy {
        packageInfo.versionName?.replace(commitSuffix, "") ?: ""
    }

    @JvmStatic
    val commitSha: String? by lazy {
        commitSuffix.find(packageInfo.versionName ?: "")?.groupValues?.get(1)
    }

    fun getVersionInfoString(): String {
        // entiny: STOCK_VERSION_CODE is upstream Telegram's build number, not ours -- releases are tagged by packageInfo.versionCode
        val base = LocaleController.formatString(R.string.InuVersion, stockVersionName, packageInfo.versionCode)
        val withBeta = if (BuildVars.isBetaApp()) "$base ${LocaleController.getString(R.string.InuVersionBetaSuffix)}" else base
        val commitSuffix = commitSha?.let { " @$it" } ?: ""
        return "$withBeta$commitSuffix [${BuildConfig.INU_BUILD_TYPE}]"
    }

    @JvmStatic
    fun getFullVersionInfo(): String {
        if (ParanoiaHelper.isDisguised()) {
            val abis = Build.SUPPORTED_ABIS
            return "Telegram for Android v${stockVersionName} (${BuildConfig.STOCK_VERSION_CODE})\ndirect ${abis.getOrNull(0)} ${abis.getOrNull(1)}"
        }
        return "${getVersionInfoString()}\nBuilt on: ${BuildVars.BUILD_DATE}"
    }

    @Volatile
    private var inflight = false
    @Volatile
    private var inflightSince = 0L
    @Volatile
    private var lastResolveFailureMs = 0L
    private val queuedCallbacks = ArrayList<(CheckResult) -> Unit>()

    @Volatile var pendingBetaUpdate: BetaUpdate? = null
        private set

    @Volatile var pendingIsBeta: Boolean = false
        private set

    @Volatile
    private var pendingSourceMessage: TLRPC.Message? = null

    @Volatile
    private var downloadGeneration = 0L
    @Volatile var isPendingStart: Boolean = false
        private set

    @Volatile var downloadAccount: Int = UserConfig.selectedAccount
        private set

    @Volatile private var lastProgress: Float = 0f

    private const val SNOOZE_MS = 24L * 60 * 60 * 1000
    private val LABEL_RE = Regex("""entinyGram\s+\S+\s+·\s+(beta|release)\s+(\d+)""", RegexOption.IGNORE_CASE)

    val pendingLabel: String?
        get() = InuConfig.UPDATE_PENDING_LABEL.value.takeIf { it.isNotEmpty() }

    fun snooze(versionCode: Int) {
        InuConfig.UPDATE_SNOOZE_CODE.value = versionCode
        InuConfig.UPDATE_SNOOZE_UNTIL_MS.value = System.currentTimeMillis() + SNOOZE_MS
    }

    fun isSnoozed(versionCode: Int): Boolean =
        InuConfig.UPDATE_SNOOZE_CODE.value == versionCode && System.currentTimeMillis() < InuConfig.UPDATE_SNOOZE_UNTIL_MS.value

    @JvmStatic
    fun revealPendingUpdate() {
        // entiny: a stale pending entry for the installed version must never pop up
        val pendingVer = SharedConfig.pendingAppUpdate?.version?.toIntOrNull()
        if (pendingVer != null && pendingVer <= currentVersionCode()) {
            clearPending()
            return
        }
        NotificationCenter.getGlobalInstance()
            .postNotificationName(NotificationCenter.appUpdateAvailable, true)
    }

    fun checkForCustomUpdate(force: Boolean, whenDone: Runnable?) {
        if (!InuConfig.UPDATES_ENABLED.value) { whenDone?.run(); return }
        if (!force && System.currentTimeMillis() - InuConfig.UPDATE_LAST_CHECK_MS.value < CHECK_INTERVAL_MS) {
            whenDone?.run(); return
        }
        check { whenDone?.run() }
    }

    fun clearPending() {
        pendingBetaUpdate = null
        pendingIsBeta = false
        pendingSourceMessage = null
        isPendingStart = false
        lastProgress = 0f
        InuConfig.UPDATE_PENDING_LABEL.value = ""
        SharedConfig.pendingAppUpdate = null
        SharedConfig.saveConfig()
        NotificationCenter.getGlobalInstance()
            .postNotificationName(NotificationCenter.appUpdateAvailable, false)
    }

    @JvmStatic
    fun clearPendingIfInstalled() {
        val pending = SharedConfig.pendingAppUpdate ?: return
        val pendingVer = pending.version?.toIntOrNull() ?: 0
        if (pendingVer <= currentVersionCode()) clearPending()
    }

    private fun isInvalidPeer(peerId: Long?): Boolean = peerId == null || peerId == 0L || peerId == Long.MAX_VALUE

    fun startDownload(account: Int) {
        val update = SharedConfig.pendingAppUpdate ?: return
        val doc = update.document ?: return

        if (isPendingStart || isDownloading()) return
        downloadGeneration++
        val generation = downloadGeneration
        lastProgress = 0f
        downloadAccount = account
        isPendingStart = true
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)

        val cached = pendingSourceMessage
        if (cached != null) {
            beginLoad(account, doc, MessageObject(account, cached, false, false))
            return
        }

        val messageId = update.id
        if (messageId <= 0) {
            refreshPendingAndStart(account, generation)
            return
        }
        val mc = MessagesController.getInstance(account)
        mc.userNameResolver.resolve(USERNAME) { peerId ->
            AndroidUtilities.runOnUIThread {
                if (!isPendingStart || generation != downloadGeneration) return@runOnUIThread
                if (isInvalidPeer(peerId)) {
                    stopPendingStart()
                    return@runOnUIThread
                }
                resolvedChannelId = -peerId!!
                val req = TLMethod_channels_getMessages().apply {
                    channel = mc.getInputChannel(-peerId)
                    id.add(MessagesController.getInputMessage(messageId))
                }
                ConnectionsManager.getInstance(account).sendRequest(req) { resp, _ ->
                    AndroidUtilities.runOnUIThread {
                        if (!isPendingStart || generation != downloadGeneration) return@runOnUIThread
                        val msg = (resp as? TLGen_messages_Messages)?.messages
                            ?.firstOrNull { it.id == messageId }
                        if (msg != null && msg.rich_message?.part == true && extractApkInfo(msg) == null) {
                            loadRichMessage(account, messageId) { full ->
                                if (isPendingStart && generation == downloadGeneration) beginRefreshedLoad(account, doc, messageId, full ?: msg)
                            }
                        } else {
                            beginRefreshedLoad(account, doc, messageId, msg)
                        }
                    }
                }
            }
        }
    }

    private fun beginRefreshedLoad(account: Int, doc: TLRPC.Document, messageId: Int, msg: TLRPC.Message?) {
        if (SharedConfig.pendingAppUpdate?.document?.id != doc.id) {
            stopPendingStart()
            return
        }
        val freshDoc = msg?.let { extractApkInfo(it)?.document }
        if (freshDoc != null && freshDoc.id != doc.id) {
            stopPendingStart()
            check(manual = true, callback = null)
        } else if (msg == null || freshDoc == null) {
            beginLoad(account, doc, sourceMessageParent(messageId))
        } else {
            pendingSourceMessage = msg
            beginLoad(account, freshDoc, MessageObject(account, msg, false, false))
        }
    }

    fun cancelDownload() {
        if (isPendingStart) {
            isPendingStart = false
        } else {
            SharedConfig.pendingAppUpdate?.document?.let {
                FileLoader.getInstance(downloadAccount).cancelLoadFile(it)
            }
        }
        lastProgress = 0f
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)
    }

    private fun refreshPendingAndStart(account: Int, generation: Long) {
        check(manual = true) {
            AndroidUtilities.runOnUIThread {
                if (!isPendingStart || generation != downloadGeneration) return@runOnUIThread
                if ((SharedConfig.pendingAppUpdate?.id ?: 0) > 0) {
                    isPendingStart = false
                    startDownload(account)
                } else {
                    stopPendingStart()
                }
            }
        }
    }

    private fun sourceMessageParent(messageId: Int) =
        "sent_${resolvedChannelId ?: 0L}_${messageId}"

    private fun stopPendingStart() {
        isPendingStart = false
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)
    }

    private fun beginLoad(account: Int, document: TLRPC.Document, parent: Any) {
        isPendingStart = false
        FileLoader.getInstance(account).loadFile(document, parent, FileLoader.PRIORITY_NORMAL, 1)
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)
    }

    @JvmStatic
    fun onFileProgress(fileName: String, loadedSize: Long, totalSize: Long) {
        val doc = SharedConfig.pendingAppUpdate?.document ?: return
        if (FileLoader.getAttachFileName(doc) != fileName) return
        if (totalSize <= 0) return
        lastProgress = (loadedSize.toFloat() / totalSize).coerceIn(0f, 1f)
    }

    fun isDownloading(): Boolean {
        val doc = SharedConfig.pendingAppUpdate?.document ?: return false
        return FileLoader.getInstance(downloadAccount)
            .isLoadingFile(FileLoader.getAttachFileName(doc))
    }

    fun getDownloadProgress(): Float? {
        if (!isDownloading()) return null
        return lastProgress
    }

    fun getCompletedApkFile(): File? {
        val doc = SharedConfig.pendingAppUpdate?.document ?: return null
        if (isDownloading()) return null
        val file = FileLoader.getInstance(downloadAccount).getPathToAttach(doc, true)
        return file?.takeIf { it.isFile && it.length() > 0 && (doc.size <= 0 || it.length() == doc.size) }
    }

    fun check(callback: ((CheckResult) -> Unit)?) = check(manual = false, callback = callback)

    fun check(manual: Boolean, callback: ((CheckResult) -> Unit)?) {
        val account = UserConfig.selectedAccount
        if (!manual && !InuConfig.UPDATES_ENABLED.value) {
            callback?.invoke(CheckResult.Error("updates are disabled"))
            return
        }
        if (!UserConfig.getInstance(account).isClientActivated) {
            callback?.invoke(CheckResult.Error("Not logged in"))
            return
        }
        if (BuildConfig.INU_BUILD_TYPE == "debug") { callback?.invoke(CheckResult.UpToDate); return }
        val now = System.currentTimeMillis()
        // entiny: back off after a failed resolve so offline/censored networks don't retry per message
        if (!manual && now - lastResolveFailureMs in 0L until RESOLVE_BACKOFF_MS) {
            callback?.invoke(CheckResult.Error("resolve backoff"))
            return
        }
        val alreadyRunning = synchronized(queuedCallbacks) {
            if (inflight && now - inflightSince in 0L until INFLIGHT_TIMEOUT_MS) {
                if (callback != null) queuedCallbacks.add(callback)
                true
            } else {
                inflight = true
                inflightSince = now
                false
            }
        }
        if (alreadyRunning) return
        MessagesController.getInstance(account).userNameResolver.resolve(USERNAME) { peerId ->
            if (isInvalidPeer(peerId)) {
                lastResolveFailureMs = System.currentTimeMillis()
                finish(callback, CheckResult.Error("resolve failed"))
                return@resolve
            }
            lastResolveFailureMs = 0L
            resolvedChannelId = -peerId!!
            performSearch(account, peerId, callback)
        }
    }

    data class VariantApk(val message: TLRPC.Message, val document: TLRPC.Document)

    fun findOtherVariant(account: Int, callback: (VariantApk?) -> Unit) {
        if (BuildConfig.INU_EXTERNAL_ENGINES || BuildConfig.INU_BUILD_TYPE == "debug" || !UserConfig.getInstance(account).isClientActivated) {
            callback(null)
            return
        }
        val plugins = BuildConfig.INU_PLUGINLESS
        val abi = deviceAbi
        MessagesController.getInstance(account).userNameResolver.resolve(USERNAME) { peerId ->
            AndroidUtilities.runOnUIThread {
                if (peerId == null || peerId >= 0L) {
                    callback(null)
                    return@runOnUIThread
                }
                resolvedChannelId = -peerId
                searchByTag(account, peerId, "#release", plugins = plugins, abi = abi) { releases, _ ->
                    val finish: (List<TLRPC.Message>) -> Unit = { messages ->
                        val best = messages.mapNotNull { message ->
                            extractApkInfo(message, plugins, abi)?.let { message to it }
                        }.maxByOrNull { it.second.verCode }
                        callback(best?.takeIf { it.second.verCode >= currentVersionCode() }
                            ?.let { VariantApk(it.first, it.second.document) })
                    }
                    if (InuConfig.UPDATES_INCLUDE_BETA.value || BuildVars.isBetaApp()) {
                        searchByTag(account, peerId, "#prerelease", plugins = plugins, abi = abi) { betas, _ ->
                            finish(releases + betas)
                        }
                    } else {
                        finish(releases)
                    }
                }
            }
        }
    }

    private fun performSearch(account: Int, peerId: Long, callback: ((CheckResult) -> Unit)?) {
        searchByTag(account, peerId, "#release") { releaseMessages, err ->
            if (err != null) {
                finish(callback, CheckResult.Error(err))
                return@searchByTag
            }
            if (!InuConfig.UPDATES_INCLUDE_BETA.value) {
                resolveBestUpdate(releaseMessages, callback)
                return@searchByTag
            }
            searchByTag(account, peerId, "#prerelease") { betaMessages, betaErr ->
                if (betaErr != null) {
                    finish(callback, CheckResult.Error(betaErr))
                    return@searchByTag
                }
                resolveBestUpdate(releaseMessages + betaMessages, callback)
            }
        }
    }

    private data class AlbumCaption(
        val groupedId: Long,
        val message: String,
        val entities: ArrayList<TLRPC.MessageEntity>,
    )

    @Volatile
    private var lastAlbumCaption: AlbumCaption? = null

    @Volatile
    private var lastAlbumApkMsg: TLRPC.Message? = null

    private fun searchByTag(
        account: Int,
        peerId: Long,
        tag: String,
        plugins: Boolean = !BuildConfig.INU_PLUGINLESS && !BuildConfig.INU_EXTERNAL_ENGINES,
        abi: String = deviceAbi,
        callback: (List<TLRPC.Message>, String?) -> Unit,
    ) {
        val mc = MessagesController.getInstance(account)
        val req = TLMethod_messages_search().apply {
            peer = mc.getInputPeer(peerId)
            q = tag
            filter = TLGen_MessagesFilter_inputMessagesFilterEmpty()
            limit = 10
        }
        val done: (List<TLRPC.Message>) -> Unit = { found -> expandRichParts(account, found) { callback(it, null) } }
        ConnectionsManager.getInstance(account).sendRequest(req) { resp, err ->
            AndroidUtilities.runOnUIThread {
                if (err != null || resp !is TLGen_messages_Messages) {
                    callback(emptyList(), err?.text ?: "no response")
                    return@runOnUIThread
                }
                val messages = resp.messages.filter { it.rich_message != null || it.media is TLRPC.TL_messageMediaDocument }
                // entiny: in multi-APK albums only one file holds the caption; fetch sibling files (-3..3) so pluginless/plugins both match
                val albumHeads = messages.filter { it.grouped_id != 0L && extractApkInfo(it, plugins, abi) == null }
                if (albumHeads.isEmpty() || peerId >= 0L) {
                    done(messages)
                    return@runOnUIThread
                }
                val siblingIds = ArrayList<Int>()
                for (head in albumHeads) {
                    for (delta in -3..3) {
                        if (delta != 0 && head.id + delta > 0) siblingIds.add(head.id + delta)
                    }
                }
                val chReq = TLMethod_channels_getMessages().apply {
                    channel = mc.getInputChannel(-peerId)
                    id.addAll(siblingIds.map { MessagesController.getInputMessage(it) })
                }
                ConnectionsManager.getInstance(account).sendRequest(chReq) { chResp, _ ->
                    AndroidUtilities.runOnUIThread {
                        val combined = ArrayList<TLRPC.Message>(messages)
                        val extra = (chResp as? TLGen_messages_Messages)?.messages.orEmpty()
                        for (sib in extra) {
                            if (sib.grouped_id == 0L) continue
                            val head = albumHeads.firstOrNull { it.grouped_id == sib.grouped_id } ?: continue
                            if (sib.message.isNullOrEmpty()) {
                                sib.message = head.message
                                sib.entities = cloneEntities(head.entities)
                            }
                            combined.add(sib)
                        }
                        done(combined)
                    }
                }
            }
        }
    }

    private fun expandRichParts(account: Int, messages: List<TLRPC.Message>, callback: (List<TLRPC.Message>) -> Unit) {
        val parts = messages.filter { it.rich_message?.part == true }
        if (parts.isEmpty()) {
            callback(messages)
            return
        }
        val loaded = HashMap<Int, TLRPC.Message>()
        var pending = parts.size
        for (part in parts) {
            loadRichMessage(account, part.id) { full ->
                if (full != null) loaded[part.id] = full
                if (--pending == 0) callback(messages.map { loaded[it.id] ?: it })
            }
        }
    }

    private fun loadRichMessage(account: Int, messageId: Int, callback: (TLRPC.Message?) -> Unit) {
        val channelId = resolvedChannelId
        if (channelId == null) {
            callback(null)
            return
        }
        val req = TLMethod_messages_getRichMessage().apply {
            peer = MessagesController.getInstance(account).getInputPeer(-channelId)
            id = messageId
        }
        ConnectionsManager.getInstance(account).sendRequest(req) { resp, _ ->
            AndroidUtilities.runOnUIThread {
                callback((resp as? TLGen_messages_Messages)?.messages?.firstOrNull { it.id == messageId })
            }
        }
    }

    private fun resolveBestUpdate(candidates: List<TLRPC.Message>, callback: ((CheckResult) -> Unit)?) {
        val match = candidates.mapNotNull { msg -> extractApkInfo(msg)?.let { msg to it } }
            .maxByOrNull { it.second.verCode }
        val currentVerCode = currentVersionCode()
        if (match == null || match.second.verCode <= currentVerCode) {
            clearPending()
            finish(callback, CheckResult.UpToDate)
            return
        }
        val (msg, info) = match
        val isBeta = isBetaPost(msg)
        val updateObj = applyUpdate(msg, info, currentVerCode, isBeta)
        withChangelog(msg, info, updateObj, isBeta) { finish(callback, CheckResult.Updated(updateObj)) }
    }

    @JvmOverloads
    @JvmStatic
    fun onNewMessage(msg: TLRPC.Message, account: Int = UserConfig.selectedAccount) {
        if (!InuConfig.UPDATES_ENABLED.value || BuildConfig.INU_BUILD_TYPE == "debug") return
        val channelId = resolvedChannelId ?: run { check(null); return }
        if (msg.peer_id?.channel_id != channelId) return
        if (msg.rich_message != null) {
            AndroidUtilities.runOnUIThread {
                if (msg.rich_message?.part == true) {
                    loadRichMessage(account, msg.id) { full -> if (full != null) handleLiveCandidate(full, postTags(full)) }
                } else {
                    handleLiveCandidate(msg, postTags(msg))
                }
            }
            return
        }
        var targetMsg = msg
        if (msg.grouped_id != 0L) {
            if (!msg.message.isNullOrEmpty()) {
                lastAlbumCaption = AlbumCaption(msg.grouped_id, msg.message, cloneEntities(msg.entities))
                val prevApk = lastAlbumApkMsg
                if (extractApkInfo(msg) == null && prevApk != null && prevApk.grouped_id == msg.grouped_id) {
                    prevApk.message = msg.message
                    prevApk.entities = cloneEntities(msg.entities)
                    targetMsg = prevApk
                }
            } else {
                if (extractApkInfo(msg) != null) lastAlbumApkMsg = msg
                val cached = lastAlbumCaption
                if (cached != null && cached.groupedId == msg.grouped_id) {
                    msg.message = cached.message
                    msg.entities = cloneEntities(cached.entities)
                }
            }
        }
        val text = targetMsg.message ?: return
        handleLiveCandidate(targetMsg, text, postToUi = true)
    }

    private fun handleLiveCandidate(msg: TLRPC.Message, tags: String, postToUi: Boolean = false) {
        val isBeta = tags.contains("#prerelease")
        if (isBeta) {
            if (!InuConfig.UPDATES_INCLUDE_BETA.value) return
        } else if (!tags.contains("#release")) {
            return
        }
        val info = extractApkInfo(msg) ?: return
        val currentVerCode = currentVersionCode()
        if (info.verCode <= currentVerCode) return
        if (postToUi) AndroidUtilities.runOnUIThread { publishLiveUpdate(msg, info, currentVerCode, isBeta) }
        else publishLiveUpdate(msg, info, currentVerCode, isBeta)
    }

    private fun publishLiveUpdate(msg: TLRPC.Message, info: ApkInfo, currentVerCode: Int, isBeta: Boolean) {
        val pendingCode = SharedConfig.pendingAppUpdate?.version?.toIntOrNull() ?: 0
        if (info.verCode < pendingCode && (!pendingIsBeta || InuConfig.UPDATES_INCLUDE_BETA.value)) return
        val updateObj = applyUpdate(msg, info, currentVerCode, isBeta)
        withChangelog(msg, info, updateObj, isBeta) {
            if (SharedConfig.pendingAppUpdate !== updateObj) return@withChangelog
            revealPendingUpdate()
            InuConfig.UPDATE_LAST_CHECK_MS.value = System.currentTimeMillis()
        }
    }

    private fun withChangelog(
        msg: TLRPC.Message,
        info: ApkInfo,
        updateObj: TLGen_help_AppUpdate_appUpdate,
        isBeta: Boolean,
        onDone: () -> Unit,
    ) {
        if (!isBeta && !hasOwnChangelog(msg, updateObj)) fetchChangelog(info, updateObj, onDone)
        else onDone()
    }

    private fun hasOwnChangelog(msg: TLRPC.Message, updateObj: TLGen_help_AppUpdate_appUpdate): Boolean =
        msg.rich_message != null && !updateObj.text.isNullOrEmpty()

    private fun isBetaPost(msg: TLRPC.Message): Boolean = postTags(msg).contains("#prerelease")

    private fun postTags(msg: TLRPC.Message): String {
        val rich = msg.rich_message ?: return msg.message ?: ""
        val footers = rich.blocks.filterIsInstance<TL_iv.pageBlockFooter>()
        return flatBlocks(if (footers.isNotEmpty()) footers else rich.blocks)
    }

    private fun applyUpdate(msg: TLRPC.Message, info: ApkInfo, currentVerCode: Int, isBeta: Boolean): TLGen_help_AppUpdate_appUpdate {
        val rich = msg.rich_message
        val labelSource = if (rich != null) flatBlocks(rich.blocks.filter { it !is TL_iv.pageBlockDetails }) else msg.message ?: ""
        InuConfig.UPDATE_PENDING_LABEL.value = LABEL_RE.find(labelSource)
            ?.let { "${it.groupValues[1].lowercase()} ${it.groupValues[2]}" }.orEmpty()
        val updateObj = TLGen_help_AppUpdate_appUpdate().apply {
            flags = flags or 2
            id = msg.id
            version = info.verCode.toString()
            text = msg.message ?: ""
            entities = cloneEntities(msg.entities)
            document = info.document
        }
        if (rich != null) {
            val (changelog, changelogEntities) = richChangelog(rich)
            updateObj.text = changelog
            updateObj.entities = changelogEntities
        }

        val blockquote = if (rich != null) null else updateObj.entities.firstOrNull { it is TLRPC.TL_messageEntityBlockquote }
        if (blockquote != null) {
            val start = blockquote.offset
            val end = blockquote.offset + blockquote.length
            val newEntities = arrayListOf<TLRPC.MessageEntity>()
            for (entity in updateObj.entities) {
                if (entity === blockquote) continue
                if (entity.offset + entity.length <= start) continue
                if (entity.offset >= end) continue
                val clippedStart = max(entity.offset, start)
                val clippedEnd = min(entity.offset + entity.length, end)
                entity.offset = clippedStart - start
                entity.length = clippedEnd - clippedStart
                newEntities.add(entity)
            }
            updateObj.text = updateObj.text.substring(start, end)
            updateObj.entities = newEntities
        }

        SharedConfig.pendingAppUpdate = updateObj
        SharedConfig.pendingAppUpdateBuildVersion = currentVerCode
        SharedConfig.saveConfig()
        pendingBetaUpdate = BetaUpdate(info.appVerName, info.verCode, updateObj.text)
        pendingIsBeta = isBeta
        pendingSourceMessage = msg
        return updateObj
    }

    private fun fetchChangelog(info: ApkInfo, updateObj: TLGen_help_AppUpdate_appUpdate, onDone: () -> Unit) {
        Utilities.globalQueue.postRunnable {
            val fetchedText = runCatching { ReleaseNotes.fetchForUpdate(info.appVerName, info.verCode) }.getOrNull()
            AndroidUtilities.runOnUIThread {
                if (SharedConfig.pendingAppUpdate === updateObj && !fetchedText.isNullOrEmpty()) {
                    updateObj.text = fetchedText
                    updateObj.entities = ArrayList()
                    SharedConfig.saveConfig()
                    pendingBetaUpdate = BetaUpdate(info.appVerName, info.verCode, updateObj.text)
                }
                onDone()
            }
        }
    }

    private fun richChangelog(rich: TLGen_RichMessage): Pair<String, ArrayList<TLRPC.MessageEntity>> {
        val inUk = LocaleController.getInstance().currentLocale?.language == "uk"
        val uk = "Що нового"
        val en = "What's new"
        val titles = if (inUk) listOf(uk, en) else listOf(en, uk)
        val details = rich.blocks.filterIsInstance<TL_iv.pageBlockDetails>()
        val block = titles.firstNotNullOfOrNull { title -> details.firstOrNull { flat(it.title).trim().equals(title, true) } }
            ?: return "" to ArrayList()
        val sections = ArrayList<Pair<String?, MutableList<String>>>()
        for (child in block.blocks) {
            if (isHeading(child)) {
                sections.add(flat(child.text).trim() to mutableListOf<String>())
                continue
            }
            val bullets = when (child) {
                is TL_iv.pageBlockList -> child.items.map { listItemText(it) }
                is TL_iv.pageBlockOrderedList -> child.items.map { orderedItemText(it) }
                else -> continue
            }
            val lines = bullets.map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (sections.isEmpty()) sections.add(null to mutableListOf<String>())
            sections.last().second.addAll(lines.map { "– $it" })
        }
        val kept = sections.filter { (title, lines) ->
            lines.isNotEmpty() && !(BuildConfig.INU_PLUGINLESS && (title.equals("Plugins", true) || title.equals("Плагіни", true)))
        }
        val showTitles = kept.any { (title, _) -> !title.isNullOrEmpty() && !title.equals("New", true) }
        val text = StringBuilder()
        val entities = ArrayList<TLRPC.MessageEntity>()
        for ((title, lines) in kept) {
            if (text.isNotEmpty()) text.append("\n\n")
            if (showTitles && !title.isNullOrEmpty()) {
                val start = text.length
                entities.add(TLRPC.TL_messageEntityBold().apply {
                    offset = start
                    length = title.length
                })
                text.append(title).append('\n')
            }
            text.append(lines.joinToString("\n"))
        }
        return text.toString() to entities
    }

    private fun isHeading(block: TL_iv.PageBlock): Boolean =
        block is TL_iv.pageBlockHeading1 || block is TL_iv.pageBlockHeading2 || block is TL_iv.pageBlockHeading3 ||
            block is TL_iv.pageBlockHeading4 || block is TL_iv.pageBlockHeading5 || block is TL_iv.pageBlockHeading6 ||
            block is TL_iv.pageBlockHeader || block is TL_iv.pageBlockSubheader

    private fun flatBlocks(blocks: List<TL_iv.PageBlock>?): String = blocks.orEmpty().joinToString("\n") { block ->
        when (block) {
            is TL_iv.pageBlockDetails -> flat(block.title) + "\n" + flatBlocks(block.blocks)
            is TL_iv.pageBlockList -> block.items.joinToString("\n") { listItemText(it) }
            is TL_iv.pageBlockOrderedList -> block.items.joinToString("\n") { orderedItemText(it) }
            else -> flat(block.text)
        }
    }.trim()

    private fun listItemText(item: TLGen_PageListItem?): String = when (item) {
        is TLGen_PageListItem_pageListItemText -> flat(item.text)
        is TLGen_PageListItem_pageListItemBlocks -> flatBlocks(item.blocks)
        else -> ""
    }

    private fun orderedItemText(item: TLGen_PageListOrderedItem?): String = when (item) {
        is TLGen_PageListOrderedItem_pageListOrderedItemText -> flat(item.text)
        is TLGen_PageListOrderedItem_pageListOrderedItemBlocks -> flatBlocks(item.blocks)
        else -> ""
    }

    private fun flat(text: TL_iv.RichText?): String =
        if (text == null) "" else runCatching { RichMessageLayout.getString(text) }.getOrDefault("")

    private fun cloneEntities(entities: ArrayList<TLRPC.MessageEntity>?): ArrayList<TLRPC.MessageEntity> {
        val out = ArrayList<TLRPC.MessageEntity>(entities?.size ?: 0)
        entities?.forEach { entity ->
            InuUtils.cloneTLObject(entity, TLRPC.MessageEntity::TLdeserialize)?.let(out::add)
        }
        return out
    }

    private fun finish(callback: ((CheckResult) -> Unit)?, result: CheckResult) {
        if (result is CheckResult.UpToDate || result is CheckResult.Updated) {
            InuConfig.UPDATE_LAST_CHECK_MS.value = System.currentTimeMillis()
        }
        val queued = synchronized(queuedCallbacks) {
            inflight = false
            if (queuedCallbacks.isEmpty()) null
            else ArrayList(queuedCallbacks).also { queuedCallbacks.clear() }
        }
        callback?.invoke(result)
        queued?.forEach { it.invoke(result) }
    }

    @Suppress("DEPRECATION")
    private fun currentVersionCode(): Int = packageInfo.versionCode

    private fun extractApkInfo(
        msg: TLRPC.Message,
        plugins: Boolean = !BuildConfig.INU_PLUGINLESS && !BuildConfig.INU_EXTERNAL_ENGINES,
        abi: String = deviceAbi,
    ): ApkInfo? {
        val apkName = apkNames.getValue(plugins)
        fun match(doc: TLRPC.Document): ApkInfo? {
            val filename = FileLoader.getDocumentFileName(doc) ?: return null
            val result = apkName.matchEntire(filename) ?: return null
            val (documentAbi, versionName, versionCode) = result.destructured
            if (documentAbi != abi) return null
            return ApkInfo(versionCode.toIntOrNull() ?: return null, versionName, doc)
        }

        msg.rich_message?.let { rich ->
            return rich.documents.orEmpty().firstNotNullOfOrNull { it?.let(::match) }
        }
        val media = msg.media as? TLRPC.TL_messageMediaDocument ?: return null
        return media.document?.let(::match)
    }

    sealed class CheckResult {
        object UpToDate : CheckResult()
        data class Updated(val update: TLGen_help_AppUpdate_appUpdate) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    private data class ApkInfo(
        val verCode: Int,
        val appVerName: String,
        val document: TLRPC.Document,
    )
}
