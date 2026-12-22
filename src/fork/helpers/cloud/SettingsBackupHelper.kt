package desu.inugram.helpers.cloud

import android.app.Dialog
import android.content.SharedPreferences
import android.widget.TextView
import desu.inugram.ConfigSanitizer
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ReleaseDefaultsFreeze
import desu.inugram.helpers.archive.ArchiveFiles
import desu.inugram.ui.settings.SettingsImportConfirmSheet
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildVars
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object SettingsBackupHelper {
    const val FORMAT_VERSION = 1
    const val FILENAME_SUFFIX = ".entiny-settings.json"

    fun handles(name: String) = name.endsWith(FILENAME_SUFFIX, true) || name.endsWith(SettingsArchive.SUFFIX, true)

    internal const val STOCK_PREF_NAME = "mainconfig"
    private val STOCK_KEY_TYPES: Map<String, InuConfig.PrefType> = mapOf(
        "direct_share" to InuConfig.PrefType.BOOL,
        "inappCamera" to InuConfig.PrefType.BOOL,
        "fons_size" to InuConfig.PrefType.INT,
        "bubbleRadius" to InuConfig.PrefType.INT,
        "iv_font_size" to InuConfig.PrefType.INT,
        "allowBigEmoji" to InuConfig.PrefType.BOOL,
        "streamMedia" to InuConfig.PrefType.BOOL,
        "saveStreamMedia" to InuConfig.PrefType.BOOL,
        "pauseMusicOnRecord" to InuConfig.PrefType.BOOL,
        "streamAllVideo" to InuConfig.PrefType.BOOL,
        "streamMkv" to InuConfig.PrefType.BOOL,
        "suggestStickers" to InuConfig.PrefType.INT,
        "sortContactsByName" to InuConfig.PrefType.BOOL,
        "sortFilesByName" to InuConfig.PrefType.BOOL,
        "loopStickers" to InuConfig.PrefType.BOOL,
        "disableVoiceAudioEffects" to InuConfig.PrefType.BOOL,
        "ChatSwipeAction" to InuConfig.PrefType.INT,
        "useThreeLinesLayout" to InuConfig.PrefType.BOOL,
        "archiveHidden" to InuConfig.PrefType.BOOL,
        "distanceSystemType" to InuConfig.PrefType.INT,
        "mapPreviewType" to InuConfig.PrefType.INT,
        "repeatMode" to InuConfig.PrefType.INT,
        "shuffleMusic" to InuConfig.PrefType.BOOL,
        "playOrderReversed" to InuConfig.PrefType.BOOL,
        "raise_to_speak" to InuConfig.PrefType.BOOL,
        // entiny: reset doNotTranslate keys because _changed permanently disables device-locale fallback
        "translate_button_restricted_languages" to InuConfig.PrefType.STRING_SET,
        "translate_button_restricted_languages_changed" to InuConfig.PrefType.BOOL,
        "translate_button_restricted_languages_version" to InuConfig.PrefType.INT,
    )

    private val STOCK_LEGACY_NAMES = mapOf(
        "direct_share" to "directShare",
        "fons_size" to "fontSize",
        "iv_font_size" to "ivFontSize",
        "ChatSwipeAction" to "chatSwipeAction",
        "raise_to_speak" to "raiseToSpeak",
    )
    private val STOCK_CANONICAL_NAMES = STOCK_LEGACY_NAMES.entries.associate { (key, legacy) -> legacy to key }

    internal val STOCK_KEYS: Set<String>
        get() = STOCK_KEY_TYPES.keys

    internal fun stockPrefs() =
        InuPrefs.of(STOCK_PREF_NAME)

    private fun typedKey(key: String, value: Any?): String = when (value) {
        is Long -> key + "_long"
        is Float -> key + "_float"
        else -> key
    }

    private fun stripTypeSuffix(key: String): Pair<String, String> = when {
        key.endsWith("_long") -> Pair(key.removeSuffix("_long"), "long")
        key.endsWith("_float") -> Pair(key.removeSuffix("_float"), "float")
        else -> Pair(key, "")
    }

    data class StricterArchiveLimits(
        val currentTtlDays: Int? = null,
        val incomingTtlDays: Int? = null,
        val currentQuotaGb: Int? = null,
        val incomingQuotaGb: Int? = null,
    ) {
        val hasTtl: Boolean get() = currentTtlDays != null && incomingTtlDays != null
        val hasQuota: Boolean get() = currentQuotaGb != null && incomingQuotaGb != null
    }

    data class ImportPlan(
        val inuPuts: Map<String, Any>,
        val inuRemovals: Set<String>,
        val stockPuts: Map<String, Any>,
        val stockRemovals: Set<String>,
        val changedCount: Int,
        val stricterArchive: StricterArchiveLimits?,
        val plugins: List<SettingsArchive.Plugin> = emptyList(),
    ) {
        fun withoutStricterArchive(): ImportPlan {
            val limits = stricterArchive ?: return this
            val drop = HashSet<String>(2)
            if (limits.hasTtl) drop.add(InuConfig.DELETED_MESSAGES_TTL.key)
            if (limits.hasQuota) drop.add(InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key)
            if (drop.isEmpty()) return this
            val removedChanges = drop.count { it in inuPuts }
            return copy(
                inuPuts = inuPuts - drop,
                inuRemovals = inuRemovals - drop,
                changedCount = (changedCount - removedChanges).coerceAtLeast(0),
                stricterArchive = null,
            )
        }
    }

    sealed class ParseResult {
        data object BadFormat : ParseResult()
        data class Ok(
            val mergePlan: ImportPlan,
            val replacePlan: ImportPlan,
            val plugins: List<SettingsArchive.Plugin> = emptyList(),
        ) : ParseResult() {
            val changedMerge: Int get() = mergePlan.changedCount
            val changedReplace: Int get() = replacePlan.changedCount
            val hasAnyChanges: Boolean get() = changedMerge > 0 || changedReplace > 0 || plugins.isNotEmpty()
        }
    }

    fun parse(json: String): ParseResult {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            FileLog.e("SettingsBackupHelper: parse failed", e)
            return ParseResult.BadFormat
        }
        val versionInt = when (val version = root.opt("version")) {
            is Int -> version
            is Long -> if (version in Int.MIN_VALUE..Int.MAX_VALUE) version.toInt() else -1
            else -> -1
        }
        if (versionInt != FORMAT_VERSION) return ParseResult.BadFormat

        val values = root.opt("values") as? JSONObject ?: return ParseResult.BadFormat
        val stockSub = if (root.has("stock") && !root.isNull("stock")) {
            val stockObj = root.opt("stock") as? JSONObject ?: return ParseResult.BadFormat
            if (stockObj.has(STOCK_PREF_NAME) && !stockObj.isNull(STOCK_PREF_NAME)) {
                stockObj.opt(STOCK_PREF_NAME) as? JSONObject ?: return ParseResult.BadFormat
            } else {
                null
            }
        } else {
            null
        }

        val byKey = HashMap<String, InuConfig.Item<*>>(InuConfig.items.size)
        for (item in InuConfig.items) {
            if (item.exportable) byKey[item.key] = item
        }
        val inuSnap = InuConfig.prefs.all.toMap()
        val stockSnap = stockPrefs().all.toMap()

        val validInu = LinkedHashMap<String, Any>()
        for (key in values.keys()) {
            val item = byKey[key] ?: continue
            val decoded = decodeTypedValue(item.prefType, values.opt(key))
            if (decoded == null || !isValidInuValue(key, decoded)) {
                FileLog.e("SettingsBackupHelper: skipping invalid value for $key")
                continue
            }
            validInu[key] = decoded
        }

        val validStock = LinkedHashMap<String, Any>()
        if (stockSub != null) {
            for (rawKey in stockSub.keys()) {
                val (name, typeSuffix) = stripTypeSuffix(rawKey)
                val key = STOCK_CANONICAL_NAMES[name] ?: name
                val expectedType = STOCK_KEY_TYPES[key] ?: continue
                if (name != key && key in validStock) continue
                val decoded = decodeTypedValue(expectedType, stockSub.opt(rawKey), typeSuffix)
                if (decoded == null) {
                    FileLog.e("SettingsBackupHelper: skipping invalid stock value for $rawKey")
                    continue
                }
                validStock[key] = decoded
            }
        }

        val diffInu = LinkedHashMap<String, Any>()
        for ((key, value) in validInu) {
            val item = byKey.getValue(key)
            if (inuEntryDiffers(item, value, inuSnap)) diffInu[key] = value
        }

        val diffStock = LinkedHashMap<String, Any>()
        for ((key, value) in validStock) {
            val expectedType = STOCK_KEY_TYPES.getValue(key)
            if (stockEntryDiffers(key, expectedType, value, stockSnap)) diffStock[key] = value
        }

        val mergePlan = ImportPlan(
            inuPuts = diffInu,
            inuRemovals = emptySet(),
            stockPuts = diffStock,
            stockRemovals = emptySet(),
            changedCount = diffInu.size + diffStock.size,
            stricterArchive = detectStricterArchive(diffInu, inuSnap),
        )

        val hasV2Defaults = root.optString("defaults_profile") == "v2"
        val releaseDefaults = if (hasV2Defaults) emptyMap() else ReleaseDefaultsFreeze.defaults
        val replaceInuPuts = LinkedHashMap(diffInu)
        for ((key, value) in releaseDefaults) {
            val item = byKey[key] ?: continue
            if (key !in validInu && inuEntryDiffers(item, value, inuSnap)) replaceInuPuts[key] = value
        }

        val replaceInuRemovals = LinkedHashSet<String>()
        var replaceInuRemovalChanges = 0
        for (key in inuSnap.keys) {
            val item = byKey[key] ?: continue
            if (key in validInu || key in releaseDefaults) continue
            replaceInuRemovals.add(key)
            if (inuRemovalChanges(item, inuSnap)) replaceInuRemovalChanges++
        }

        val replaceStockRemovals = LinkedHashSet<String>()
        for (key in stockSnap.keys) {
            if (key !in STOCK_KEY_TYPES || key in validStock) continue
            if (!hasV2Defaults && key in STOCK_LEGACY_NAMES) continue
            replaceStockRemovals.add(key)
        }

        val replacePlan = ImportPlan(
            inuPuts = replaceInuPuts,
            inuRemovals = replaceInuRemovals,
            stockPuts = diffStock,
            stockRemovals = replaceStockRemovals,
            changedCount = replaceInuPuts.size + replaceInuRemovalChanges + diffStock.size + replaceStockRemovals.size,
            stricterArchive = detectStricterArchive(replaceInuPuts, inuSnap),
        )

        return ParseResult.Ok(mergePlan, replacePlan)
    }

    private fun decodeTypedValue(
        prefType: InuConfig.PrefType,
        raw: Any?,
        typeSuffix: String = "",
    ): Any? {
        if (raw == null || raw === JSONObject.NULL) return null
        return when (prefType) {
            InuConfig.PrefType.BOOL -> if (typeSuffix.isEmpty() && raw is Boolean) raw else null
            InuConfig.PrefType.INT -> when {
                typeSuffix.isNotEmpty() -> null
                raw is Int -> raw
                raw is Long && raw in Int.MIN_VALUE..Int.MAX_VALUE -> raw.toInt()
                else -> null
            }
            InuConfig.PrefType.LONG -> when {
                typeSuffix.isNotEmpty() && typeSuffix != "long" -> null
                raw is Int -> raw.toLong()
                raw is Long -> raw
                else -> null
            }
            InuConfig.PrefType.FLOAT -> when {
                typeSuffix.isNotEmpty() && typeSuffix != "float" -> null
                raw is Number -> raw.toFloat().takeIf { it.isFinite() }
                else -> null
            }
            InuConfig.PrefType.STRING -> if (typeSuffix.isEmpty() && raw is String) raw else null
            InuConfig.PrefType.STRING_SET -> if (typeSuffix.isEmpty()) readStringSet(raw) else null
        }
    }

    private fun isValidInuValue(key: String, value: Any): Boolean = when (key) {
        InuConfig.DELETED_MESSAGES_TTL.key -> value is Int && value >= 0
        InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key -> value is Int && value >= -1
        else -> true
    }

    private fun readStringSet(raw: Any?): Set<String>? {
        if (raw !is JSONArray) return null
        val values = HashSet<String>(raw.length())
        for (index in 0 until raw.length()) {
            values.add(raw.opt(index) as? String ?: return null)
        }
        return values
    }

    private fun toStringSet(value: Any?): Set<String>? =
        (value as? Set<*>)?.filterIsInstanceTo(HashSet())

    private fun normalizePrefValue(type: InuConfig.PrefType, value: Any?): Any? = when (type) {
        InuConfig.PrefType.BOOL -> value as? Boolean
        InuConfig.PrefType.INT -> (value as? Number)?.toInt()
        InuConfig.PrefType.LONG -> (value as? Number)?.toLong()
        InuConfig.PrefType.FLOAT -> (value as? Number)?.toFloat()
        InuConfig.PrefType.STRING -> value as? String
        InuConfig.PrefType.STRING_SET -> toStringSet(value)
    }

    private fun prefValuesEqual(type: InuConfig.PrefType, a: Any?, b: Any?): Boolean {
        val na = normalizePrefValue(type, a) ?: return false
        val nb = normalizePrefValue(type, b) ?: return false
        return na == nb
    }

    private fun inuEntryDiffers(item: InuConfig.Item<*>, incoming: Any, snap: Map<String, Any?>): Boolean =
        !prefValuesEqual(item.prefType, incoming, snap[item.key] ?: item.default)

    private fun inuRemovalChanges(item: InuConfig.Item<*>, snap: Map<String, Any?>): Boolean {
        val stored = snap[item.key] ?: return false
        return !prefValuesEqual(item.prefType, stored, item.default)
    }

    private fun stockEntryDiffers(
        key: String,
        expectedType: InuConfig.PrefType,
        incoming: Any,
        stockSnap: Map<String, Any?>,
    ): Boolean = key !in stockSnap || !prefValuesEqual(expectedType, incoming, stockSnap[key])

    private fun isStricterLimit(current: Int, incoming: Int): Boolean =
        incoming > 0 && (current <= 0 || incoming < current)

    private fun detectStricterArchive(
        inuPuts: Map<String, Any>,
        inuSnap: Map<String, Any?>,
    ): StricterArchiveLimits? {
        val curTtl = (inuSnap[InuConfig.DELETED_MESSAGES_TTL.key] as? Number)?.toInt()
            ?: InuConfig.DELETED_MESSAGES_TTL.default
        val incTtl = inuPuts[InuConfig.DELETED_MESSAGES_TTL.key] as? Int
        val ttlStricter = incTtl != null && isStricterLimit(curTtl, incTtl)

        val curQuota = (inuSnap[InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key] as? Number)?.toInt()
            ?: InuConfig.ARCHIVE_MEDIA_QUOTA_GB.default
        val incQuota = inuPuts[InuConfig.ARCHIVE_MEDIA_QUOTA_GB.key] as? Int
        val quotaStricter = incQuota != null && isStricterLimit(ArchiveFiles.normalizeLimit(curQuota), ArchiveFiles.normalizeLimit(incQuota))

        if (!ttlStricter && !quotaStricter) return null
        return StricterArchiveLimits(
            currentTtlDays = if (ttlStricter) curTtl else null,
            incomingTtlDays = if (ttlStricter) incTtl else null,
            currentQuotaGb = if (quotaStricter) curQuota else null,
            incomingQuotaGb = if (quotaStricter) incQuota else null,
        )
    }

    fun export(): String {
        val values = JSONObject()
        val stored = InuConfig.prefs.all
        val releaseDefaults = ReleaseDefaultsFreeze.defaults
        for (item in InuConfig.items) {
            if (!item.exportable) continue
            val k = item.key
            val v = stored[k] ?: if (k in releaseDefaults) item.default else continue
            when (v) {
                is Boolean, is Int, is Long, is String -> values.put(k, v)
                is Float -> if (v.isFinite()) values.put(k, v)
                is Double -> if (v.isFinite()) values.put(k, v)
                is Set<*> -> values.put(k, JSONArray(v.filterIsInstance<String>().sorted()))
                else -> {}
            }
        }
        val sub = JSONObject()
        for ((k, v) in stockPrefs().all) {
            val expected = STOCK_KEY_TYPES[k] ?: continue
            val jsonKey = STOCK_LEGACY_NAMES[k] ?: k
            when (expected) {
                InuConfig.PrefType.BOOL -> if (v is Boolean) sub.put(jsonKey, v)
                InuConfig.PrefType.INT -> if (v is Int) sub.put(jsonKey, v)
                InuConfig.PrefType.LONG -> if (v is Long) sub.put(typedKey(jsonKey, v), v)
                InuConfig.PrefType.FLOAT -> if (v is Float && v.isFinite()) sub.put(typedKey(jsonKey, v), v)
                InuConfig.PrefType.STRING -> if (v is String) sub.put(jsonKey, v)
                InuConfig.PrefType.STRING_SET -> if (v is Set<*>) sub.put(jsonKey, JSONArray(v.filterIsInstance<String>().sorted()))
            }
        }
        val root = JSONObject()
        root.put("version", FORMAT_VERSION)
        root.put("exported_at", System.currentTimeMillis())
        root.put("app_version", BuildVars.BUILD_VERSION_STRING)
        root.put("values", values)
        if (sub.length() > 0) root.put("stock", JSONObject().put(STOCK_PREF_NAME, sub))
        return root.toString(2)
    }

    private fun putTyped(editor: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstanceTo(HashSet()))
        }
    }

    private fun snapshotAffected(
        prefs: SharedPreferences,
        puts: Set<String>,
        removals: Set<String>,
    ): Map<String, Any?> {
        val snap = prefs.all
        val affected = HashMap<String, Any?>(puts.size + removals.size)
        fun capture(keys: Set<String>) {
            for (k in keys) {
                val v = snap[k]
                affected[k] = if (v is Set<*>) toStringSet(v) else v
            }
        }
        capture(puts)
        capture(removals)
        return affected
    }

    private fun applyBatch(
        prefs: SharedPreferences,
        puts: Map<String, Any>,
        removals: Set<String>,
    ): Boolean {
        val editor = prefs.edit()
        for (k in removals) editor.remove(k)
        for ((k, v) in puts) putTyped(editor, k, v)
        return editor.commit()
    }

    private fun rollbackPrefs(prefs: SharedPreferences, backup: Map<String, Any?>, name: String) {
        val rollback = prefs.edit()
        for ((k, prev) in backup) {
            if (prev == null) rollback.remove(k) else putTyped(rollback, k, prev)
        }
        if (!rollback.commit()) {
            FileLog.e("SettingsBackupHelper: rollback commit failed for $name")
        }
    }

    private fun writePlanToDisk(plan: ImportPlan): Boolean {
        val hasInu = plan.inuPuts.isNotEmpty() || plan.inuRemovals.isNotEmpty()
        val hasStock = plan.stockPuts.isNotEmpty() || plan.stockRemovals.isNotEmpty()
        if (!hasInu && !hasStock) return true

        val inuPrefs = InuConfig.prefs
        val inuBackup = if (hasInu) snapshotAffected(inuPrefs, plan.inuPuts.keys, plan.inuRemovals) else null
        if (hasInu && !applyBatch(inuPrefs, plan.inuPuts, plan.inuRemovals)) {
            FileLog.e("SettingsBackupHelper: import inugram commit failed, rolling back inugram")
            rollbackPrefs(inuPrefs, inuBackup!!, "inugram")
            return false
        }

        if (hasStock) {
            val stock = stockPrefs()
            val stockBackup = snapshotAffected(stock, plan.stockPuts.keys, plan.stockRemovals)
            if (!applyBatch(stock, plan.stockPuts, plan.stockRemovals)) {
                FileLog.e("SettingsBackupHelper: import mainconfig commit failed, rolling back")
                rollbackPrefs(stock, stockBackup, STOCK_PREF_NAME)
                if (inuBackup != null) rollbackPrefs(inuPrefs, inuBackup, "inugram")
                return false
            }
        }
        return true
    }

    private val writeInFlight = AtomicBoolean(false)

    private val RESET_KEEP: Set<String> by lazy {
        setOf(
            InuConfig.AI_PROVIDERS.key,
            InuConfig.RELEASE1_DEFAULTS_FROZEN.key,
            InuConfig.ARCHIVE_MEDIA_SPACE_OFFER_SHOWN.key,
            InuConfig.TRANSLATE_DEEPL_KEY.key,
            InuConfig.TRANSLATE_MICROSOFT_KEY.key,
            InuConfig.TRANSLATE_MICROSOFT_REGION.key,
            InuConfig.TRANSLATE_LLM_URL.key,
            InuConfig.TRANSLATE_LLM_KEY.key,
            InuConfig.AI_CHAT_PROVIDER_ID.key,
            InuConfig.AI_VOICE_PROVIDER_ID.key,
            InuConfig.AI_VOICE_MODEL.key,
            InuConfig.AI_EDITOR_PROVIDER_ID.key,
            InuConfig.AI_EDITOR_MODEL.key,
            InuConfig.AI_SUMMARY_PROVIDER_ID.key,
            InuConfig.AI_SUMMARY_MODEL.key,
            InuConfig.UNIFIED_PUSH_GATEWAY.key,
            InuConfig.CLOUD_SYNC_ACCOUNT_ID.key,
            InuConfig.CLOUD_SYNC_AUTO.key,
            InuConfig.CLOUD_SYNC_AUTO_USER_SET.key,
            InuConfig.ACCOUNT_ORDER.key,
            InuConfig.LINKED_CHATS_LIST.key,
            InuConfig.ARCHIVE_KEPT_MEDIA_PRESENT.key,
            InuConfig.ARCHIVE_FILES_SETTLED.key,
            InuConfig.ARCHIVE_SCOPE_MIGRATED.key,
            InuConfig.ARCHIVE_SCOPE_KINDS_MIGRATED.key,
            InuConfig.AI_PROVIDER_GROQ_KEY.key,
            InuConfig.AI_PROVIDER_GEMINI_KEY.key,
            InuConfig.AI_PROVIDER_OPENAI_KEY.key,
            InuConfig.AI_CHAT_OPENROUTER_KEY.key,
            InuConfig.AI_CHAT_CUSTOM_URL.key,
            InuConfig.AI_CHAT_CUSTOM_KEY.key,
            InuConfig.AI_TRANSCRIBE_CF_ACCOUNT_ID.key,
            InuConfig.AI_TRANSCRIBE_CF_API_TOKEN.key,
            InuConfig.AI_TRANSCRIBE_CUSTOM_URL.key,
            InuConfig.AI_TRANSCRIBE_CUSTOM_KEY.key,
        )
    }

    private data class ResetDiskResult(val resetCount: Int, val ok: Boolean)

    private fun removeKeys(prefs: SharedPreferences, keys: List<String>): Boolean {
        if (keys.isEmpty()) return true
        val editor = prefs.edit()
        for (key in keys) editor.remove(key)
        return editor.commit()
    }

    private fun clearResettablePrefs(): ResetDiskResult {
        val keep = RESET_KEEP
        val stored = InuConfig.prefs.all
        val toRemove = InuConfig.items.mapNotNull { if (it.key !in keep && it.key in stored) it.key else null }
        val inuOk = removeKeys(InuConfig.prefs, toRemove)

        // entiny: remove mainconfig keys on reset so stock falls back to hardcoded defaults
        val stock = stockPrefs()
        val stockStored = stock.all
        val stockToRemove = STOCK_KEYS.filter { it in stockStored }
        val stockOk = removeKeys(stock, stockToRemove)
        if (!inuOk || !stockOk) {
            FileLog.e("SettingsBackupHelper: reset commit failed (inuOk=$inuOk, stockOk=$stockOk)")
        }
        return ResetDiskResult(toRemove.size + stockToRemove.size, inuOk && stockOk)
    }

    private fun isFragmentAlive(fragment: BaseFragment): Boolean =
        !fragment.isFinished && fragment.parentActivity != null

    private fun showRestartBulletin(fragment: BaseFragment, message: String) {
        BulletinFactory.of(fragment).createSimpleBulletin(
            R.raw.chats_infotip,
            message,
            LocaleController.getString(R.string.InuRestartNow)
        ) {
            val activity = fragment.parentActivity ?: return@createSimpleBulletin
            InuUtils.restartApp(activity)
        }.show()
    }

    private fun <T> runPrefWrite(work: () -> T, onMain: (T) -> Unit) {
        if (!writeInFlight.compareAndSet(false, true)) return
        Utilities.globalQueue.postRunnable {
            CloudSettingsHelper.beginRestoring()
            var postedToUi = false
            try {
                val result = work()
                // entiny: post after commit() returns so main Looper drains listener callbacks before releasing restoring
                postedToUi = ApplicationLoader.applicationHandler?.post {
                    try {
                        onMain(result)
                    } finally {
                        writeInFlight.set(false)
                        CloudSettingsHelper.endRestoring()
                    }
                } == true
            } finally {
                if (!postedToUi) {
                    writeInFlight.set(false)
                    CloudSettingsHelper.endRestoring()
                }
            }
        }
    }

    fun resetAndPromptRestart(fragment: BaseFragment) {
        runPrefWrite(::clearResettablePrefs) { result ->
            ConfigSanitizer.loadAll(InuConfig.prefs, InuConfig.items)
            if (!isFragmentAlive(fragment)) return@runPrefWrite
            when {
                !result.ok -> BulletinFactory.of(fragment).createErrorBulletin(
                    LocaleController.getString(R.string.InuBackupResetFailed)
                ).show()

                result.resetCount == 0 -> BulletinFactory.of(fragment).createSimpleBulletin(
                    R.raw.chats_infotip,
                    LocaleController.getString(R.string.InuBackupResetNoChanges)
                ).show()

                else -> showRestartBulletin(
                    fragment,
                    LocaleController.formatString(R.string.InuBackupResetSuccess, result.resetCount)
                )
            }
        }
    }

    fun startImportFromFile(fragment: BaseFragment, file: File) = startImport(fragment) { file.inputStream() }

    fun startImport(fragment: BaseFragment, open: () -> java.io.InputStream?) {
        Utilities.globalQueue.postRunnable {
            val parsed = try {
                open()?.use(SettingsArchive::read) ?: ParseResult.BadFormat
            } catch (_: StackOverflowError) {
                ParseResult.BadFormat
            } catch (_: Exception) {
                ParseResult.BadFormat
            }
            AndroidUtilities.runOnUIThread {
                showImportConfirm(fragment, parsed)
            }
        }
    }

    fun showImportConfirm(fragment: BaseFragment, parsed: ParseResult) {
        if (!isFragmentAlive(fragment)) return
        val ctx = fragment.context ?: fragment.parentActivity ?: return
        when (parsed) {
            is ParseResult.BadFormat -> BulletinFactory.of(fragment).createErrorBulletin(
                LocaleController.getString(R.string.InuBackupImportBadFormat)
            ).show()

            is ParseResult.Ok -> {
                if (!parsed.hasAnyChanges) {
                    BulletinFactory.of(fragment).createSimpleBulletin(
                        R.raw.chats_infotip,
                        LocaleController.getString(R.string.InuBackupImportNoChanges)
                    ).show()
                } else {
                    val sheet = SettingsImportConfirmSheet(
                        ctx,
                        parsed.changedMerge,
                        parsed.changedReplace,
                        parsed.plugins,
                        onConfirm = { confirmAndApply(fragment, parsed.mergePlan.copy(plugins = it)) },
                        onReplace = { confirmAndApply(fragment, parsed.replacePlan.copy(plugins = it)) },
                    )
                    fragment.showDialog(sheet, true, null)
                }
            }
        }
    }

    private fun confirmAndApply(fragment: BaseFragment, plan: ImportPlan) {
        if (!isFragmentAlive(fragment)) return
        // #if PLUGINS
        if (plan.plugins.isNotEmpty()) {
            desu.inugram.ui.settings.PluginTrustSheet.requireConsent(fragment.parentActivity ?: return, fragment.resourceProvider) {
                confirmArchiveLimits(fragment, plan)
            }
            return
        }
        // #endif
        confirmArchiveLimits(fragment, plan)
    }

    private fun confirmArchiveLimits(fragment: BaseFragment, plan: ImportPlan) {
        val stricter = plan.stricterArchive
        if (stricter == null) {
            applyPlanAndPromptRestart(fragment, plan)
            return
        }
        showStricterArchiveConfirm(fragment, plan, stricter)
    }

    private fun showStricterArchiveConfirm(
        fragment: BaseFragment,
        plan: ImportPlan,
        limits: StricterArchiveLimits,
    ) {
        val ctx = fragment.parentActivity ?: return
        val lines = ArrayList<String>(2)
        if (limits.hasTtl) {
            val label = LocaleController.getString(R.string.InuCacheTtl)
            lines.add("• $label: ${formatTtl(limits.currentTtlDays!!)} → ${formatTtl(limits.incomingTtlDays!!)}")
        }
        if (limits.hasQuota) {
            val label = LocaleController.getString(R.string.InuArchiveQuota)
            lines.add("• $label: ${ArchiveFiles.limitLabel(limits.currentQuotaGb!!)} → ${ArchiveFiles.limitLabel(limits.incomingQuotaGb!!)}")
        }
        val dialog = AlertDialog.Builder(ctx, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuBackupArchiveLimitsTitle))
            .setMessage(LocaleController.formatString(R.string.InuBackupArchiveLimitsMessage, lines.joinToString("\n")))
            .setPositiveButton(LocaleController.getString(R.string.InuBackupArchiveLimitsApply)) { _, _ ->
                applyPlanAndPromptRestart(fragment, plan)
            }
            .setNeutralButton(LocaleController.getString(R.string.InuBackupArchiveLimitsKeep)) { _, _ ->
                applyPlanAndPromptRestart(fragment, plan.withoutStricterArchive())
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog, true, null)
        (dialog.getButton(Dialog.BUTTON_POSITIVE) as? TextView)
            ?.setTextColor(Theme.getColor(Theme.key_text_RedBold, fragment.resourceProvider))
    }

    private fun formatTtl(days: Int): String = when (days) {
        InuConfig.DeletedMessagesTtlItem.NEVER -> LocaleController.getString(R.string.InuCacheTtlNever)
        InuConfig.DeletedMessagesTtlItem.ONE_DAY -> LocaleController.getString(R.string.InuCacheTtlDay)
        InuConfig.DeletedMessagesTtlItem.ONE_WEEK -> LocaleController.getString(R.string.InuCacheTtlWeek)
        InuConfig.DeletedMessagesTtlItem.ONE_MONTH -> LocaleController.getString(R.string.InuCacheTtlMonth)
        else -> LocaleController.formatPluralString("Days", days)
    }

    private fun applyPlanAndPromptRestart(fragment: BaseFragment, plan: ImportPlan) {
        if (!isFragmentAlive(fragment)) return
        if (plan.changedCount == 0 && plan.plugins.isEmpty()) {
            BulletinFactory.of(fragment).createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.InuBackupImportNoChanges)
            ).show()
            return
        }
        runPrefWrite({ writePlanToDisk(plan) }) { ok ->
            ConfigSanitizer.loadAll(InuConfig.prefs, InuConfig.items)
            if (ok) InuConfig.migrateDialogsFab()
            if (!isFragmentAlive(fragment)) return@runPrefWrite
            if (!ok) {
                BulletinFactory.of(fragment).createErrorBulletin(
                    LocaleController.getString(R.string.InuBackupImportFailed)
                ).show()
                return@runPrefWrite
            }
            val message = LocaleController.formatString(R.string.InuBackupImportSuccess, plan.changedCount)
            // #if PLUGINS
            if (plan.plugins.isNotEmpty()) {
                desu.inugram.helpers.plugins.PluginBackup.restore(fragment, plan.plugins) { count ->
                    if (isFragmentAlive(fragment)) showRestartBulletin(fragment, message + "\n" +
                        LocaleController.formatString(R.string.InuBackupPluginsRestored, count, plan.plugins.size))
                }
                return@runPrefWrite
            }
            // #endif
            showRestartBulletin(fragment, message)
        }
    }
}
