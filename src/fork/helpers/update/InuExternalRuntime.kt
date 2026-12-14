package desu.inugram.helpers.update

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Base64
import dalvik.system.DexClassLoader
import desu.inugram.core.engines.EngineArchive
import desu.inugram.helpers.SafeModeHelper
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import java.io.File
import java.io.FileOutputStream

internal object InuExternalRuntime {
    private val lock = Any()
    @Volatile private var active: File? = null
    @Volatile private var inuStarted = false
    @Volatile private var inuCandidate: Boolean? = null
    @Volatile private var python: ClassLoader? = null
    @Volatile private var pythonAttempted = false
    private var prepared: EnginePackRepository.Stage? = null

    val archive by lazy {
        val abi = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS.firstOrNull() else Build.SUPPORTED_32_BIT_ABIS.firstOrNull()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            abi != (if (Process.is64Bit()) "arm64-v8a" else "armeabi-v7a")) null else EngineArchive(abi)
    }

    val supported: Boolean get() = archive != null

    val repository by lazy {
        if (!BuildConfig.INU_EXTERNAL_ENGINES || !supported) return@lazy null
        val configured = BuildConfig.INU_ENGINE_PUBLIC_KEY
        if (configured.isBlank()) return@lazy null
        val key = runCatching { Base64.decode(configured, Base64.DEFAULT) }.getOrNull() ?: return@lazy null
        if (key.size !in 1..160) return@lazy null
        val context = ApplicationLoader.applicationContext ?: return@lazy null
        if (!SafeModeHelper.isMainProcess(context)) return@lazy null
        EnginePackRepository(context, key, BuildConfig.INU_ENGINE_HOST_BUILD, checkNotNull(archive).abi)
    }

    fun hasCandidate(): Boolean {
        inuCandidate?.let { return it }
        val store = repository ?: return false
        return synchronized(lock) {
            inuCandidate ?: (store.installed(PluginEngine.INUGRAM) && !store.marker(PluginEngine.INUGRAM).exists())
                .also { inuCandidate = it }
        }
    }

    fun forgetInu() {
        inuCandidate = false
    }

    private fun begin(marker: File) {
        check(marker.createNewFile()) { "Previous engine startup did not complete" }
        FileOutputStream(marker).use { it.fd.sync() }
    }

    fun activateInu(stage: EnginePackRepository.Stage) = synchronized(lock) {
        prepared = stage
        inuCandidate = true
        try {
            load { System.load(it) }
        } finally {
            prepared = null
        }
    }

    fun load(loadLibrary: (String) -> Unit) = synchronized(lock) {
        if (inuStarted || active != null && !hasCandidate()) return@synchronized
        check(hasCandidate())
        val repository = checkNotNull(this.repository)
        val failedBoot = repository.marker(PluginEngine.INUGRAM)
        try {
            begin(failedBoot)
            val verified = prepared ?: repository.installedInuStage()
            val stage = File(verified.root, checkNotNull(archive).nativePath)
            if (active == null) {
                loadLibrary(File(stage, "libinu_native.so").absolutePath)
                active = stage
            }
            check(failedBoot.delete())
            inuStarted = true
            repository.prune(PluginEngine.INUGRAM, verified)
        } catch (error: Throwable) {
            inuCandidate = false
            throw error
        }
    }

    fun loadExtera(context: Context, installed: EnginePackRepository.Stage?): ClassLoader {
        python?.let { return it }
        val store = checkNotNull(repository)
        val engine = PluginEngine.EXTERA
        val verified = installed ?: store.installedStage(engine)
        val stage = verified.root
        val libraries = File(stage, checkNotNull(archive).nativePath)
        val dex = listOf("classes.dex", "classes2.dex").joinToString(File.pathSeparator) {
            File(stage, "dex/$it").absolutePath
        }
        begin(store.marker(engine))
        pythonAttempted = true
        val loader = DexClassLoader(dex, context.codeCacheDir.absolutePath, libraries.absolutePath, context.classLoader)
        val platform = Class.forName("app.exteraless.plugins.runtime.PackAndroidPlatform", false, loader)
        check(platform.classLoader === loader)
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = loader
        try {
            platform.getMethod("start", Context::class.java, File::class.java, String::class.java, String::class.java)
                .invoke(null, context, stage, verified.entry.sha256, checkNotNull(archive).abi)
            synchronized(lock) {
                if (active == null) {
                    System.load(File(libraries, "libinu_native.so").absolutePath)
                    active = libraries
                }
            }
            store.prune(engine, verified)
            python = loader
            return loader
        } finally {
            thread.contextClassLoader = previous
        }
    }

    fun inUse(engine: PluginEngine): Boolean = when (engine) {
        PluginEngine.INUGRAM -> inuStarted
        PluginEngine.EXTERA -> pythonAttempted
    }

    fun hookInitFailure(): String {
        // entiny: Rust initializes ShadowHook directly, so its Java status field stays unset.
        val code = runCatching {
            Class.forName("com.bytedance.shadowhook.ShadowHook").getDeclaredMethod("nativeGetInitErrno")
                .apply { isAccessible = true }.invoke(null) as Int
        }.getOrNull()
        return if (code == null || code == 0) "nativeInit" else "ShadowHook #$code"
    }

    fun activeHookLibraries(): List<File> = synchronized(lock) {
        val stage = checkNotNull(active)
        // entiny: ShadowHook must open libshadowhook_nothing.so itself during initialization.
        listOf("libshadowhook.so", "liblsplant.so").map { File(stage, it) }
    }
}
