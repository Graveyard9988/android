package desu.inugram.helpers.plugins.platform

import android.os.Bundle
import android.os.IBinder
import android.os.Parcelable
import android.util.Log
import android.util.LruCache
import android.util.Size
import android.util.SizeF
import android.util.SparseArray
import desu.inugram.core.plugins.PluginWire.refuse
import java.io.Serializable
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

internal object PluginJvmReflection {
    private const val CLASS_CACHE_LIMIT = 256
    private val MISSING_FIELD = Any()

    class MemberInfo(val member: Executable, val descriptor: String, val params: Array<Class<*>>) {
        constructor(member: Executable) : this(member, member.parameterTypes)
        private constructor(member: Executable, params: Array<Class<*>>) : this(member, buildDescriptor(member, params), params)

        val method: Method get() = member as Method
    }

    class MemberTable(cls: Class<*>) {
        val methods: Map<String, List<MemberInfo>>
        val constructors: List<MemberInfo> = cls.declaredConstructors.filter(::isLinkable).map { MemberInfo(it) }
        val fields: Map<String, Field> = cls.declaredFields.associateBy { it.name }
        val superclass: Class<*>? = cls.superclass
        val interfaces: Array<Class<*>> = cls.interfaces

        @Volatile var lineage: Lineage? = null

        val composedMethods = ConcurrentHashMap<String, List<MemberInfo>>()
        val composedFields = ConcurrentHashMap<String, Any>()

        init {
            val methods = HashMap<String, ArrayList<MemberInfo>>()
            val declaredMethods = try {
                cls.declaredMethods
            } catch (e: LinkageError) {
                Log.w("InuPluginHost", "Cannot inspect methods of ${cls.name}", e)
                emptyArray()
            }
            for (method in declaredMethods) {
                if (!isLinkable(method)) continue
                try {
                    methods.getOrPut(method.name) { ArrayList() }.add(MemberInfo(method))
                } catch (e: LinkageError) {
                    Log.w("InuPluginHost", "Cannot inspect ${cls.name}.${method.name}", e)
                }
            }
            this.methods = methods
        }
    }

    class Lineage(val chain: List<MemberTable>, val interfaces: List<MemberTable>)

    private val tableCache = LruCache<Class<*>, MemberTable>(CLASS_CACHE_LIMIT)

    fun getMemberTable(cls: Class<*>): MemberTable = tableCache[cls] ?: MemberTable(cls).also { tableCache.put(cls, it) }

