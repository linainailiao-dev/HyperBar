package com.hyperlyric.status.common.hook

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Framework-agnostic Xposed hook & reflection bridge.
 *
 * Strictly zero imports from either `io.github.libxposed.*` or `de.robv.android.xposed.*`:
 * - Under Modern Xposed API 101+ (JingMatrix/Vector v2+, modern LSPosed), [com.hyperlyric.status.xposed.ModernXposedEntry]
 *   attaches a `libxposed` API 101 backend and no legacy `de.robv.android.xposed.*` class is ever touched.
 * - Under Legacy Xposed API 82/93 (LSPosed v1.9.2 / ReLSPosed), [com.hyperlyric.status.xposed.XposedEntry] attaches a legacy
 *   `XposedBridge` backend and no `io.github.libxposed.*` class is ever touched.
 */
object HookBridge {

    interface HookBackend {
        val frameworkInfo: String
        fun hookAfter(method: Method, callback: (thisObject: Any?, args: List<Any?>) -> Unit): Boolean
        /**
         * Intercepts before original method runs. Return `true` from [shouldSkipOriginal] to skip
         * the original method (returning null for void methods); return `false` to proceed normally.
         */
        fun hookBeforeSkip(method: Method, shouldSkipOriginal: (thisObject: Any?, args: List<Any?>) -> Boolean): Boolean
        fun hookReplace(method: Method, replacement: (thisObject: Any?, args: List<Any?>) -> Any?): Boolean
        /**
         * Wraps the original method so [after] is guaranteed to run in a `finally` path whenever
         * [before] returns a non-null token (even if the original method throws).
         */
        fun hookAround(
            method: Method,
            before: (thisObject: Any?, args: List<Any?>) -> Any?,
            after: (thisObject: Any?, args: List<Any?>, token: Any) -> Unit
        ): Boolean
        fun log(msg: String)
        fun logError(msg: String, t: Throwable)
    }

    /** Install a feature's hooks synchronously. Permanent boot hooks have no owner. */
    internal class Hooks {
        private val handles = ArrayList<() -> Unit>()
        val isEmpty: Boolean get() = handles.isEmpty()

        fun install(block: () -> Unit) {
            val outer = installing.get()
            installing.set(handles)
            try {
                block()
            } finally {
                if (outer == null) installing.remove() else installing.set(outer)
            }
        }

        /** A failed attempt rolls back only the handles acquired in that attempt. */
        fun installChecked(block: () -> Boolean): Boolean {
            val start = handles.size
            var committed = false
            try {
                install { committed = block() }
                return committed
            } finally {
                if (!committed) releaseFrom(start)
            }
        }

        fun clear() = releaseFrom(0)

        private fun releaseFrom(start: Int) {
            while (handles.size > start) {
                val release = handles.removeAt(handles.lastIndex)
                try { release() } catch (t: Throwable) { logError("unhook", t) }
            }
        }
    }

    private val installing = ThreadLocal<MutableList<() -> Unit>>()
    internal fun trackUnhook(unhook: () -> Unit): Boolean = installing.get()?.add(unhook) == true

    private val MISSING_SENTINEL = Any()
    private val fieldCache = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()

    @Volatile
    private var backend: HookBackend? = null

    /**
     * Attaches the active Xposed backend once (first-writer wins so dual-metadata APKs
     * can never initialize twice).
     */
    fun attachBackend(newBackend: HookBackend): Boolean {
        synchronized(this) {
            if (backend != null) return false
            backend = newBackend
            return true
        }
    }

    val isBackendAttached: Boolean
        get() = backend != null

    val frameworkInfo: String
        get() = backend?.frameworkInfo ?: "未连接"

    fun log(msg: String) {
        try {
            backend?.log(msg)
        } catch (_: Throwable) {
        }
    }

    fun logError(msg: String, t: Throwable) {
        try {
            backend?.logError(msg, t)
        } catch (_: Throwable) {
        }
    }

    /**
     * Loads a class WITHOUT running its static initializer (`initialize = false`),
     * matching XposedHelpers.findClass safety semantics.
     */
    fun findClassOrNull(name: String, classLoader: ClassLoader?): Class<*>? = try {
        Class.forName(name, false, classLoader)
    } catch (_: Throwable) {
        null
    }

    private data class Signature(
        val owner: Class<*>, val name: String, val types: List<Class<*>?>,
        val staticOnly: Boolean = false, val exact: Boolean = false
    )
    private val methods = ConcurrentHashMap<Signature, Any>()
    internal val methodScans = java.util.concurrent.atomic.AtomicLong()

