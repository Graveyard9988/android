package desu.inugram.helpers.plugins

import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.PillTransfers
import desu.inugram.helpers.SafeModeHelper
import desu.inugram.helpers.update.EnginePackRepository
import desu.inugram.helpers.update.InuExternalRuntime
import desu.inugram.helpers.update.PluginEngine
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.DispatchQueue
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.util.EnumMap

internal object ExternalEngines {
    interface PythonHost {
        fun start(loader: ClassLoader, complete: (Boolean) -> Unit)
        fun stop()
        fun enabled(): Boolean
        fun settings(fragment: BaseFragment)
        fun devCommand(command: String, id: String?, file: java.io.File?, reply: (org.json.JSONObject) -> Unit)

        // entiny: defaults let the app build against an engine bridge that predates these
        fun plugins(): List<Plugin> = emptyList()
        fun install(activity: android.app.Activity, file: java.io.File): Boolean = false
    }

    enum class Phase {
        MISSING, INSTALLED, CHECKING, DOWNLOADING, STARTING, RESTART, UNAVAILABLE, FAILED, REMOVE,
    }

    data class Status(val phase: Phase, val progress: Int = 0) {
        val busy get() = phase == Phase.CHECKING || phase == Phase.DOWNLOADING ||
            phase == Phase.STARTING || phase == Phase.REMOVE
    }

    private val queue by lazy { DispatchQueue("entinyEnginePacks") }
    private val statuses = EnumMap<PluginEngine, Status>(PluginEngine::class.java)
    private val repository get() = InuExternalRuntime.repository
    private var python: PythonHost? = null
    @Volatile var pythonBackup: PythonPluginBackup? = null
        private set
    private val failures = EnumMap<PluginEngine, String>(PluginEngine::class.java)
    private var availableUpdates = emptySet<PluginEngine>()
    private var checkingUpdates = false

    fun bind(host: PythonHost) {
        if (python != null || !BuildConfig.INU_EXTERNAL_ENGINES) return
        python = host
        PluginManager.addOnChangedListener(ExteraPlugins::invalidate)
        repository?.let { store -> queue.postRunnable { store.cleanup() } }
        val engine = PluginEngine.EXTERA
        labelInterruptedStart(engine)
        if (InuConfig.PYTHON_PLUGINS.value && !SafeModeHelper.isActive && !PluginManager.safeMode &&
            status(engine).phase == Phase.INSTALLED) activate(engine)
    }

    fun restoreInu() {
        if (!BuildConfig.INU_EXTERNAL_ENGINES || SafeModeHelper.isActive || PluginManager.safeMode) return
        val engine = PluginEngine.INUGRAM
        labelInterruptedStart(engine)
        update(engine, Phase.STARTING)
        EngineDispatch.scheduler.postRunnable {
            val result = runCatching { QuickJs.ensureLoaded() }
            AndroidUtilities.runOnUIThread {
                result.fold({ update(engine, Phase.INSTALLED) }, { failed(engine, it) })
            }
        }
    }

    fun supported(engine: PluginEngine) = repository != null && !SafeModeHelper.isActive && !PluginManager.safeMode &&
        (engine != PluginEngine.EXTERA || python != null)

    fun status(engine: PluginEngine): Status = statuses.getOrPut(engine) {
        val store = repository
        Status(when {
            store == null -> Phase.UNAVAILABLE
            !store.installed(engine) -> Phase.MISSING
            store.marker(engine).exists() -> Phase.FAILED
            else -> Phase.INSTALLED
        })
    }

    fun failure(engine: PluginEngine): String? {
        if (status(engine).phase != Phase.FAILED) return null
        return failures[engine] ?: markerText(engine)
    }

    private fun markerText(engine: PluginEngine): String? = repository?.marker(engine)
        ?.let { runCatching { it.readText() }.getOrNull() }?.takeIf { it.isNotEmpty() }

    // entiny: a marker still empty before a start was left by a crash or kill
    private fun labelInterruptedStart(engine: PluginEngine) {
        val marker = repository?.marker(engine) ?: return
        if (marker.exists() && marker.length() == 0L) runCatching { marker.writeText("Previous start did not finish") }
    }

    fun enabled(engine: PluginEngine): Boolean = when (engine) {
        PluginEngine.INUGRAM -> PluginManager.isEngineEnabled()
        PluginEngine.EXTERA -> python?.enabled() == true
    }

