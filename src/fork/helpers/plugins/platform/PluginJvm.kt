package desu.inugram.helpers.plugins.platform

import desu.inugram.helpers.plugins.tl.TlAliases
import android.util.Base64
import dalvik.system.DexClassLoader
import desu.inugram.core.plugins.PluginRefusal
import desu.inugram.core.plugins.PluginWire
import desu.inugram.core.plugins.PluginWire.refuse
import desu.inugram.helpers.plugins.JvmListener
import desu.inugram.helpers.plugins.PluginSession
import desu.inugram.helpers.plugins.QuickJs
import desu.inugram.helpers.plugins.SessionResource
import desu.inugram.helpers.plugins.io.PluginPaths
import java.io.File
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.telegram.tgnet.TLObject
import org.telegram.ui.LaunchActivity

private const val XPOSED_PREFIX = "de.robv.android.xposed."

private class PluginDexLoader(path: String, parent: ClassLoader) : DexClassLoader(path, null, null, parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (name.startsWith(XPOSED_PREFIX)) findOwn(name)?.let { return it }
        return super.loadClass(name, resolve)
    }

    fun findOwn(name: String): Class<*>? {
        // entiny: findLoadedClass also returns host classes this loader initiated, so only its own are taken.
        findLoadedClass(name)?.let { if (it.classLoader === this) return it }
        return try { findClass(name) } catch (_: ClassNotFoundException) { null }
    }
}

object PluginJvm : SessionResource {
    private object Native {
        external fun nativeCallNonvirtual(
            method: Method,
            descriptor: String,
            params: Array<Class<*>>,
            receiver: Any,
            args: Array<Any?>,
        ): Any?
    }

    const val OP_CLASS = 0
    const val OP_RUNNABLE = 10
    const val OP_LOAD_DEX = 11
    const val OP_CURRENT_FRAGMENT = 13
    const val OP_CURRENT_ACTIVITY = 14
    const val OP_ROUTINE = 16
    const val OP_XPOSED_ROUTINE = 17
    const val OP_PREPARE_CLASS = 18
    const val OP_LOAD_CLASS = 20
    const val OP_CANCEL_CLASS = 21
    const val OP_FROM_TL = 22
    const val OP_TO_TL = 23
    const val OP_BUNDLE_METHOD = 15

    const val RESOLVE_METHODS = 0
    const val RESOLVE_CONSTRUCTORS = 1
    const val RESOLVE_FIELD = 2
    const val RESOLVE_MEMBER = 3

    const val GRANT = "unsafe.jvm"
    const val VALUE_LIMIT_BYTES = 1024 * 1024
    const val DEX_LIMIT_BYTES = 8L * 1024 * 1024

    internal const val ENGINE_PACKAGE = "desu.inugram.helpers.plugins."

    internal fun isEnginePackage(name: String): Boolean = name.startsWith(ENGINE_PACKAGE)

    private const val ROOT = "inu_plugin_dex"

    private const val KIND_CLASS = 'C'
    private const val KIND_OBJECT = 'O'
    private const val KIND_METHOD = 'M'
    private const val KIND_CONSTRUCTOR = 'K'
    private const val KIND_FIELD = 'F'

    interface AppScreen {
        fun currentFragment(): Any?
        fun currentActivity(): Any?
    }

    private object LiveAppScreen : AppScreen {
        override fun currentFragment(): Any? = LaunchActivity.getSafeLastFragment()
        override fun currentActivity(): Any? = LaunchActivity.instance?.takeIf { !it.isFinishing }
    }

    fun listenerFor(session: PluginSession, screen: AppScreen = LiveAppScreen): JvmListener? =
        if (session.permissions.has(GRANT)) Session(session, screen) else null

    fun objectAt(engine: QuickJs, handle: Long): Any? = (engine.listener?.jvm as? Session)?.objectAt(handle)

    override fun detach(session: PluginSession) {
        (session.engine.listener?.jvm as? Session)?.close()
    }

    fun dexDir(installId: String): File = PluginPaths.scopedFile(installId, ROOT)

    fun wipe(installId: String) = PluginPaths.wipe(installId, ::dexDir)