    private inline fun cached(key: Signature, resolve: () -> Method?): Method? {
        methods[key]?.let { return it as? Method }
        return synchronized(methods) {
            val value = methods[key] ?: run {
                methodScans.incrementAndGet()
                val found = resolve() ?: MISSING_SENTINEL
                methods[key] = found
                found
            }
            value as? Method
        }
    }

    fun findMethodOrNull(cls: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? =
        cached(Signature(cls, methodName, paramTypes.toList(), exact = true)) {
            findExact(cls, methodName, *paramTypes)
        }

    private fun findExact(cls: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? {
        var cur: Class<*>? = cls
        while (cur != null) {
            try {
                return cur.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return try {
            cls.getMethod(methodName, *paramTypes).apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
    }

    fun hookAfter(
        cls: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>,
        callback: (thisObject: Any?, args: List<Any?>) -> Unit
    ): Boolean {
        val activeBackend = backend ?: return false
        val method = findMethodOrNull(cls, methodName, *paramTypes)
        if (method == null) {
            log("Method not found for hookAfter: ${cls.name}.$methodName(${paramTypes.joinToString { it.simpleName }})")
            return false
        }
        return activeBackend.hookAfter(method, callback)
    }

    fun hookBeforeSkip(
        cls: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>,
        shouldSkipOriginal: (thisObject: Any?, args: List<Any?>) -> Boolean
    ): Boolean {
        val activeBackend = backend ?: return false
        val method = findMethodOrNull(cls, methodName, *paramTypes)
        if (method == null) {
            log("Method not found for hookBeforeSkip: ${cls.name}.$methodName(${paramTypes.joinToString { it.simpleName }})")
            return false
        }
        return activeBackend.hookBeforeSkip(method, shouldSkipOriginal)
    }

    fun hookReplace(
        cls: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>,
        replacement: (thisObject: Any?, args: List<Any?>) -> Any?
    ): Boolean {
        val activeBackend = backend ?: return false
        val method = findMethodOrNull(cls, methodName, *paramTypes)
        if (method == null) {
            log("Method not found for hookReplace: ${cls.name}.$methodName(${paramTypes.joinToString { it.simpleName }})")
            return false
        }
        return activeBackend.hookReplace(method, replacement)
    }

    fun hookAround(
        cls: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>,
        before: (thisObject: Any?, args: List<Any?>) -> Any?,
        after: (thisObject: Any?, args: List<Any?>, token: Any) -> Unit
    ): Boolean {
        val activeBackend = backend ?: return false
        val method = findMethodOrNull(cls, methodName, *paramTypes)
        if (method == null) {
            log("Method not found for hookAround: ${cls.name}.$methodName(${paramTypes.joinToString { it.simpleName }})")
            return false
        }
        return activeBackend.hookAround(method, before, after)
    }

    fun findFieldOrNull(cls: Class<*>, fieldName: String): Field? {
        val perClass = fieldCache.computeIfAbsent(cls) { ConcurrentHashMap() }
        val cached = perClass[fieldName]
        if (cached != null) {
            return if (cached === MISSING_SENTINEL) null else cached as Field
        }

        var cur: Class<*>? = cls
        var found: Field? = null
        while (cur != null) {
            try {
                found = cur.getDeclaredField(fieldName).apply { isAccessible = true }
                break
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                break
            }
        }
        perClass[fieldName] = found ?: MISSING_SENTINEL
        return found
    }

    fun getObjectFieldOrNull(obj: Any?, fieldName: String): Any? {
        if (obj == null) return null
        return try {
            findFieldOrNull(obj.javaClass, fieldName)?.get(obj)
        } catch (_: Throwable) {
            null
        }
    }

    fun getBooleanField(obj: Any?, fieldName: String, default: Boolean = false): Boolean {
        if (obj == null) return default
        return try {
            val f = findFieldOrNull(obj.javaClass, fieldName) ?: return default
            if (f.type == Boolean::class.javaPrimitiveType) f.getBoolean(obj) else (f.get(obj) as? Boolean) ?: default
        } catch (_: Throwable) {
            default
        }
    }

    fun getIntField(obj: Any?, fieldName: String, default: Int = 0): Int {
        if (obj == null) return default
        return try {
            val f = findFieldOrNull(obj.javaClass, fieldName) ?: return default
            if (f.type == Int::class.javaPrimitiveType) f.getInt(obj) else (f.get(obj) as? Number)?.toInt() ?: default
        } catch (_: Throwable) {
            default
        }
    }

    fun getFloatField(obj: Any?, fieldName: String, default: Float = 0f): Float {
        if (obj == null) return default
        return try {
            val f = findFieldOrNull(obj.javaClass, fieldName) ?: return default
            if (f.type == Float::class.javaPrimitiveType) f.getFloat(obj) else (f.get(obj) as? Number)?.toFloat() ?: default
        } catch (_: Throwable) {
            default
        }
    }

    // Callers distinguish an absent method from a successful void invocation. Do not collect a
    // stack trace on a cached miss or share a mutable Throwable between unrelated callers.
    private class MissingMethod(name: String) : NoSuchMethodException(name) {
        override fun fillInStackTrace(): Throwable = this
    }

    @Throws(Throwable::class)
    fun callMethod(obj: Any, methodName: String, vararg args: Any?): Any? {
        val method = findCompatibleMethod(obj.javaClass, methodName, args, requireStatic = false)
            ?: throw MissingMethod("${obj.javaClass.name}.$methodName(${args.size} args)")
        return invokeUnwrapped(method, obj, args)
    }

    @Throws(Throwable::class)
    fun callStaticMethod(cls: Class<*>, methodName: String, vararg args: Any?): Any? {
        val method = findCompatibleMethod(cls, methodName, args, requireStatic = true)
            ?: throw MissingMethod("static ${cls.name}.$methodName(${args.size} args)")
        return invokeUnwrapped(method, null, args)
    }

    private fun invokeUnwrapped(method: Method, target: Any?, args: Array<out Any?>): Any? {
        return try {
            method.invoke(target, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    private fun findCompatibleMethod(
        cls: Class<*>, methodName: String, args: Array<out Any?>, requireStatic: Boolean
    ): Method? {
        val types = if (args.isEmpty()) emptyList() else args.map { it?.javaClass }
        return cached(Signature(cls, methodName, types, requireStatic)) {
            scanCompatibleMethod(cls, methodName, args, requireStatic)
        }
    }

    private fun scanCompatibleMethod(
        cls: Class<*>,
        methodName: String,
        args: Array<out Any?>,
        requireStatic: Boolean
    ): Method? {
        var bestMatch: Method? = null
        var bestScore = -1

        fun consider(candidates: Array<Method>) {
            for (m in candidates) {
                if (m.name != methodName) continue
                if (requireStatic && !Modifier.isStatic(m.modifiers)) continue
                val params = m.parameterTypes
                if (params.size != args.size) continue
                val score = matchScore(params, args)
                if (score > bestScore) {
                    bestScore = score
                    bestMatch = m
                }
            }
        }

        var cur: Class<*>? = cls
        while (cur != null) {
            consider(cur.declaredMethods)
            if (bestScore == args.size * 2) break
            cur = cur.superclass
        }
        if (bestMatch == null) {
            consider(cls.methods)
        }
        return bestMatch?.apply { isAccessible = true }
    }

    /**
     * Scores parameter compatibility:
     * - Returns -1 if incompatible.
     * - +2 per exact type match (or exact primitive/wrapper pair).
     * - +1 per assignable subtype / interface / null match.
     */
    private fun matchScore(paramTypes: Array<Class<*>>, args: Array<out Any?>): Int {
        var score = 0
        for (i in paramTypes.indices) {
            val p = paramTypes[i]
            val a = args[i]
            if (a == null) {
                if (p.isPrimitive) return -1
                score += 1
                continue
            }
            val argCls = a.javaClass
            if (p == argCls) {
                score += 2
            } else if (p.isPrimitive) {
                if (primitiveToWrapper(p) == argCls) {
                    score += 2
                } else {
                    return -1
                }
            } else if (p.isAssignableFrom(argCls)) {
                score += 1
            } else {
                return -1
            }
        }
        return score
    }

    private fun primitiveToWrapper(primitive: Class<*>): Class<*>? = when (primitive) {
        Boolean::class.javaPrimitiveType -> java.lang.Boolean::class.java
        Int::class.javaPrimitiveType -> java.lang.Integer::class.java
        Float::class.javaPrimitiveType -> java.lang.Float::class.java
        Long::class.javaPrimitiveType -> java.lang.Long::class.java
        Double::class.javaPrimitiveType -> java.lang.Double::class.java
        Byte::class.javaPrimitiveType -> java.lang.Byte::class.java
        Short::class.javaPrimitiveType -> java.lang.Short::class.java
        Char::class.javaPrimitiveType -> java.lang.Character::class.java
        else -> null
    }
}