    fun evictClassLoaders(loaders: Collection<ClassLoader>) {
        if (loaders.isEmpty()) return
        val loaderSet = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<ClassLoader, Boolean>())
        loaderSet.addAll(loaders)
        for (cls in tableCache.snapshot().keys) {
            if (cls.classLoader in loaderSet) tableCache.remove(cls)
        }
    }

    private fun getLineage(cls: Class<*>): Lineage {
        val table = getMemberTable(cls)
        table.lineage?.let { return it }
        val chain = ArrayList<MemberTable>()
        val interfaces = LinkedHashMap<Class<*>, MemberTable>()
        var current: MemberTable? = table
        while (current != null) {
            chain.add(current)
            collectInterfaces(current, interfaces)
            current = current.superclass?.let { getMemberTable(it) }
        }
        return Lineage(chain, interfaces.values.toList()).also { table.lineage = it }
    }

    private fun collectInterfaces(table: MemberTable, out: MutableMap<Class<*>, MemberTable>) {
        for (itf in table.interfaces) {
            if (out.containsKey(itf)) continue
            val itfTable = getMemberTable(itf)
            out[itf] = itfTable
            collectInterfaces(itfTable, out)
        }
    }

    fun cachedMethods(cls: Class<*>, name: String): List<MemberInfo> {
        val table = getMemberTable(cls)
        table.composedMethods[name]?.let { return it }
        val lineage = getLineage(cls)
        val byParameters = LinkedHashMap<String, MemberInfo>()
        for (item in lineage.chain) for (info in item.methods[name].orEmpty()) {
            if (info.method.isBridge) continue
            byParameters.putIfAbsent(extractParameters(info.descriptor), info)
        }
        for (item in lineage.interfaces) for (info in item.methods[name].orEmpty()) {
            val modifiers = info.member.modifiers
            if (Modifier.isStatic(modifiers) || Modifier.isPrivate(modifiers) || info.method.isBridge) continue
            byParameters.putIfAbsent(extractParameters(info.descriptor), info)
        }
        return byParameters.values.toList().also { table.composedMethods[name] = it }
    }

    private fun extractParameters(descriptor: String): String = descriptor.substring(0, descriptor.indexOf(')') + 1)

    fun cachedField(cls: Class<*>, name: String): Field? {
        val table = getMemberTable(cls)
        table.composedFields[name]?.let { return it as? Field }
        val lineage = getLineage(cls)
        val found = lineage.chain.firstNotNullOfOrNull { it.fields[name] }
            ?: lineage.interfaces.firstNotNullOfOrNull { it.fields[name] }
        table.composedFields[name] = found ?: MISSING_FIELD
        return found
    }

    fun isLinkable(member: Executable): Boolean = try {
        member.parameterTypes
        if (member is Method) member.returnType
        true
    } catch (e: LinkageError) {
        false
    }

    fun buildDescriptor(member: Executable, params: Array<Class<*>>): String {
        val sb = StringBuilder(params.size * 16 + 16).append('(')
        for (param in params) appendDescriptor(param, sb)
        sb.append(')')
        if (member is Method) appendDescriptor(member.returnType, sb) else sb.append('V')
        return sb.toString()
    }

    private fun appendDescriptor(type: Class<*>, sb: StringBuilder) {
        var current = type
        while (current.isArray) {
            sb.append('[')
            current = current.componentType!!
        }
        when (current) {
            Void.TYPE -> sb.append('V')
            Boolean::class.javaPrimitiveType -> sb.append('Z')
            Byte::class.javaPrimitiveType -> sb.append('B')
            Char::class.javaPrimitiveType -> sb.append('C')
            Short::class.javaPrimitiveType -> sb.append('S')
            Int::class.javaPrimitiveType -> sb.append('I')
            Long::class.javaPrimitiveType -> sb.append('J')
            Float::class.javaPrimitiveType -> sb.append('F')
            Double::class.javaPrimitiveType -> sb.append('D')
            else -> {
                sb.append('L')
                val name = current.name
                for (i in name.indices) {
                    val ch = name[i]
                    sb.append(if (ch == '.') '/' else ch)
                }
                sb.append(';')
            }
        }
    }

    fun buildDescriptor(type: Class<*>): String =
        StringBuilder(32).also { appendDescriptor(type, it) }.toString()

    fun convertArguments(types: Array<Class<*>>, args: List<Any?>): Array<Any?>? =
        if (matches(types, args)) convertAll(types, args) else null

    fun convertAll(types: Array<Class<*>>, args: List<Any?>): Array<Any?> =
        Array(types.size) { convert(args[it], types[it])?.value }

    fun matches(types: Array<Class<*>>, args: List<Any?>): Boolean {
        if (types.size != args.size) return false
        for (i in types.indices) {
            if (convert(args[i], types[i]) == null) return false
        }
        return true
    }

    fun convert(value: Any?, type: Class<*>): PluginJvm.Converted? {
        if (value == null) return if (type.isPrimitive) null else PluginJvm.Converted(null)
        return when (value) {
            is Boolean -> if (type == Boolean::class.javaPrimitiveType || type == java.lang.Boolean::class.java ||
                type.isAssignableFrom(java.lang.Boolean::class.java)
            ) PluginJvm.Converted(value) else null

            is Long -> fromLong(value, type)
            is Byte -> fromLong(value.toLong(), type)
            is Short -> fromLong(value.toLong(), type)
            is Int -> fromLong(value.toLong(), type)
            is Double -> fromDouble(value, type)
            is Float -> if (type.isInstance(value)) PluginJvm.Converted(value) else fromDouble(value.toDouble(), type)
            is Char -> if (type == Char::class.javaPrimitiveType || type.isInstance(value)) PluginJvm.Converted(value) else fromLong(value.code.toLong(), type)
            is String -> when {
                type == Char::class.javaPrimitiveType || type == java.lang.Character::class.java ->
                    if (value.length == 1) PluginJvm.Converted(value[0]) else null
                type.isAssignableFrom(String::class.java) -> PluginJvm.Converted(value)
                else -> null
            }

            is ByteArray -> if (type.isAssignableFrom(ByteArray::class.java)) PluginJvm.Converted(value) else null
            else -> if (type.isInstance(value)) PluginJvm.Converted(value) else null
        }
    }

    private fun fromLong(value: Long, type: Class<*>): PluginJvm.Converted? = when (type) {
        Byte::class.javaPrimitiveType, java.lang.Byte::class.java ->
            if (value in Byte.MIN_VALUE..Byte.MAX_VALUE) PluginJvm.Converted(value.toByte()) else null
        Short::class.javaPrimitiveType, java.lang.Short::class.java ->
            if (value in Short.MIN_VALUE..Short.MAX_VALUE) PluginJvm.Converted(value.toShort()) else null
        Int::class.javaPrimitiveType, java.lang.Integer::class.java ->
            if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) PluginJvm.Converted(value.toInt()) else null
        Char::class.javaPrimitiveType, java.lang.Character::class.java ->
            if (value in 0..0xffff) PluginJvm.Converted(value.toInt().toChar()) else null
        Long::class.javaPrimitiveType, java.lang.Long::class.java -> PluginJvm.Converted(value)
        Float::class.javaPrimitiveType, java.lang.Float::class.java -> PluginJvm.Converted(value.toFloat())
        Double::class.javaPrimitiveType, java.lang.Double::class.java -> PluginJvm.Converted(value.toDouble())
        else -> {
            val boxed: Any = if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) value.toInt() else value
            if (type.isInstance(boxed)) PluginJvm.Converted(boxed) else null
        }
    }

    private fun fromDouble(value: Double, type: Class<*>): PluginJvm.Converted? = when (type) {
        Double::class.javaPrimitiveType, java.lang.Double::class.java -> PluginJvm.Converted(value)
        Float::class.javaPrimitiveType, java.lang.Float::class.java ->
            if (value.isFinite() && Math.abs(value) > Float.MAX_VALUE.toDouble()) null else PluginJvm.Converted(value.toFloat())
        else -> if (type.isInstance(value)) PluginJvm.Converted(value) else null
    }

    fun pick(candidates: List<MemberInfo>, what: String, args: List<Any?>): MemberInfo {
        if (candidates.isEmpty()) {
            refuse("not-found", "jvm: no $what takes ${args.size} argument(s) of these types")
        }
        if (candidates.size == 1) return candidates[0]
        val asText = candidates.filter { !convertsTextToChar(it.params, args) }
        val pool = asText.ifEmpty { candidates }
        val narrowest = pool.filter { candidate ->
            pool.none { other -> other !== candidate && moreSpecific(other, candidate) }
        }
        if (narrowest.size != 1) {
            refuse(
                "invalid-argument",
                "jvm: $what is ambiguous for these arguments; pin one with a descriptor, e.g. " +
                    candidates.take(3).joinToString(", ") { it.descriptor },
            )
        }
        return narrowest[0]
    }

    private fun convertsTextToChar(types: Array<Class<*>>, args: List<Any?>): Boolean {
        for (i in types.indices) {
            if (args[i] is String && (types[i] == Char::class.javaPrimitiveType || types[i] == java.lang.Character::class.java)) {
                return true
            }
        }
        return false
    }

    private fun moreSpecific(a: MemberInfo, b: MemberInfo): Boolean {
        val pa = a.params
        val pb = b.params
        if (pa.size != pb.size) return false
        var strictly = false
        for (i in pa.indices) {
            if (pa[i] == pb[i]) continue
            if (!narrower(pa[i], pb[i])) return false
            strictly = true
        }
        return strictly
    }

    private fun narrower(a: Class<*>, b: Class<*>): Boolean {
        val ra = numericRank(a)
        val rb = numericRank(b)
        if (ra != null && rb != null) return ra < rb
        if (ra != null || rb != null) return false
        return b.isAssignableFrom(a)
    }

    private fun numericRank(type: Class<*>): Int? = when (type) {
        Byte::class.javaPrimitiveType -> 0
        Short::class.javaPrimitiveType -> 1
        Char::class.javaPrimitiveType -> 1
        Int::class.javaPrimitiveType -> 2
        Long::class.javaPrimitiveType -> 3
        Float::class.javaPrimitiveType -> 4
        Double::class.javaPrimitiveType -> 5
        else -> null
    }

    fun bundleMethod(value: Any): String? = when (value) {
        is Bundle -> "putBundle"
        is Boolean -> "putBoolean"
        is Byte -> "putByte"
        is Char -> "putChar"
        is Short -> "putShort"
        is Int -> "putInt"
        is Long -> "putLong"
        is Float -> "putFloat"
        is Double -> "putDouble"
        is String -> "putString"
        is CharSequence -> "putCharSequence"
        is BooleanArray -> "putBooleanArray"
        is ByteArray -> "putByteArray"
        is ShortArray -> "putShortArray"
        is CharArray -> "putCharArray"
        is IntArray -> "putIntArray"
        is LongArray -> "putLongArray"
        is FloatArray -> "putFloatArray"
        is DoubleArray -> "putDoubleArray"
        is Array<*> -> value.javaClass.componentType?.let { component ->
            when {
                String::class.java.isAssignableFrom(component) -> "putStringArray"
                CharSequence::class.java.isAssignableFrom(component) -> "putCharSequenceArray"
                Parcelable::class.java.isAssignableFrom(component) -> "putParcelableArray"
                else -> null
            }
        }
        is ArrayList<*> -> {
            if (value.isEmpty()) {
                "putSerializable"
            } else {
                var allInt = true
                var allString = true
                var allCharSeq = true
                var allParcelable = true
                for (item in value) {
                    if (item == null) continue
                    if (allInt && item !is Int) allInt = false
                    if (allString && item !is String) allString = false
                    if (allCharSeq && item !is CharSequence) allCharSeq = false
                    if (allParcelable && item !is Parcelable) allParcelable = false
                    if (!allInt && !allString && !allCharSeq && !allParcelable) break
                }
                when {
                    allInt -> "putIntegerArrayList"
                    allString -> "putStringArrayList"
                    allCharSeq -> "putCharSequenceArrayList"
                    allParcelable -> "putParcelableArrayList"
                    else -> "putSerializable"
                }
            }
        }
        is SparseArray<*> -> {
            var allParcelable = true
            for (i in 0 until value.size()) {
                val item = value.valueAt(i)
                if (item != null && item !is Parcelable) {
                    allParcelable = false
                    break
                }
            }
            if (allParcelable) "putSparseParcelableArray" else null
        }
        is IBinder -> "putBinder"
        is Size -> "putSize"
        is SizeF -> "putSizeF"
        is Parcelable -> "putParcelable"
        is Serializable -> "putSerializable"
        else -> null
    }

    fun describe(error: Throwable): String {
        val message = error.message
        return if (message.isNullOrEmpty()) error.javaClass.name else "${error.javaClass.name}: $message"
    }
}
