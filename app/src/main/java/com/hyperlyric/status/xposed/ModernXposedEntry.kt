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
            callback: (thisObject: Any?, args: Array<Any?>) -> Unit
        ): Boolean {
            return try {
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        try {
                            val argsList = chain.args
                            val argsArr = if (argsList.isEmpty()) EMPTY_ARGS else argsList.toTypedArray()
                            callback(chain.thisObject, argsArr)
                        } catch (t: Throwable) {
                            logError("hookAfter(${method.declaringClass.simpleName}.${method.name}) callback failed", t)
                        }
                        result
                    }
                activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookAfter(${method.declaringClass.simpleName}.${method.name}) failed", t)
                false
            }
        }

        override fun hookBeforeSkip(
            method: Method,
            shouldSkipOriginal: (thisObject: Any?, args: Array<Any?>) -> Boolean
        ): Boolean {
            return try {
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val skip = try {
                            val argsList = chain.args
                            val argsArr = if (argsList.isEmpty()) EMPTY_ARGS else argsList.toTypedArray()
                            shouldSkipOriginal(chain.thisObject, argsArr)
                        } catch (t: Throwable) {
                            logError("hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) failed", t)
                            false
                        }
                        if (skip) null else chain.proceed()
                    }
                activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun hookReplace(
            method: Method,
            replacement: (thisObject: Any?, args: Array<Any?>) -> Any?
        ): Boolean {
            return try {
                val handle = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val argsList = chain.args
                        val argsArr = if (argsList.isEmpty()) EMPTY_ARGS else argsList.toTypedArray()
                        replacement(chain.thisObject, argsArr)
                    }
                activeHandles.add(handle)
                true
            } catch (t: Throwable) {
                logError("hookReplace(${method.declaringClass.simpleName}.${method.name}) failed", t)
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
        private val EMPTY_ARGS = emptyArray<Any?>()
    }
}
