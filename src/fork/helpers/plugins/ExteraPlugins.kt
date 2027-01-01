package desu.inugram.helpers.plugins

import desu.inugram.InuConfig
import desu.inugram.core.plugins.ExteraManifestParser
import desu.inugram.core.plugins.PluginManifest
import desu.inugram.core.plugins.PluginOrigin
import desu.inugram.helpers.update.PluginEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.ui.ActionBar.BaseFragment

/** what repositories and the market need to know about exteraGram plugins; the engine itself installs and runs them */
object ExteraPlugins {
    private val ARCHIVES = listOf(".elyx", ".eaf")
    private const val METAINFO_MAX = 64 * 1024

    private var cached: List<Plugin>? = null

    fun isArchive(name: String): Boolean = ARCHIVES.any { name.endsWith(it, ignoreCase = true) }

    fun isFile(name: String): Boolean = name.endsWith(".plugin", ignoreCase = true) || isArchive(name)

    /** this device and build can run them, whether or not the engine is downloaded yet */
    fun available(): Boolean = ExternalEngines.supported(PluginEngine.EXTERA)

    fun ready(): Boolean = available() && ExternalEngines.enabled(PluginEngine.EXTERA)

    /** ui thread only */
    fun installed(): List<Plugin> = cached ?: run {
        val origins = origins()
        ExternalEngines.pythonPlugins().onEach { plugin ->
            val channel = plugin.manifest.id?.let { origins.optLong(it) } ?: 0L
            // the engine keeps no post id, so any other version in the same channel counts as an update
            plugin.origin = if (channel != 0L) PluginOrigin(channel, 0) else null
        }.also { cached = it }
    }

    fun invalidate() {
        cached = null
    }

    fun find(id: String?): Plugin? = id?.let { wanted -> installed().firstOrNull { it.manifest.id == wanted } }

    fun owns(plugin: Plugin): Boolean = installed().any { it === plugin }

    private fun origins(): JSONObject =
        runCatching { JSONObject(InuConfig.EXTERA_PLUGIN_ORIGINS.value) }.getOrElse { JSONObject() }

    /** the engine asks before installing; false when it cannot be handed the file */
    fun install(fragment: BaseFragment, name: String, bytes: ByteArray, id: String?, channelId: Long): Boolean {
        val activity = fragment.parentActivity ?: return false
        return runCatching {
            val dir = File(ApplicationLoader.applicationContext.cacheDir, "market_plugins").apply { mkdirs() }
            val file = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            file.writeBytes(bytes)
            if (id != null) InuConfig.EXTERA_PLUGIN_ORIGINS.value = origins().put(id, channelId).toString()
            invalidate()
            ExternalEngines.installPython(activity, file)
        }.getOrElse {
            PluginLog.HOST.w("repos", "extera install failed: ${it.message}")
            false
        }
    }

    /** what a card needs of an Elyx archive: the metainfo and its string catalogs, as one JSON; null when it has none */
    fun metainfo(archive: ByteArray): String? = runCatching {
        val refmap = members(archive) { it.startsWith("refmap.") }
            .let { found -> listOf("refmap.yaml", "refmap.yml", "refmap.json").firstNotNullOfOrNull { found[it] } }
        fun declared(key: String) = refmap?.let { Regex("""(?m)(?:^|[,{])[ \t]*["']?$key["']?\s*:\s*["']?([^"',}\r\n]+)""").find(it) }
            ?.groupValues?.get(1)?.trim()?.trim('/')
        val metainfo = declared("metainfo")
        val strings = (declared("strings") ?: declared("locales"))?.let { "$it/" }
        val found = members(archive) {
            (if (metainfo != null) it == metainfo else it.startsWith("metainfo.")) || (strings != null && it.startsWith(strings))
        }
        val name = metainfo ?: listOf("metainfo.yaml", "metainfo.yml", "metainfo.json").firstOrNull { it in found }
        val text = found[name] ?: return@runCatching null
        val catalogs = JSONObject()
        for ((path, content) in found) {
            val file = if (strings != null && path.startsWith(strings)) path.removePrefix(strings) else continue
            val lang = file.substringBeforeLast('.').substringAfterLast('_').lowercase()
            catalogs.put(lang, JSONObject().put("file", file).put("text", content))
        }
        JSONObject().put("name", name).put("text", text).put("strings", catalogs).toString()
    }.getOrNull()

    private fun members(archive: ByteArray, wanted: (String) -> Boolean): Map<String, String> {
        val members = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !wanted(entry.name)) continue
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (out.size() <= METAINFO_MAX) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                if (out.size() <= METAINFO_MAX) members[entry.name] = out.toString(Charsets.UTF_8.name())
            }
        }
        return members
    }

    fun parse(fileName: String, header: String): PluginManifest? {
        if (!isArchive(fileName)) return ExteraManifestParser.parsePlugin(header)
        return runCatching {
            val json = JSONObject(header)
            val strings = json.getJSONObject("strings")
            val catalogs = strings.keys().asSequence().associateWith { lang ->
                val catalog = strings.getJSONObject(lang)
                values(catalog.getString("file"), catalog.getString("text"))
            }
            ExteraManifestParser.elyxManifest(values(json.getString("name"), json.getString("text"), metadata = true), catalogs)
        }.getOrNull()
    }

    private fun values(name: String, text: String, metadata: Boolean = false): Map<String, String> = when {
        name.endsWith(".py", ignoreCase = true) -> ExteraManifestParser.pythonValues(text)
        name.endsWith(".json", ignoreCase = true) -> {
            val json = JSONObject(text.removePrefix("\uFEFF"))
            if (metadata) {
                for (key in listOf("id", "name")) {
                    val field = if (json.has(key)) key else "__${key}__"
                    require(json.opt(field) is String)
                }
            }
            json.keys().asSequence().filterNot { json.isNull(it) }.associateWith { json.optString(it) }
        }
        else -> ExteraManifestParser.yamlValues(text)
    }.let(ExteraManifestParser::elyxValues)
}