    fun sweepOrphans(live: Set<String>) = PluginPaths.sweepOrphans(ROOT, live) { it }

    internal interface ValueBridge {
        fun memberAt(target: Long): Member
        fun classAt(target: Long): Class<*>
        fun decode(wire: String): Any?
        fun encode(value: Any?): String
        fun release(wire: String)
    }

    internal fun bridgeFor(engine: QuickJs): ValueBridge? = engine.listener?.jvm as? ValueBridge

    internal fun releaseUntaken(engine: QuickJs, wires: List<String>) {
        val bridge = bridgeFor(engine) ?: return
        for (wire in wires) runCatching { bridge.release(wire) }
    }

    private fun checkValueSize(what: String, size: Int) {
        if (size <= VALUE_LIMIT_BYTES) return
        throw PluginRefusal(
            PluginWire.encodePluginError(
                "quota-exceeded",
                "jvm: $what is $size bytes, over the $VALUE_LIMIT_BYTES this bridge carries",
                usage = size.toLong(),
                quota = VALUE_LIMIT_BYTES.toLong(),
            )
        )
    }

    private fun checkStringSize(what: String, value: String) {
        if (value.length <= VALUE_LIMIT_BYTES / 3) return
        checkValueSize(what, value.toByteArray(Charsets.UTF_8).size)
    }

