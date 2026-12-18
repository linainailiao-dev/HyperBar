package com.hyperlyric.status.xposed

import android.util.Log
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.systemui.coordinator.SystemUiLyricCoordinator
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Modern Xposed API 101+ entry point (`META-INF/xposed/java_init.list`).
 *
 * Loaded automatically by JingMatrix/Vector v2+ and modern LSPosed frameworks implementing
 * `io.github.libxposed:api:101+`. Never touches legacy `de.robv.android.xposed.*` classes,
 * ensuring full compatibility with API 101 & API 102 runtime protection.
 */
class ModernXposedEntry : XposedModule() {

    @Volatile
    private var currentProcessName: String = ""

    private val activeHandles = CopyOnWriteArrayList<XposedInterface.HookHandle>()

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        currentProcessName = param.processName
        if (param.isSystemServer) return

        HookBridge.attachBackend(ModernHookBackend(this))
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        try {
            when (param.packageName) {
                IpcContract.SYSTEMUI_PACKAGE -> {
                    // Strictly only hook the main SystemUI process; never touch :fgservices, :screenshot, :tuner, etc.
                    if (currentProcessName != IpcContract.SYSTEMUI_PACKAGE) return
                    HookBridge.log("Modern ${HookBridge.frameworkInfo} init scheduled for $currentProcessName")
                    SystemUiLyricCoordinator.initBootSafe(param.classLoader)
                }

                IpcContract.MODULE_PACKAGE -> {
                    if (currentProcessName != IpcContract.MODULE_PACKAGE) return
                    val statusCls = HookBridge.findClassOrNull("com.hyperlyric.status.ModuleStatus", param.classLoader)
                        ?: return
                    HookBridge.hookReplace(statusCls, "isSelfHooked") { _, _ -> true }
                }
            }
        } catch (t: Throwable) {
            HookBridge.logError("ModernXposedEntry.onPackageReady failed safely", t)
        }
    }

    private inner class ModernHookBackend(
        private val module: XposedModule
    ) : HookBridge.HookBackend {

        override val frameworkInfo: String = try {
            val name = module.frameworkName.ifBlank { "libxposed" }
            val ver = module.frameworkVersion
            val api = module.apiVersion
            if (ver.isNotBlank()) "$name $ver · libxposed API $api" else "$name · libxposed API $api"
        } catch (_: Throwable) {
            "libxposed API 101"
        }

        override fun hookAfter(
            method: Method,
            callback: (thisObject: Any?, args: List<Any?>) -> Unit
        ): Boolean {
            return try {
                val noArgs = method.parameterCount == 0
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        try {
                            callback(chain.thisObject, if (noArgs) emptyList() else chain.args)
                        } catch (t: Throwable) {
                            logError("hookAfter(${method.declaringClass.simpleName}.${method.name}) callback failed", t)
                        }
                        result
                    }
                if (!HookBridge.trackUnhook { handle.unhook() }) activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookAfter(${method.declaringClass.simpleName}.${method.name}) failed", t)
                false
            }
        }

        override fun hookBeforeSkip(
            method: Method,
            shouldSkipOriginal: (thisObject: Any?, args: List<Any?>) -> Boolean
        ): Boolean {
            return try {
                val noArgs = method.parameterCount == 0
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val skip = try {
                            shouldSkipOriginal(chain.thisObject, if (noArgs) emptyList() else chain.args)
                        } catch (t: Throwable) {
                            logError("hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) failed", t)
                            false
                        }
                        if (skip) null else chain.proceed()
                    }
                if (!HookBridge.trackUnhook { handle.unhook() }) activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun hookReplace(
            method: Method,
            replacement: (thisObject: Any?, args: List<Any?>) -> Any?
        ): Boolean {
            return try {
                val noArgs = method.parameterCount == 0
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        replacement(chain.thisObject, if (noArgs) emptyList() else chain.args)
                    }
                if (!HookBridge.trackUnhook { handle.unhook() }) activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookReplace(${method.declaringClass.simpleName}.${method.name}) failed", t)
                false
            }
        }

        override fun hookAround(
            method: Method,
            before: (thisObject: Any?, args: List<Any?>) -> Any?,
            after: (thisObject: Any?, args: List<Any?>, token: Any) -> Unit
        ): Boolean {
            return try {
                val noArgs = method.parameterCount == 0
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val args = if (noArgs) emptyList() else chain.args
                        val token = try {
                            before(chain.thisObject, args)
                        } catch (t: Throwable) {
                            logError("hookAround.before(${method.declaringClass.simpleName}.${method.name}) failed", t)
                            null
                        }
                        try {
                            chain.proceed()
                        } finally {
                            if (token != null) {
                                try {
                                    after(chain.thisObject, args, token)
                                } catch (t: Throwable) {
                                    logError("hookAround.after(${method.declaringClass.simpleName}.${method.name}) failed", t)
                                }
                            }
                        }
                    }
                if (!HookBridge.trackUnhook { handle.unhook() }) activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookAround(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun log(msg: String) {
            try {
                module.log(Log.INFO, TAG, msg)
            } catch (_: Throwable) {
            }
        }

        override fun logError(msg: String, t: Throwable) {
            try {
                module.log(Log.ERROR, TAG, "$msg: ${t.message}", t)
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "HyperBar"
    }
}
