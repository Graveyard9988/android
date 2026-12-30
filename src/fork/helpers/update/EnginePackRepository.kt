package desu.inugram.helpers.update

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import android.util.Base64
import desu.inugram.InuConfig
import desu.inugram.core.engines.EngineArchive
import desu.inugram.core.engines.EnginePackIntegrity
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal enum class PluginEngine(val id: String) {
    INUGRAM("inugram"),
    EXTERA("extera"),
}

internal class EnginePackRepository(
    context: Context,
    trustedPublicKey: ByteArray,
    legacyBuild: String,
    private val processAbi: String,
) {
    private val key = trustedPublicKey.copyOf()
    private val root = File(context.noBackupFilesDir, "verified-engine-packs")
    private val channel = "stable-$HOST_API-$processAbi"
    private val directory = File(root, channel)
    private val state = context.getSharedPreferences("entiny_engine_catalog", Context.MODE_PRIVATE)

    init {
        if (!directory.exists()) migrateLegacyPacks(legacyBuild)
    }

    private fun migrateLegacyPacks(legacyBuild: String) {
        val builds = root.listFiles().orEmpty().filter { it.isDirectory && it.name.matches(HOST_BUILD) }
            .sortedByDescending { it.name == legacyBuild }
        if (builds.isEmpty()) return
        val newest = builds.maxBy { state.getLong("sequence_${it.name}", 0L) }
        val floor = state.getLong("sequence_${newest.name}", 0L)
        if (floor > state.getLong("sequence_$channel", 0L)) {
            state.edit().putLong("sequence_$channel", floor)
                .putString("digest_$channel", state.getString("digest_${newest.name}", null)).apply()
        }
        val pending = File(root, "$channel.migrating")
        if (pending.exists() && !pending.deleteRecursively()) return
        if (!pending.mkdir()) return
        for (engine in PluginEngine.entries) {
            val candidates = builds.mapNotNull { build ->
                val dir = File(build, engine.id)
                val source = AtomicFile(File(dir, "receipt.json"))
                if (!source.baseFile.exists() && !File(dir, "receipt.json.bak").exists()) return@mapNotNull null
                val entry = runCatching { installedEntry(engine, source) }.getOrNull() ?: return@mapNotNull null
                val file = File(dir, "${entry.sha256}.egengine")
                if (file.isFile && file.length() == entry.size) entry to file else null
            }.sortedByDescending { it.first.sequence }
            for ((_, file) in candidates) {
                val target = File(pending, engine.id)
                try {
                    check(target.mkdir())
                    android.system.Os.link(file.path, File(target, file.name).path)
                    File(file.parentFile, "receipt.json").copyTo(File(target, "receipt.json"))
                    if (File(file.parentFile, "boot-incomplete").exists()) File(target, "boot-incomplete").createNewFile()
                    break
                } catch (_: Exception) {
                    target.deleteRecursively()
                }
            }
        }
        if (!pending.renameTo(directory)) pending.deleteRecursively()
    }

    class Unavailable : Exception()

    class Entry(
        val engine: PluginEngine,
        val packageBuild: String,
        val version: String,
        val releaseTag: String,
        val asset: String,
        val sha256: String,
        val size: Long,
        val sequence: Long,
    )

    class Offer(
        val entry: Entry,
        val catalog: ByteArray,
        val signature: ByteArray,
        val current: Entry? = null,
        val mirror: TelegramEngineMirror? = null,
    ) {
        val upToDate get() = current?.sha256 == entry.sha256
    }

    class Stage(val root: File, val entry: Entry)

    private fun home(engine: PluginEngine) = File(directory, engine.id)
    private fun receipt(engine: PluginEngine) = AtomicFile(File(home(engine), "receipt.json"))
    private fun archive(entry: Entry) = File(home(entry.engine), "${entry.sha256}.egengine")

    fun installed(engine: PluginEngine): Boolean {
        val file = receipt(engine).baseFile
        return file.isFile || File(file.path + ".bak").isFile
    }

    fun marker(engine: PluginEngine) = File(home(engine), "boot-incomplete")

    fun cleanup() {
        for (engine in PluginEngine.entries) {
            if (!installed(engine)) prune(engine, null)
        }
    }

    private fun <T> preferTelegram(github: () -> T, telegram: () -> T): T {
        if (!InuConfig.ENGINE_TELEGRAM_MIRROR.value) return github()
        return try {
            telegram()
        } catch (error: Exception) {
            if (error is InterruptedException || error is java.util.concurrent.CancellationException) throw error
            github()
        }
    }

    private fun catalog(): List<Offer> = preferTelegram(::githubCatalog, ::telegramCatalog)

    private fun telegramCatalog(): List<Offer> {
        val mirror = TelegramEngineMirror()
        return mirror.catalog(processAbi) { catalog, signature ->
            parseCatalog(catalog, signature, true).map { Offer(it, catalog, signature, mirror = mirror) }
        }
    }

    private fun githubCatalog(): List<Offer> {
        val url = "$RELEASES/latest/download"
        val catalog = readSmall(URL("$url/catalog.json"), EnginePackIntegrity.MAX_CATALOG_BYTES)
        val signature = readSmall(URL("$url/catalog.sig"), 128)
        return parseCatalog(catalog, signature, true).map { Offer(it, catalog, signature) }
    }

    fun discover(engine: PluginEngine): Offer =
        catalog().singleOrNull { it.entry.engine == engine } ?: throw Unavailable()

    fun availableUpdates(installed: Set<PluginEngine>): Set<PluginEngine> {
        if (installed.isEmpty()) return emptySet()
        return catalog().mapNotNullTo(mutableSetOf()) { offer ->
            val next = offer.entry
            if (next.engine !in installed) return@mapNotNullTo null
            val current = runCatching { installedEntry(next.engine) }.getOrNull() ?: return@mapNotNullTo null
            next.engine.takeIf { next.sequence > current.sequence && next.sha256 != current.sha256 }
        }
    }

    fun discoverUpdate(engine: PluginEngine): Offer {
        val current = installedEntry(engine)
        val offer = discover(engine)
        val next = offer.entry
        require(next.sequence > current.sequence || next.sequence == current.sequence && next.sha256 == current.sha256)
        return Offer(next, offer.catalog, offer.signature, current, offer.mirror)
    }

    @Synchronized
    private fun parseCatalog(catalog: ByteArray, signature: ByteArray, requireFresh: Boolean): List<Entry> {
        EnginePackIntegrity.verifyCatalog(catalog, Base64.decode(signature, Base64.DEFAULT), key)
        val parsed = JSONObject(catalog.toString(Charsets.UTF_8))
        val now = System.currentTimeMillis() / 1000
        val generatedAt = parsed.integer("generatedAt")
        val expiresAt = parsed.integer("expiresAt")
        val sequence = parsed.integer("sequence")
        require(parsed.length() == 5 && parsed.integer("schema") == 1L && sequence >= 1 && generatedAt > 0 && expiresAt > generatedAt)
        if (requireFresh) require(generatedAt <= now + 300 && expiresAt > now)
        val previous = state.getLong("sequence_$channel", 0L)
        val fingerprint = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(catalog), Base64.NO_WRAP)
        if (requireFresh) {
            require(sequence > previous || sequence == previous && fingerprint == state.getString("digest_$channel", null))
        }
        val engines = parsed.getJSONArray("engines")
        require(engines.length() in 1..64)
        val selected = ArrayList<Entry>()
        val seen = HashSet<PluginEngine>()
        for (i in 0 until engines.length()) {
            val row = engines.getJSONObject(i)
            require(row.length() == 11)
            val engine = PluginEngine.entries.single { it.id == row.getString("id") }
            if (row.integer("hostApi") != HOST_API ||
                row.getString("abi") != processAbi ||
                Build.VERSION.SDK_INT.toLong() !in row.integer("minAndroidApi")..row.integer("maxAndroidApi")) continue
            val version = row.getString("version")
            if (requireFresh && !version.matches(STABLE_VERSION)) continue
            val packageBuild = row.getString("hostBuild")
            val tag = row.getString("releaseTag")
            val asset = row.getString("asset")
            val sha256 = row.getString("sha256")
            val size = row.integer("size")
            require(packageBuild.matches(HOST_BUILD) && version.matches(TOKEN) && tag == "engines-$packageBuild" && asset.matches(ASSET) &&
                asset == "${engine.id}-$version-$processAbi.egengine" &&
                sha256.matches(HASH) && size in 1..EnginePackIntegrity.MAX_PACK_BYTES && seen.add(engine))
            selected += Entry(engine, packageBuild, version, tag, asset, sha256, size, sequence)
        }
        if (selected.isEmpty()) throw Unavailable()
        if (requireFresh && sequence > previous) {
            check(state.edit().putLong("sequence_$channel", sequence).putString("digest_$channel", fingerprint).commit())
        }
        return selected
    }

    fun install(offer: Offer, progress: EnginePackIntegrity.Progress): Stage {
        val entry = offer.entry
        require(!offer.upToDate)
        offer.current?.let { require(installedEntry(entry.engine).sha256 == it.sha256) }
        val dir = home(entry.engine)
        check(dir.isDirectory || dir.mkdirs())
        fun verified(input: java.io.InputStream, report: EnginePackIntegrity.Progress): File {
            val file = File.createTempFile("download-", ".pending", dir)
            try {
                FileOutputStream(file).use { output ->
                    require(file.setReadOnly())
                    EnginePackIntegrity.copyVerified(input, output, entry.size, entry.sha256, report)
                    output.fd.sync()
                }
                return file
            } catch (error: Throwable) {
                file.delete()
                throw error
            }
        }
        fun github(): File = read(URL("$RELEASES/download/${entry.releaseTag}/${entry.asset}")) {
            verified(it, progress)
        }
        val source = offer.mirror
        val pending = if (source == null) github() else preferTelegram(::github) {
            source.download(entry, progress).inputStream().use { verified(it) {} }
        }
        try {
            val stage = InuNativePackStager.unpack(pending, dir, entry.packageBuild, entry)
            try {
                synchronized(this) {
                    val fresh = parseCatalog(offer.catalog, offer.signature, true).single { it.engine == entry.engine }
                    require(fresh.sha256 == entry.sha256 && fresh.version == entry.version && fresh.size == entry.size)
                    check(pending.renameTo(archive(entry)))
                    saveReceipt(offer)
                }
                return Stage(stage, entry)
            } catch (error: Throwable) {
                stage.deleteRecursively()
                throw error
            }
        } finally {
            pending.delete()
        }
    }

    fun installedDigest(engine: PluginEngine) = runCatching { installedEntry(engine).sha256 }.getOrNull()

    fun installedInuStage() = installedStage(PluginEngine.INUGRAM)

    private fun installedEntry(engine: PluginEngine, source: AtomicFile = receipt(engine)): Entry {
        val fields = source.openRead().use {
            JSONObject(readBounded(it, EnginePackIntegrity.MAX_CATALOG_BYTES * 2).toString(Charsets.UTF_8))
        }
        val catalog = Base64.decode(fields.getString("catalog"), Base64.DEFAULT)
        val signature = Base64.decode(fields.getString("signature"), Base64.DEFAULT)
        return parseCatalog(catalog, signature, false).singleOrNull { it.engine == engine } ?: throw Unavailable()
    }

    fun installedStage(engine: PluginEngine): Stage {
        val entry = installedEntry(engine)
        val dir = home(engine)
        val validated = File.createTempFile("verified-", ".pending", dir)
        try {
            archive(entry).inputStream().use { input ->
                FileOutputStream(validated).use { output ->
                    require(validated.setReadOnly())
                    EnginePackIntegrity.copyVerified(input, output, entry.size, entry.sha256)
                }
            }
            return Stage(InuNativePackStager.unpack(validated, dir, entry.packageBuild, entry), entry)
        } finally {
            validated.delete()
        }
    }

    private fun saveReceipt(offer: Offer) {
        val encoded = JSONObject()
            .put("catalog", Base64.encodeToString(offer.catalog, Base64.NO_WRAP))
            .put("signature", Base64.encodeToString(offer.signature, Base64.NO_WRAP))
            .toString().toByteArray(Charsets.UTF_8)
        val file = receipt(offer.entry.engine)
        val output = file.startWrite()
        try {
            output.write(encoded)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun prune(engine: PluginEngine, keep: Stage?) {
        val dir = home(engine)
        for (file in dir.listFiles().orEmpty()) {
            when {
                file.name.endsWith(".pending") -> file.delete()
                file.name.endsWith(".egengine") && (keep == null || file != archive(keep.entry)) -> file.delete()
                file.name.startsWith("stage-") && file != keep?.root -> file.deleteRecursively()
            }
        }
    }

    fun remove(engine: PluginEngine, active: Boolean) {
        receipt(engine).delete()
        check(!installed(engine))
        marker(engine).delete()
        if (!active) prune(engine, null)
        else home(engine).listFiles()?.filter { it.name.endsWith(".egengine") }?.forEach { it.delete() }
    }

    private fun readSmall(url: URL, limit: Int): ByteArray = read(url) { readBounded(it, limit) }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(out.size() + count <= limit)
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun <T> read(initial: URL, block: (java.io.InputStream) -> T): T {
        var url = initial
        repeat(5) {
            require(url.protocol == "https" && url.host in TRUSTED_HOSTS && url.userInfo == null &&
                (url.port == -1 || url.port == 443))
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location") ?: error("Missing engine redirect")
                    url = URL(url, location)
                } else {
                    if (status == 404) throw Unavailable()
                    if (status != 200) throw java.io.IOException("Engine download HTTP $status")
                    return connection.inputStream.use(block)
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Too many engine download redirects")
    }

    private fun JSONObject.integer(name: String): Long = when (val field = get(name)) {
        is Int -> field.toLong()
        is Long -> field
        else -> error("Invalid engine catalog integer: $name")
    }

    private companion object {
        const val RELEASES = "https://github.com/entinyGram/engine/releases"
        val HOST_API = EngineArchive.HOST_API.toLong()
        val TRUSTED_HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
        val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")
        val ASSET = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.egengine")
        val HASH = Regex("[0-9a-f]{64}")
        val HOST_BUILD = Regex("[0-9a-f]{40}")
        val STABLE_VERSION = Regex("[0-9]+[.][0-9]+[.][0-9]+")
    }
}
