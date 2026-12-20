package desu.inugram.helpers.cloud

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object SettingsArchive {
    const val SUFFIX = ".entiny"
    private const val MB = 1024 * 1024
    internal const val MAX_TOTAL = 24 * MB
    internal const val MAX_PLUGINS = 128
    private const val MAX_SOURCE = 8 * MB
    private const val MAX_SETTINGS = 4 * MB
    private const val MAX_INDEX = 256 * 1024

    class Plugin(
        val engine: String,
        val id: String,
        val version: String?,
        val enabled: Boolean,
        val extension: String,
        val source: ByteArray,
        val settings: String,
    ) {
        // #if PLUGINS
        internal var review: desu.inugram.helpers.plugins.PluginBackup.Review? = null
        // #endif

        init {
            require(when (engine) {
                "inugram" -> extension == "inu.js"
                "extera" -> extension in setOf("py", "plugin", "elyx", "eaf")
                else -> false
            })
            require(id.isNotBlank() && id.length <= 256 && (version?.length ?: 0) <= 128)
            require((id + version.orEmpty()).none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() })
            require(source.size in 1..MAX_SOURCE)
            var size = 0
            JsonReader(settings.reader()).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    size += reader.nextName().toByteArray().size
                    require(reader.peek() == JsonToken.STRING)
                    size += reader.nextString().toByteArray().size
                }
                reader.endObject()
                require(reader.peek() == JsonToken.END_DOCUMENT)
            }
            if (engine == "inugram") require(size <= MB)
        }
    }

    fun write(file: File, plugins: List<Plugin>) {
        require(plugins.size <= MAX_PLUGINS)
        val index = JSONArray()
        for (plugin in plugins) {
            index.put(JSONObject().put("engine", plugin.engine).put("id", plugin.id)
                .putOpt("version", plugin.version).put("enabled", plugin.enabled).put("extension", plugin.extension))
        }
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            var left = MAX_TOTAL
            fun entry(name: String, bytes: ByteArray, limit: Int) {
                require(bytes.size <= minOf(limit, left))
                left -= bytes.size
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("settings.json", SettingsBackupHelper.export().toByteArray(), MAX_SETTINGS)
            entry("plugins.json", JSONObject().put("version", 1).put("plugins", index).toString().toByteArray(), MAX_INDEX)
            plugins.forEachIndexed { i, plugin ->
                entry("plugins/$i/source.${plugin.extension}", plugin.source, MAX_SOURCE)
                entry("plugins/$i/settings.json", plugin.settings.toByteArray(), MAX_SETTINGS)
            }
        }
    }

    fun read(input: InputStream): SettingsBackupHelper.ParseResult {
        val stream = input.buffered()
        stream.mark(2)
        val zipped = stream.read() == 'P'.code && stream.read() == 'K'.code
        stream.reset()
        if (!zipped) return SettingsBackupHelper.parse(stream.bounded(MAX_TOTAL).utf8())
        val compressed = object : FilterInputStream(stream) {
            private var left = MAX_TOTAL + MB
            override fun read(): Int = super.read().also { if (it >= 0) require(--left >= 0) }
            override fun read(buffer: ByteArray, offset: Int, count: Int): Int =
                super.read(buffer, offset, count).also {
                    if (it > 0) {
                        left -= it
                        require(left >= 0)
                    }
                }
        }
        ZipInputStream(compressed).use { zip ->
            var left = MAX_TOTAL
            fun entry(name: String, limit: Int): ByteArray {
                require(zip.nextEntry?.name == name)
                return zip.bounded(minOf(limit, left)).also { left -= it.size }
            }
            val parsed = SettingsBackupHelper.parse(entry("settings.json", MAX_SETTINGS).utf8())
            if (parsed !is SettingsBackupHelper.ParseResult.Ok) return parsed
            val index = JSONObject(entry("plugins.json", MAX_INDEX).utf8())
            require(index.get("version") == 1)
            val rows = index.getJSONArray("plugins")
            require(rows.length() <= MAX_PLUGINS)
            val plugins = List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                val ext = row.get("extension") as String
                require(ext in setOf("inu.js", "py", "plugin", "elyx", "eaf"))
                Plugin(row.get("engine") as String, row.get("id") as String, row.opt("version") as String?,
                    row.get("enabled") as Boolean, ext, entry("plugins/$i/source.$ext", MAX_SOURCE),
                    entry("plugins/$i/settings.json", MAX_SETTINGS).utf8())
            }
            require(zip.nextEntry == null)
            return parsed.copy(plugins = plugins)
        }
    }

    private fun ByteArray.utf8() = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(this)).toString()

    private fun InputStream.bounded(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            require(n <= limit - out.size())
            out.write(buffer, 0, n)
        }
    }
}
