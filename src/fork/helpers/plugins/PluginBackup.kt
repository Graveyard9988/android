package desu.inugram.helpers.plugins

import desu.inugram.core.plugins.ObfuscationDetector
import desu.inugram.core.plugins.PluginAssetsParser
import desu.inugram.core.plugins.PluginInstalls
import desu.inugram.core.plugins.PluginManifest
import desu.inugram.core.plugins.PluginManifestParser
import desu.inugram.helpers.cloud.SettingsArchive
import desu.inugram.helpers.cloud.SettingsArchive.Plugin as Entry
import desu.inugram.helpers.plugins.io.PluginLocalStorage
import desu.inugram.helpers.update.PluginScanner
import desu.inugram.ui.settings.PluginInstallSheet
import desu.inugram.ui.settings.PluginScanSheet
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.BaseFragment
import ua.lezneve.pluginguard.PluginGuard
import ua.lezneve.pluginguard.PluginGuard.Decision
import java.io.File

internal object PluginBackup {
    internal interface Backend {
        fun export(): Sequence<Entry>
        fun available(entry: Entry): Boolean
        fun install(entry: Entry, enabled: Boolean, approved: PluginGuard.Approved, done: (Boolean) -> Unit)
    }

    private fun resolve(entry: Entry): Backend? =
        if (entry.engine == "inugram") JavaScript else ExternalEngines.pythonBackup?.takeIf { it.canRestore() }

    fun export(file: File): Boolean {
        val python = ExternalEngines.pythonBackup
        val plugins = ArrayList<Entry>()
        var left = SettingsArchive.MAX_TOTAL
        fun append(engine: Backend) {
            for (plugin in engine.export()) {
                left -= plugin.source.size + plugin.settings.toByteArray().size
                require(left >= 0 && plugins.size < SettingsArchive.MAX_PLUGINS)
                plugins.add(plugin)
            }
        }
        append(JavaScript)
        val count = plugins.size
        val pythonIncluded = python != null && runCatching { append(python) }.isSuccess
        if (!pythonIncluded) plugins.subList(count, plugins.size).clear()
        SettingsArchive.write(file, plugins)
        return pythonIncluded
    }

    class Review(
        val enabled: Boolean,
        val candidate: PluginGuard.Candidate,
        val result: PluginGuard.Result?,
        val manifest: PluginManifest?,
    ) {
        val label = when (result?.decision()) {
            Decision.BLOCK -> R.string.InuPluginScanBlocked
            Decision.NO_FINDINGS -> R.string.InuPluginScanClear
            Decision.REVIEW -> PluginScanSheet.riskLabel(result?.riskLevel()) ?: R.string.InuPluginScanReview
            else -> R.string.InuBackupUnchecked
        }
    }

    fun scan(plugins: List<Entry>, alive: () -> Boolean, show: (Entry, Review, Int?) -> Unit) {
        if (!alive()) return
        PluginManager.ensureLoaded()
        PluginScanner.ensure { ready ->
            var reportBudget = 8 * 1024 * 1024
            fun next(i: Int) {
                if (i == plugins.size || !alive()) return
                val entry = plugins[i]
                Utilities.globalQueue.postRunnable {
                    val engine = if (entry.engine == "inugram") PluginGuard.Engine.INU else PluginGuard.Engine.EXTERA
                    val candidate = PluginGuard.Candidate.fromBytes(entry.source, engine)
                    val manifest = if (engine == PluginGuard.Engine.INU) runCatching {
                        JavaScript.manifest(entry, entry.source.toString(Charsets.UTF_8))
                    }.getOrNull() else null
                    AndroidUtilities.runOnUIThread {
                        if (!alive()) return@runOnUIThread
                        fun deliver(scan: PluginGuard.Result?) {
                            if (!alive()) return
                            val result = scan?.takeIf { it.reportJson() != null }
                            val review = Review(entry.enabled, candidate, result, manifest)
                            val backend = resolve(entry)
                            val issue = when {
                                scan?.decision() == Decision.BLOCK -> R.string.InuPluginScanBlocked
                                backend == null -> R.string.InuBackupPythonSkipped
                                backend === JavaScript && manifest == null -> R.string.InuBackupPluginUnavailable
                                !runCatching { backend.available(entry) }.getOrDefault(false) -> R.string.InuBackupPluginUnavailable
                                (result?.reportJson()?.length ?: 0) > reportBudget -> R.string.InuBackupPluginUnavailable
                                else -> null
                            }
                            if (issue == null) {
                                reportBudget -= result?.reportJson()?.length ?: 0
                                entry.review = review
                            }
                            show(entry, review, issue)
                            next(i + 1)
                        }
                        if (ready) PluginGuard.scan(ApplicationLoader.applicationContext, candidate, ::deliver)
                        else deliver(null)
                    }
                }
            }
            next(0)
        }
    }

