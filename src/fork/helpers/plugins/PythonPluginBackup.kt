package desu.inugram.helpers.plugins

import desu.inugram.helpers.cloud.SettingsArchive.Plugin as Entry
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.Utilities
import ua.lezneve.pluginguard.PluginGuard
import java.io.File

internal class PythonPluginBackup(loader: ClassLoader) : PluginBackup.Backend {
    private val type = loader.loadClass("app.exteraless.plugins.PluginsController").also { check(it.classLoader === loader) }
    private val controller = type.getMethod("getInstance").invoke(null)
    private val snapshot = type.getMethod("getPluginsSnapshot")
    private val lookup = type.getMethod("getPlugin", String::class.java)
    private val directory = type.getMethod("getPluginsDir")
    private val settings = type.getMethod("exportPluginSettings", String::class.java)
    private val restore = runCatching {
        type.getMethod("restorePlugin", String::class.java, String::class.java, String::class.java,
            String::class.java, Boolean::class.javaPrimitiveType, PluginGuard.Approved::class.java, Utilities.Callback::class.java)
    }.getOrNull()

    override fun export(): Sequence<Entry> {
        val root = (directory.invoke(controller) as File).canonicalFile
        return (snapshot.invoke(controller) as List<*>).asSequence().map { value ->
            val fields = requireNotNull(value).javaClass
            val id = fields.getField("id").get(value) as String
            val file = File(fields.getField("path").get(value) as String).canonicalFile
            require(file.parentFile == root)
            Entry("extera", id, fields.getField("version").get(value) as String?,
                fields.getField("enabled").getBoolean(value), file.extension.lowercase(),
                EntinyScanner.read(file), settings.invoke(controller, id) as String)
        }
    }

    fun canRestore() = restore != null

    override fun available(entry: Entry) = restore != null && lookup.invoke(controller, entry.id) == null

    override fun install(entry: Entry, enabled: Boolean, approved: PluginGuard.Approved, done: (Boolean) -> Unit) {
        checkNotNull(restore).invoke(controller, entry.id, entry.version, entry.extension, entry.settings, enabled, approved,
            Utilities.Callback<Boolean> { ok -> AndroidUtilities.runOnUIThread { done(ok == true) } })
    }
}