    fun pythonSettings(fragment: BaseFragment) {
        val host = python
        val layout = fragment.parentLayout ?: return
        if (layout.lastFragment !== fragment || fragment.isPaused) return
        val error = try {
            if (host == null || !host.enabled()) {
                R.string.InuPythonSettingsNotReady
            } else {
                host.settings(fragment)
                // entiny: the bridge logs reflection failures and returns normally.
                R.string.InuPythonSettingsFailed
            }
        } catch (e: Exception) {
            FileLog.e(e)
            R.string.InuPythonSettingsFailed
        } catch (e: LinkageError) {
            FileLog.e(e)
            R.string.InuPythonSettingsFailed
        }
        AndroidUtilities.runOnUIThread {
            if (fragment.parentLayout === layout && layout.lastFragment === fragment &&
                !fragment.isPaused && fragment.parentActivity != null
            ) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(error)).show()
            }
        }
    }

    fun pythonPlugins(): List<Plugin> = runCatching { python?.plugins() }.getOrElse {
        FileLog.e(it)
        null
    }.orEmpty()

    fun installPython(activity: android.app.Activity, file: java.io.File) = python?.install(activity, file) == true

    fun pythonDev() = python?.takeIf {
        InuConfig.PLUGINS_DEV_MODE.value && supported(PluginEngine.EXTERA) &&
            status(PluginEngine.EXTERA).phase == Phase.INSTALLED && it.enabled()
    }

    fun hasUpdate(engine: PluginEngine) = engine in availableUpdates && status(engine).phase == Phase.INSTALLED

    fun refreshUpdates() {
        val store = repository ?: return
        if (checkingUpdates) return
        val installed = PluginEngine.entries.filterTo(mutableSetOf()) {
            supported(it) && status(it).phase in setOf(Phase.INSTALLED, Phase.STARTING) && store.installed(it)
        }
        if (installed.isEmpty()) return
        checkingUpdates = true
        queue.postRunnable {
            val found = runCatching { store.availableUpdates(installed) }.getOrDefault(emptySet())
            AndroidUtilities.runOnUIThread {
                checkingUpdates = false
                val current = found.filterTo(mutableSetOf()) {
                    status(it).phase == Phase.INSTALLED || status(it).phase == Phase.STARTING
                }
                if (availableUpdates != current) {
                    availableUpdates = current
                    PluginManager.notifyChanged()
                }
            }
        }
    }

    fun discover(engine: PluginEngine, restart: () -> Unit, show: (EnginePackRepository.Offer?) -> Unit) {
        val store = repository ?: return
        val old = status(engine)
        if (!supported(engine) || old.busy || old.phase == Phase.RESTART) return
        val updating = old.phase == Phase.INSTALLED
        val retrying = old.phase == Phase.FAILED && store.installed(engine)
        update(engine, Phase.CHECKING)
        queue.postRunnable {
            val result = runCatching {
                if (updating) store.discoverUpdate(engine) else store.discover(engine)
            }
            // entiny: retry the installed pack instead of downloading it again, unless a newer one is out
            val latest = result.getOrNull()?.entry?.sha256
            val stage = if (retrying && (latest == null || latest == store.installedDigest(engine))) {
                runCatching { store.installedStage(engine) }.onFailure(FileLog::e).getOrNull()
            } else null
            val cleared = stage != null && store.marker(engine).let { !it.exists() || it.delete() }
            if (!cleared) stage?.root?.deleteRecursively()
            AndroidUtilities.runOnUIThread {
                if (stage != null && cleared) {
                    retry(engine, stage, restart)
                    return@runOnUIThread
                }
                result.fold({
                    if (updating && it.upToDate) availableUpdates -= engine
                    update(engine, old.phase)
                    show(it)
                }, {
                    if (updating) {
                        updateFailed(engine, it)
                        show(null)
                    } else failed(engine, it)
                })
            }
        }
    }

    private fun retry(engine: PluginEngine, stage: EnginePackRepository.Stage, restart: () -> Unit) {
        if (InuExternalRuntime.inUse(engine)) {
            queue.postRunnable { stage.root.deleteRecursively() }
            enableOnNextStart(engine)
            update(engine, Phase.RESTART)
            restart()
        } else {
            activate(engine, stage)
        }
    }

    // entiny: a failed start switches the engine off, so a restart would otherwise leave it off
    private fun enableOnNextStart(engine: PluginEngine) {
        when (engine) {
            PluginEngine.INUGRAM -> InuConfig.PLUGINS_ENABLED.value = true
            PluginEngine.EXTERA -> InuConfig.PYTHON_PLUGINS.value = true
        }
    }

    fun install(offer: EnginePackRepository.Offer, updated: (Phase) -> Unit) {
        val engine = offer.entry.engine
        val store = repository ?: return
        val old = status(engine)
        val updating = offer.current != null
        if (old.busy || old.phase == Phase.RESTART || !supported(engine) || offer.upToDate) return
        if (updating != (old.phase == Phase.INSTALLED)) return
        update(engine, Phase.DOWNLOADING)
        queue.postRunnable {
            val result = runCatching {
                val stage = store.install(offer) { percent ->
                    AndroidUtilities.runOnUIThread { update(engine, Phase.DOWNLOADING, percent) }
                }
                if (!updating) {
                    val marker = store.marker(engine)
                    check(!marker.exists() || marker.delete())
                }
                stage
            }
            AndroidUtilities.runOnUIThread {
                result.fold({ stage ->
                    val inUse = InuExternalRuntime.inUse(engine)
                    if (inUse || updating) {
                        queue.postRunnable {
                            if (!inUse) store.prune(engine, stage)
                            stage.root.deleteRecursively()
                        }
                        val phase = if (inUse) Phase.RESTART else Phase.INSTALLED
                        if (!updating) enableOnNextStart(engine)
                        update(engine, phase)
                        updated(phase)
                    } else {
                        activate(engine, stage)
                    }
                }, {
                    if (updating) {
                        updateFailed(engine, it)
                        updated(Phase.FAILED)
                    } else failed(engine, it)
                })
            }
        }
    }

    fun toggle(engine: PluginEngine) {
        if (status(engine).phase != Phase.INSTALLED) return
        if (enabled(engine)) {
            disable(engine)
            PluginManager.notifyChanged()
        } else if (supported(engine)) {
            activate(engine)
        }
    }

    private fun activate(engine: PluginEngine, installed: EnginePackRepository.Stage? = null) {
        val store = repository ?: return
        if (!supported(engine)) {
            installed?.let { queue.postRunnable { it.root.deleteRecursively() } }
            update(engine, Phase.INSTALLED)
            return
        }
        update(engine, Phase.STARTING)
        queue.postRunnable {
            val result = runCatching {
                if (engine == PluginEngine.INUGRAM) {
                    if (installed != null) InuExternalRuntime.activateInu(installed)
                    QuickJs.ensureLoaded()
                    null
                } else {
                    InuExternalRuntime.loadExtera(ApplicationLoader.applicationContext, installed)
                }
            }
            AndroidUtilities.runOnUIThread {
                result.fold({ loader ->
                    try {
                        if (engine == PluginEngine.INUGRAM) {
                            PluginManager.enableInstalledEngine()
                            update(engine, Phase.INSTALLED)
                        } else {
                            checkNotNull(python).start(checkNotNull(loader)) { ok ->
                                AndroidUtilities.runOnUIThread {
                                    if (ok && (!store.marker(engine).exists() || store.marker(engine).delete())) {
                                        pythonBackup = runCatching { PythonPluginBackup(checkNotNull(loader)) }.getOrNull()
                                        update(engine, Phase.INSTALLED)
                                        PluginDevServer.sync(ApplicationLoader.applicationContext)
                                    } else {
                                        failed(engine, IllegalStateException("Extera startup failed"))
                                    }
                                }
                            }
                        }
                    } catch (error: Throwable) {
                        failed(engine, error)
                    }
                }, { failed(engine, it) })
            }
        }
    }

    private fun disable(engine: PluginEngine) {
        when (engine) {
            PluginEngine.INUGRAM -> {
                if (PluginManager.isEngineEnabled()) PluginManager.toggleEngine()
                InuConfig.PLUGINS_ENABLED.value = false
            }
            PluginEngine.EXTERA -> {
                pythonBackup = null
                python?.stop()
                InuConfig.PYTHON_PLUGINS.value = false
            }
        }
    }

    fun remove(engine: PluginEngine) {
        val store = repository ?: return
        if (status(engine).busy) return
        disable(engine)
        val active = InuExternalRuntime.inUse(engine)
        if (engine == PluginEngine.INUGRAM) InuExternalRuntime.forgetInu()
        update(engine, Phase.REMOVE)
        queue.postRunnable {
            val result = runCatching { store.remove(engine, active) }
            AndroidUtilities.runOnUIThread {
                result.fold({ update(engine, if (active) Phase.RESTART else Phase.MISSING) }, { failed(engine, it) })
            }
        }
    }

    private fun updateFailed(engine: PluginEngine, error: Throwable) {
        FileLog.e(error)
        update(engine, Phase.INSTALLED)
    }

    private fun failed(engine: PluginEngine, error: Throwable) {
        val cause = generateSequence(error) { it.cause }.last()
        FileLog.e(cause)
        var reason = "${cause.javaClass.simpleName}: ${cause.message.orEmpty()}".take(300)
        if (status(engine).phase == Phase.STARTING) {
            // entiny: a marker that already has text is from the first attempt, which explains more than this one
            val earlier = markerText(engine)
            if (earlier != null) reason = earlier
            else repository?.marker(engine)?.takeIf { it.exists() }?.let { runCatching { it.writeText(reason) } }
            disable(engine)
        }
        failures[engine] = reason
        update(engine, if (error is EnginePackRepository.Unavailable) Phase.UNAVAILABLE else Phase.FAILED)
    }

    private fun update(engine: PluginEngine, phase: Phase, progress: Int = 0) {
        if (phase == Phase.REMOVE || phase == Phase.RESTART || phase == Phase.FAILED || phase == Phase.MISSING) {
            availableUpdates -= engine
        }
        statuses[engine] = Status(phase, progress)
        PillTransfers.update(engine, progress.takeIf { phase == Phase.DOWNLOADING })
        PluginManager.notifyChanged()
    }
}