    fun restore(fragment: BaseFragment, selected: List<Entry>, done: (Int) -> Unit) {
        val plugins = ArrayList<Entry>()
        val remaining = selected.toMutableSet()
        fun schedule(entry: Entry) {
            if (!remaining.remove(entry)) return
            entry.review?.manifest?.let { manifest ->
                for (need in PluginDependencies.needs(manifest)) {
                    remaining.firstOrNull { it.engine == entry.engine && it.id == need.id }?.let(::schedule)
                }
            }
            plugins.add(entry)
        }
        selected.forEach(::schedule)
        var installed = 0
        fun next(i: Int) {
            if (fragment.isFinished || fragment.parentActivity == null) return
            if (i == plugins.size) return done(installed)
            val entry = plugins[i]
            val review = entry.review ?: return next(i + 1)
            val backend = resolve(entry) ?: return next(i + 1)
            if (!runCatching { backend.available(entry) }.getOrDefault(false)) return next(i + 1)
            Utilities.globalQueue.postRunnable {
                val source = if (entry.extension == "elyx" || entry.extension == "eaf") "" else entry.source.toString(Charsets.UTF_8)
                val manifest = review.manifest ?: PluginManifest(entry.id, null, entry.id, entry.version, null,
                    emptyMap(), null, emptyList(), null, null, emptyMap())
                val assets = runCatching { PluginAssetsParser.parse(source) }.getOrDefault(emptyList())
                val obfuscation = ObfuscationDetector.detect(source.substring(0, PluginAssetsParser.findFooter(source)))
                AndroidUtilities.runOnUIThread {
                    val context = fragment.parentActivity ?: return@runOnUIThread
                    if (fragment.isFinished) return@runOnUIThread
                    var accepted = false
                    val sheet = PluginInstallSheet(context, fragment, manifest, source, assets, obfuscation, null) { enable, approved ->
                        accepted = true
                        fun finish(ok: Boolean) {
                            if (ok) installed++
                            next(i + 1)
                        }
                        runCatching {
                            check(approved.matches(entry.source) && backend === resolve(entry) && backend.available(entry))
                            backend.install(entry, enable, approved, ::finish)
                        }.onFailure { finish(false) }
                    }
                    sheet.prepareRestore(review)
                    sheet.setOnDismissListener(android.content.DialogInterface.OnDismissListener {
                        if (!accepted) next(i + 1)
                    })
                    sheet.show()
                }
            }
        }
        next(0)
    }

    private object JavaScript : Backend {
        override fun export() = checkNotNull(PluginStore.installs()).asSequence().map { install ->
            val source = EntinyScanner.readSource(File(PluginStore.dir, install.file))
            val manifest = PluginManifestParser.parse(source)
            val store = File(PluginLocalStorage.pathFor(install.id))
            Entry("inugram", manifest.id ?: install.id, manifest.version, install.enabled, "inu.js",
                source.toByteArray(), if (store.exists()) EntinyScanner.readSource(store) else "{}")
        }

        fun manifest(entry: Entry, source: String): PluginManifest {
            val manifest = PluginManifestParser.parse(source)
            require(if (manifest.id != null) manifest.id == entry.id else PluginInstalls.isValidId(entry.id))
            require(manifest.version == entry.version && source.toByteArray().contentEquals(entry.source))
            require(PluginManager.incompatibility(manifest, checkDependencies = false) == null)
            return manifest
        }

        override fun available(entry: Entry) = PluginManager.isSupported && PluginStore.findUnloaded(entry.id) == null &&
            PluginManager.plugins().none { it.manifest.id == entry.id || it.id == entry.id }

        override fun install(entry: Entry, enabled: Boolean, approved: PluginGuard.Approved, done: (Boolean) -> Unit) {
            val source = approved.inuSource()
            if (PluginManager.plugins().any { it.source == source }) return done(false)
            val result = PluginManager.import(approved, enabled = false) as? PluginManager.ImportResult.Installed
                ?: return done(false)
            val plugin = result.plugin
            val saved = runCatching { File(PluginLocalStorage.pathFor(plugin.id)).writeText(entry.settings) }.isSuccess
            if (!saved) PluginManager.remove(plugin)
            else if (enabled) PluginManager.setEnabled(plugin, true)
            done(saved)
        }
    }
}