    internal class Session(val session: PluginSession, private val screen: AppScreen) :
        JvmListener, ValueBridge {
        private val stateLock = Any()
        private val nextTicket = AtomicLong(1)
        private val loaders = ArrayList<ClassLoader>()
        private var dexCount = 0
        private val routinees = ArrayList<java.lang.ref.WeakReference<PluginJvmRoutine>>()
        private val definedClasses = ArrayList<PluginJvmClass.Definition>()
        private val pendingClasses = HashMap<Long, PluginJvmClass.Prepared>()

        private fun ownXposedClass(candidates: List<ClassLoader>, name: String): Class<*>? {
            if (!name.startsWith(XPOSED_PREFIX)) return null
            for (loader in candidates) if (loader is PluginDexLoader) loader.findOwn(name)?.let { return it }
            return null
        }

        @Volatile
        internal var live = true
            private set

        override fun jvm(op: Int, target: Long, name: String, args: Array<String>): String = try {
            if (!live) expired() else handle(op, target, name, args)
        } catch (e: PluginRefusal) {
            e.wire
        } catch (e: InvocationTargetException) {
            PluginWire.encodeError(PluginJvmReflection.describe(e.cause ?: e))
        } catch (e: Throwable) {
            PluginWire.encodeError("jvm: ${PluginJvmReflection.describe(e)}")
        }

        private fun handle(op: Int, target: Long, name: String, args: Array<String>): String = when (op) {
            OP_CLASS -> {
                checkName(name)
                encodeValue(classFor(name))
            }
            OP_RUNNABLE -> mintRunnable(args)
            OP_PREPARE_CLASS -> prepareClass(name, args)
            OP_LOAD_CLASS -> loadPreparedClass(target, args)
            OP_CANCEL_CLASS -> {
                synchronized(stateLock) { pendingClasses.remove(target) }?.close()
                PluginWire.encodeNull()
            }
            OP_ROUTINE -> createRoutine(name, args)
            OP_XPOSED_ROUTINE -> {
                if (!session.permissions.has("unsafe.xposed")) refuse("not-granted", "xposed routine requires unsafe.xposed", "unsafe.xposed")
                createRoutine(name, args, hookMode = true)
            }
            OP_LOAD_DEX -> loadDex(name, args)
            OP_CURRENT_FRAGMENT -> encodeValue(screen.currentFragment())
            OP_CURRENT_ACTIVITY -> encodeValue(screen.currentActivity())
            OP_BUNDLE_METHOD -> encodeValue(PluginJvmReflection.bundleMethod(at(target)))
            OP_FROM_TL -> encodeValue(session.tl.objectFromWire(name, allowReadOnly = true))
            OP_TO_TL -> {
                val value = at(target) as? TLObject
                    ?: refuse("invalid-argument", "jvm: that handle is not a TLObject")
                session.tl.mintWireForPlugin(value, readOnly = false)
            }
            else -> PluginWire.encodeError("jvm: unknown op $op")
        }

        private fun prepareClass(name: String, args: Array<String>): String {
            val previousLoaders = synchronized(stateLock) {
                if (definedClasses.size + pendingClasses.size >= 128) refuse("quota-exceeded", "defineClass: at most 128 classes per engine")
                loaders.toList()
            }
            val parent = object : ClassLoader(PluginJvm::class.java.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> =
                    ownXposedClass(previousLoaders, name) ?: super.loadClass(name, resolve)

                override fun findClass(name: String): Class<*> {
                    for (loader in previousLoaders) {
                        try { return Class.forName(name, false, loader) } catch (_: ClassNotFoundException) {}
                    }
                    throw ClassNotFoundException(name)
                }
            }
            val prepared = try {
                PluginJvmClass.prepare(name, args.map(::decodeArg), { type ->
                    // entiny: art rejects a class loader answering with another name, so the alias resolves out here
                    val found = try { Class.forName(type, false, parent) } catch (e: ClassNotFoundException) { TlAliases.resolve(type) ?: throw e }
                    found.also(::checkClass)
                }, parent, session.plugin.id) { callback, self, arguments ->
                    check(live && session.isCurrent()) { "defineClass: plugin has unloaded" }
                    val inputs = ArrayList<String>(1 + arguments.size)
                    try {
                        inputs.add(encodeValue(self))
                        arguments.forEach { inputs.add(encodeValue(it)) }
                        val result = session.engine.jvmMethod(callback, inputs[0], Array(arguments.size) { inputs[it + 1] })
                        if (result.startsWith("E")) throw IllegalStateException(result.substring(1))
                        readRoutineResult(result)
                    } finally {
                        for (wire in inputs) if (wire.startsWith("G")) session.engine.jvmRelease(wire.substring(2).toLong())
                    }
                }
            } catch (e: IllegalArgumentException) {
                refuse("invalid-argument", "defineClass: ${e.message}")
            }
            val ticket = nextTicket.getAndIncrement()
            val metadata = prepared.getMetadata(ticket)
            if (metadata.length > VALUE_LIMIT_BYTES / 3 && metadata.toByteArray(Charsets.UTF_8).size > VALUE_LIMIT_BYTES) {
                prepared.close()
                refuse("quota-exceeded", "defineClass: normalized metadata exceeds 1 MB")
            }
            synchronized(stateLock) {
                if (!live) {
                    prepared.close()
                    expired()
                }
                pendingClasses[ticket] = prepared
            }
            return PluginWire.encodeString(metadata)
        }

        private fun loadPreparedClass(target: Long, args: Array<String>): String {
            val prepared = synchronized(stateLock) { pendingClasses.remove(target) } ?: expired()
            try {
                require(args.size == 1) { "expected class DEX bytes" }
                val bytes = decodeArg(args[0]) as? ByteArray ?: throw IllegalArgumentException("expected class DEX bytes")
                val defined = prepared.load(bytes)
                val accepted = synchronized(stateLock) {
                    if (!live) false else {
                        definedClasses.add(defined)
                        defined.type.classLoader?.let { loaders.add(it) }
                        true
                    }
                }
                if (!accepted) {
                    defined.close()
                    expired()
                }
                return encodeValue(defined.type)
            } catch (error: Throwable) {
                prepared.close()
                throw error
            }
        }

        fun objectAt(handle: Long): Any? = if (live) session.engine.jvmObjectAt(handle) else null

        fun close() {
            live = false
            val closedDefined: List<PluginJvmClass.Definition>
            val closedPending: List<PluginJvmClass.Prepared>
            val closedRoutinees: List<java.lang.ref.WeakReference<PluginJvmRoutine>>
            val closedLoaders: List<ClassLoader>
            synchronized(stateLock) {
                closedDefined = ArrayList(definedClasses)
                definedClasses.clear()
                closedPending = ArrayList(pendingClasses.values)
                pendingClasses.clear()
                closedRoutinees = ArrayList(routinees)
                routinees.clear()
                closedLoaders = ArrayList(loaders)
                loaders.clear()
            }
            closedDefined.forEach { it.close() }
            closedPending.forEach { it.close() }
            for (routine in closedRoutinees) routine.get()?.close()
            PluginJvmReflection.evictClassLoaders(closedLoaders)
            session.engine.jvmCloseHandles()
        }

        override fun jvmResolve(target: Any, name: String, mode: Int): Array<Any?> = try {
            if (!live) expired()
            when (mode) {
                RESOLVE_METHODS -> {
                    val cls = target as? Class<*> ?: refuse("invalid-argument", "jvm: that handle is not a class")
                    val open = name.indexOf('(')
                    val simple = if (open < 0) name else name.substring(0, open)
                    val descriptor = if (open < 0) null else name.substring(open)
                    var candidates = PluginJvmReflection.cachedMethods(cls, simple)
                    if (descriptor != null) candidates = candidates.filter { it.descriptor == descriptor }
                    if (candidates.isEmpty()) refuse("not-found", "jvm: ${cls.name} has no method named $name")
                    methodsAnswer(cls, candidates)
                }
                RESOLVE_CONSTRUCTORS -> {
                    val cls = target as? Class<*> ?: refuse("invalid-argument", "jvm: that handle is not a class")
                    var candidates = PluginJvmReflection.getMemberTable(cls).constructors
                    if (name.isNotEmpty()) candidates = candidates.filter { it.descriptor == name }
                    if (candidates.isEmpty()) refuse("not-found", "jvm: ${cls.name} has no constructor $name")
                    methodsAnswer(cls, candidates)
                }
                RESOLVE_FIELD -> {
                    val cls = target as? Class<*> ?: refuse("invalid-argument", "jvm: that handle is not a class")
                    val field = PluginJvmReflection.cachedField(cls, name) ?: refuse("not-found", "jvm: ${cls.name} has no field named $name")
                    fieldAnswer(field)
                }
                RESOLVE_MEMBER -> when (target) {
                    is Field -> fieldAnswer(target)
                    is Executable -> methodsAnswer(target.declaringClass, listOf(PluginJvmReflection.MemberInfo(target)))
                    else -> refuse("invalid-argument", "jvm: that handle is not a method, constructor or field")
                }
                else -> refuse("internal", "jvm: unknown resolve mode $mode")
            }
        } catch (e: PluginRefusal) {
            arrayOf("E", e.wire)
        } catch (e: Throwable) {
            arrayOf("E", PluginWire.encodeError("jvm: ${PluginJvmReflection.describe(e)}"))
        }

        private fun findRefusal(member: Member): String? = try {
            checkMember(member)
            null
        } catch (e: PluginRefusal) {
            e.wire
        }

        private fun methodsAnswer(cls: Class<*>, candidates: List<PluginJvmReflection.MemberInfo>): Array<Any?> {
            val answer = arrayOfNulls<Any?>(2 + candidates.size * 6)
            answer[0] = "M"
            answer[1] = cls.name
            var offset = 2
            for (info in candidates) {
                val modifiers = info.member.modifiers
                answer[offset++] = info.member
                answer[offset++] = info.params
                answer[offset++] = info.descriptor
                answer[offset++] = Modifier.isStatic(modifiers)
                answer[offset++] = Modifier.isAbstract(modifiers)
                answer[offset++] = findRefusal(info.member)
            }
            return answer
        }

        private fun fieldAnswer(field: Field): Array<Any?> = arrayOf(
            "F",
            field.declaringClass.name,
            field,
            field.type,
            PluginJvmReflection.buildDescriptor(field.type),
            Modifier.isStatic(field.modifiers),
            Modifier.isFinal(field.modifiers),
            findRefusal(field),
            field.type.name,
            field.name,
        )

        private fun checkClass(cls: Class<*>) {
            var element = cls
            while (element.isArray) element = element.componentType!!
            if (element.isPrimitive || element == PluginDexLoader::class.java) return
            checkName(element.name)
        }

        private fun checkName(name: String) {
            if (isEnginePackage(name)) {
                refuse("forbidden", "jvm: $name is the plugin engine's own bridge and is never reachable")
            }
        }

        private fun checkMember(member: Member) {
            checkClass(member.declaringClass)
        }

        override fun memberAt(target: Long): Member {
            val member = at(target) as? Member
                ?: refuse("invalid-argument", "jvm: that handle is not a method or constructor")
            checkMember(member)
            return member
        }

        override fun classAt(target: Long): Class<*> =
            (at(target) as? Class<*> ?: refuse("invalid-argument", "jvm: that handle is not a class")).also { checkClass(it) }

        override fun decode(wire: String): Any? = decodeArg(wire)

        override fun encode(value: Any?): String = encodeValue(value)

        override fun release(wire: String) {
            val handle = wire.removePrefix("T")
            if (!handle.startsWith("G")) return
            handle.drop(2).toLongOrNull()?.let { session.engine.jvmRelease(it) }
        }

        private fun mint(value: Any, kind: Char): String {
            val id = session.engine.jvmMint(value, kind)
            if (id == 0L) expired()
            return "G$kind$id"
        }

        private fun expired(): Nothing =
            refuse("handle-expired", "jvm: that handle was released; a plugin's handles do not outlive it")

        private fun at(target: Long): Any = objectAt(target) ?: expired()

        private fun decodeArg(wire: String): Any? {
            if (wire.isEmpty()) refuse("invalid-argument", "jvm: empty argument wire")
            if (wire[0] == 'G') {
                val id = wire.substring(1).toLongOrNull()
                    ?: refuse("invalid-argument", "jvm: malformed handle argument")
                return at(id)
            }
            return when (val decoded = PluginWire.decode(wire)) {
                is PluginWire.Value.Null -> null
                is PluginWire.Value.Str -> decoded.value.also { checkStringSize("a string argument", it) }
                is PluginWire.Value.IntNum -> decoded.value
                is PluginWire.Value.DoubleNum -> decoded.value
                is PluginWire.Value.Bool -> decoded.value
                is PluginWire.Value.Bytes -> Base64.decode(decoded.base64, Base64.NO_WRAP)
                else -> refuse("invalid-argument", "jvm: cannot pass $wire to java")
            }
        }

        private fun checkValue(value: Any?) {
            when (value) {
                null, is Boolean, is Byte, is Short, is Int, is Long, is Float, is Double, is Char -> {}
                is String -> checkStringSize("a string", value)
                is ByteArray -> checkValueSize("a byte[]", value.size)
                is Class<*> -> checkClass(value)
                is Member -> checkMember(value)
                else -> checkClass(value.javaClass)
            }
        }

        private fun encodeValue(value: Any?): String {
            checkValue(value)
            return encodeChecked(value)
        }

        private fun encodeChecked(value: Any?): String = when (value) {
            null -> PluginWire.encodeNull()
            is Boolean -> PluginWire.encodeBool(value)
            is Byte -> PluginWire.encodeInt(value.toLong())
            is Short -> PluginWire.encodeInt(value.toLong())
            is Int -> PluginWire.encodeInt(value.toLong())
            is Long -> PluginWire.encodeInt(value)
            is Float -> PluginWire.encodeDouble(value.toDouble())
            is Double -> PluginWire.encodeDouble(value)
            is Char -> PluginWire.encodeString(value.toString())
            is String -> PluginWire.encodeString(value)
            is ByteArray -> PluginWire.encodeBytes(Base64.encodeToString(value, Base64.NO_WRAP))
            is Class<*> -> mint(value, KIND_CLASS)
            is Method -> mint(value, KIND_METHOD)
            is java.lang.reflect.Constructor<*> -> mint(value, KIND_CONSTRUCTOR)
            is Field -> mint(value, KIND_FIELD)
            else -> mint(value, KIND_OBJECT)
        }

        private fun classFor(name: String): Class<*> {
            val currentLoaders = synchronized(stateLock) { loaders.toList() }
            ownXposedClass(currentLoaders, name)?.let { return it }
            for (loader in currentLoaders) {
                runCatching { return Class.forName(name, false, loader) }
            }
            return try {
                Class.forName(name, false, PluginJvm::class.java.classLoader)
            } catch (e: ClassNotFoundException) {
                TlAliases.resolve(name) ?: refuse("not-found", "jvm: no class named $name")
            } catch (e: LinkageError) {
                refuse("not-found", "jvm: $name did not load: ${PluginJvmReflection.describe(e)}")
            }
        }

        private fun findField(cls: Class<*>, name: String): Field {
            val field = PluginJvmReflection.cachedField(cls, name)
                ?: refuse("not-found", "jvm: ${cls.name} has no field named $name")
            checkMember(field)
            field.isAccessible = true
            return field
        }

        private fun writeField(field: Field, self: Any?, raw: Any?): Any? {
            if (Modifier.isFinal(field.modifiers)) {
                refuse("forbidden", "jvm: ${field.declaringClass.name}.${field.name} is final")
            }
            val value = PluginJvmReflection.convert(raw, field.type)
                ?: refuse("invalid-argument", "jvm: cannot assign that to a ${field.type.name}")
            field.set(self, value.value)
            return null
        }

        private inline fun bridged(block: () -> Any?): Any? {
            val result = try {
                block()
            } catch (e: InvocationTargetException) {
                throw e.cause ?: e
            }
            return checkedOperand(result)
        }

        private inline fun onMember(target: Any, block: (Class<*>, Any?) -> Any?): Any? = bridged {
            val cls = target as? Class<*> ?: target.javaClass
            checkClass(cls)
            block(cls, target.takeUnless { it is Class<*> })
        }

        internal fun getMember(target: Any, name: String): Any? =
            onMember(target) { cls, receiver -> findField(cls, name).get(receiver) }

        internal fun setMember(target: Any, name: String, value: Any?): Any? =
            onMember(target) { cls, receiver -> writeField(findField(cls, name), receiver, value) }

        internal fun callMember(target: Any, name: String, args: List<Any?>): Any? =
            onMember(target) { cls, receiver -> callMethod(cls, receiver, name, args) }

        internal fun createInstance(target: Any, args: List<Any?>): Any? = bridged { construct(target, args) }

        internal fun callSuper(target: Any, receiver: Any?, name: String, args: List<Any?>): Any? =
            bridged { callSuperMethod(target, receiver, name, args) }

        internal fun getElement(target: Any, index: Int): Any? = bridged { readElement(target, index) }

        internal fun setElement(target: Any, index: Int, value: Any?): Any? =
            bridged { writeElement(target, index, value) }

        internal fun getArrayLength(target: Any): Any? = bridged { arrayLength(target) }

        internal fun iterate(target: Any): Iterator<*> = try {
            openIterator(target)
        } catch (e: InvocationTargetException) {
            throw e.cause ?: e
        }

        private fun construct(target: Any, args: List<Any?>): Any {
            val info = when (target) {
                is Class<*> -> {
                    checkClass(target)
                    PluginJvmReflection.pick(
                        PluginJvmReflection.getMemberTable(target).constructors.filter { PluginJvmReflection.matches(it.params, args) },
                        "${target.name} constructor",
                        args,
                    )
                }
                is java.lang.reflect.Constructor<*> -> PluginJvmReflection.MemberInfo(target).also {
                    if (!PluginJvmReflection.matches(it.params, args)) {
                        refuse("invalid-argument", "jvm: ${target.declaringClass.name} does not take these arguments")
                    }
                }
                else -> refuse("invalid-argument", "routine: new expects a java class or constructor")
            }
            checkMember(info.member)
            val constructor = info.member as java.lang.reflect.Constructor<*>
            constructor.isAccessible = true
            return constructor.newInstance(*PluginJvmReflection.convertAll(info.params, args))
        }

        private fun arrayOperand(target: Any, what: String): Any =
            target.takeIf { it.javaClass.isArray }?.also { checkClass(it.javaClass) }
                ?: refuse("invalid-argument", "routine: $what expects a java array")

        private fun arrayLength(target: Any): Int =
            java.lang.reflect.Array.getLength(arrayOperand(target, "length"))

        private fun readElement(target: Any, index: Int): Any? =
            java.lang.reflect.Array.get(arrayOperand(target, "indexing"), index)

        private fun writeElement(target: Any, index: Int, value: Any?): Any? {
            val array = arrayOperand(target, "indexing")
            val component = array.javaClass.componentType!!
            val converted = PluginJvmReflection.convert(value, component)
                ?: refuse("invalid-argument", "jvm: cannot assign that to a ${component.name}")
            java.lang.reflect.Array.set(array, index, converted.value)
            return null
        }

        private fun openIterator(target: Any): Iterator<*> {
            checkClass(target.javaClass)
            if (target.javaClass.isArray) {
                val length = java.lang.reflect.Array.getLength(target)
                return object : Iterator<Any?> {
                    private var at = 0
                    override fun hasNext(): Boolean = at < length
                    override fun next(): Any? = java.lang.reflect.Array.get(target, at++)
                }
            }
            val iterable = target as? Iterable<*>
                ?: refuse("invalid-argument", "routine: for-of expects a java array or an Iterable")
            return iterable.iterator()
        }

        private fun callMethod(cls: Class<*>, self: Any?, name: String, args: List<Any?>): Any? {
            val info = resolve(cls, name, args, staticOnly = self == null)
            info.method.isAccessible = true
            return info.method.invoke(self, *PluginJvmReflection.convertAll(info.params, args))
        }

        private fun callSuperMethod(target: Any, receiver: Any?, name: String, args: List<Any?>): Any? {
            val cls = target as? Class<*> ?: refuse("invalid-argument", "routine: callSuper expects a java class")
            checkClass(cls)
            if (receiver == null) refuse("invalid-argument", "jvm: callSuper needs a java object to call on")
            if (!cls.isInstance(receiver)) refuse("invalid-argument", "jvm: that receiver is not an instance of ${cls.name}")
            val parent = cls.superclass ?: refuse("invalid-argument", "jvm: ${cls.name} has no superclass")
            val info = resolve(parent, name, args, staticOnly = false)
            val method = info.method
            val converted = PluginJvmReflection.convertAll(info.params, args)
            if (Modifier.isStatic(method.modifiers)) {
                method.isAccessible = true
                return method.invoke(null, *converted)
            }
            if (Modifier.isAbstract(method.modifiers)) {
                refuse(
                    "invalid-argument",
                    "jvm: ${parent.name}.${method.name}${info.descriptor} is abstract, so there is no super implementation to call",
                )
            }
            return Native.nativeCallNonvirtual(method, info.descriptor, info.params, receiver, converted)
        }

        private fun resolve(cls: Class<*>, name: String, args: List<Any?>, staticOnly: Boolean): PluginJvmReflection.MemberInfo {
            val open = name.indexOf('(')
            val simple = if (open < 0) name else name.substring(0, open)
            val descriptor = if (open < 0) null else name.substring(open)
            var candidates = PluginJvmReflection.cachedMethods(cls, simple)
            if (staticOnly) candidates = candidates.filter { Modifier.isStatic(it.member.modifiers) }
            if (descriptor != null) {
                candidates = candidates.filter { it.descriptor == descriptor }
                if (candidates.isEmpty()) refuse("not-found", "jvm: ${cls.name} has no method $name")
                candidates = candidates.filter { PluginJvmReflection.matches(it.params, args) }
                if (candidates.isEmpty()) {
                    refuse("invalid-argument", "jvm: ${cls.name}.$name does not take these arguments")
                }
            } else {
                candidates = candidates.filter { PluginJvmReflection.matches(it.params, args) }
            }
            val info = PluginJvmReflection.pick(candidates, "${cls.name}.$simple", args)
            checkMember(info.member)
            return info
        }

        private fun readRoutineResult(wire: String): Any? {
            if (wire.startsWith("L")) return readArrayResult(JSONArray(wire.substring(1)))
            if (!wire.startsWith("G")) return decodeArg(wire)
            val id = wire.substring(2).toLong()
            return try { at(id) } finally { session.engine.jvmRelease(id) }
        }

        private fun readArrayResult(wires: JSONArray): Array<Any?> {
            val result = arrayOfNulls<Any?>(wires.length())
            var failure: Throwable? = null
            for (index in 0 until wires.length()) {
                val wire = wires.getString(index)
                if (failure != null) {
                    if (wire.startsWith("G")) session.engine.jvmRelease(wire.substring(2).toLong())
                    continue
                }
                try {
                    result[index] = readRoutineResult(wire)
                } catch (e: Throwable) {
                    failure = e
                }
            }
            failure?.let { throw it }
            return result
        }

        internal fun checkedOperand(value: Any?): Any? {
            checkValue(value)
            return if (value is Char) value.toString() else value
        }

        private fun createRoutine(definition: String, args: Array<String>, hookMode: Boolean = false): String {
            synchronized(stateLock) {
                routinees.removeAll { it.get() == null }
                if (routinees.size >= 512) refuse("quota-exceeded", "routine: at most 512 live routinees")
            }
            val values = args.map {
                val v = decodeArg(it)
                if (v is ByteArray) v.copyOf() else v
            }
            val routine = try {
                PluginJvmRoutine(definition, values, this, hookMode)
            } catch (e: Exception) {
                refuse("invalid-argument", "routine: ${e.message}")
            }
            val accepted = synchronized(stateLock) {
                if (!live) false else {
                    routinees.add(java.lang.ref.WeakReference(routine))
                    true
                }
            }
            if (!accepted) {
                routine.close()
                expired()
            }
            return mint(if (hookMode) PluginXposedRoutine(routine) else routine, KIND_OBJECT)
        }

        private fun mintRunnable(args: Array<String>): String {
            val callbackId = (decodeArg(args.firstOrNull() ?: "N") as? Long)
                ?: refuse("internal", "jvm: runnable without a callback id")
            return mint(JsRunnable(this, callbackId.toInt()), KIND_OBJECT)
        }

        fun fire(callbackId: Int) {
            if (live && session.isCurrent()) session.engine.jvmCallback(callbackId)
        }

        private fun loadDex(path: String, args: Array<String>): String {
            val file = if (path.isNotEmpty()) fromPath(path) else stage(args)
            val length = file.length()
            if (length == 0L) refuse("invalid-argument", "loadDex: ${file.name} is empty")
            if (length > DEX_LIMIT_BYTES) {
                throw PluginRefusal(
                    PluginWire.encodePluginError(
                        "quota-exceeded",
                        "loadDex: ${file.name} is $length bytes, over the $DEX_LIMIT_BYTES this api loads",
                        usage = length,
                        quota = DEX_LIMIT_BYTES,
                    )
                )
            }
            val dexLoader = PluginDexLoader(file.absolutePath, PluginJvm::class.java.classLoader)
            synchronized(stateLock) {
                if (!live) expired()
                loaders.add(dexLoader)
            }
            return PluginWire.encodeNull()
        }

        private fun fromPath(path: String): File {
            if (!path.startsWith("/")) {
                refuse(
                    "invalid-argument",
                    "loadDex: '$path' is relative; pass an absolute path or the bytes themselves",
                )
            }
            val file = File(path)
            if (!file.isFile) refuse("not-found", "loadDex: no file at $path")
            if (!file.canRead()) refuse("not-found", "loadDex: $path is not readable")
            return file
        }

        private fun stage(args: Array<String>): File {
            val bytes = decodeArg(args.firstOrNull() ?: "N") as? ByteArray
                ?: refuse("invalid-argument", "loadDex: expected a path or a Uint8Array")
            val dir = dexDir(session.plugin.id)
            if (!dir.isDirectory && !dir.mkdirs()) refuse("internal", "loadDex: could not make ${dir.path}")
            val file = File(dir, "staged_${dexCount++}.dex")
            file.delete()
            file.writeBytes(bytes)
            file.setReadOnly()
            return file
        }
    }

    private class JsRunnable(private val session: Session, private val callbackId: Int) : Runnable {
        override fun run() {
            session.fire(callbackId)
        }
    }

    internal class Converted(val value: Any?)

    internal fun convertArguments(types: Array<Class<*>>, args: List<Any?>): Array<Any?>? =
        PluginJvmReflection.convertArguments(types, args)

    internal fun convert(value: Any?, type: Class<*>): Converted? =
        PluginJvmReflection.convert(value, type)

    internal fun isLinkable(member: Executable): Boolean =
        PluginJvmReflection.isLinkable(member)

    internal fun buildDescriptor(type: Class<*>): String =
        PluginJvmReflection.buildDescriptor(type)
}
