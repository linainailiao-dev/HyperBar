package com.hyperlyric.status.xposed

import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.systemui.coordinator.SystemUiLyricCoordinator
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method

/**
 * Legacy Xposed API 82/93 fallback entry point (`assets/xposed_init`).
 *
 * Used ONLY by older frameworks (e.g. legacy LSPosed v1.9.2 / ReLSPosed) that do not support
 * Modern `libxposed` API 101+ (`META-INF/xposed/module.prop`). Never loaded on Vector v2+ or
 * modern LSPosed.
 */
class XposedEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            HookBridge.attachBackend(LegacyHookBackend())
            when (lpparam.packageName) {
                IpcContract.SYSTEMUI_PACKAGE -> {
                    // Strictly only hook the main SystemUI process; never touch :fgservices, :screenshot, :tuner, etc.
                    if (lpparam.processName != IpcContract.SYSTEMUI_PACKAGE) return
                    HookBridge.log("Legacy ${HookBridge.frameworkInfo} init scheduled for ${lpparam.processName}")
                    SystemUiLyricCoordinator.initBootSafe(lpparam.classLoader)
                }

                IpcContract.MODULE_PACKAGE -> {
                    if (lpparam.processName != IpcContract.MODULE_PACKAGE) return
                    val statusCls = HookBridge.findClassOrNull("com.hyperlyric.status.ModuleStatus", lpparam.classLoader)
                        ?: return
                    HookBridge.hookReplace(statusCls, "isSelfHooked") { _, _ -> true }
                }
            }
        } catch (t: Throwable) {
            HookBridge.logError("Legacy handleLoadPackage failed safely", t)
        }
    }

    private class LegacyHookBackend : HookBridge.HookBackend {

        override val frameworkInfo: String = try {
            "Legacy XposedBridge (API ${XposedBridge.getXposedVersion()})"
        } catch (_: Throwable) {
            "Legacy XposedBridge"
        }

        override fun hookAfter(
            method: Method,
            callback: (thisObject: Any?, args: List<Any?>) -> Unit
        ): Boolean {
            return try {
                val handle = XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (param.hasThrowable()) return
                        try {
                            val argsArr = param.args?.let { if (it.isEmpty()) emptyList() else it.asList() } ?: emptyList()
                            callback(param.thisObject, argsArr)
                        } catch (t: Throwable) {
                            logError("legacy hookAfter(${method.declaringClass.simpleName}.${method.name}) failed", t)
                        }
                    }
                })
                HookBridge.trackUnhook { handle.unhook() }
                true
            } catch (t: Throwable) {
                logError("legacy hookAfter(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun hookBeforeSkip(
            method: Method,
            shouldSkipOriginal: (thisObject: Any?, args: List<Any?>) -> Boolean
        ): Boolean {
            return try {
                val handle = XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val argsArr = param.args?.let { if (it.isEmpty()) emptyList() else it.asList() } ?: emptyList()
                            if (shouldSkipOriginal(param.thisObject, argsArr)) {
                                param.result = null
                            }
                        } catch (t: Throwable) {
                            logError("legacy hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) failed", t)
                        }
                    }
                })
                HookBridge.trackUnhook { handle.unhook() }
                true
            } catch (t: Throwable) {
                logError("legacy hookBeforeSkip(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun hookReplace(
            method: Method,
            replacement: (thisObject: Any?, args: List<Any?>) -> Any?
        ): Boolean {
            return try {
                val handle = XposedBridge.hookMethod(method, object : XC_MethodReplacement() {
                    override fun replaceHookedMethod(param: MethodHookParam): Any? {
                        return replacement(param.thisObject, param.args?.let { if (it.isEmpty()) emptyList() else it.asList() } ?: emptyList())
                    }
                })
                HookBridge.trackUnhook { handle.unhook() }
                true
            } catch (t: Throwable) {
                logError("legacy hookReplace(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun hookAround(
            method: Method,
            before: (thisObject: Any?, args: List<Any?>) -> Any?,
            after: (thisObject: Any?, args: List<Any?>, token: Any) -> Unit
        ): Boolean {
            return try {
                val extraKey = "hyperbar_around_${System.identityHashCode(before)}_${System.nanoTime()}"
                val handle = XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val token = try {
                            val argsArr = param.args?.let { if (it.isEmpty()) emptyList() else it.asList() } ?: emptyList()
                            before(param.thisObject, argsArr)
                        } catch (t: Throwable) {
                            logError("legacy hookAround.before(${method.declaringClass.simpleName}.${method.name}) failed", t)
                            null
                        }
                        if (token != null) param.setObjectExtra(extraKey, token)
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        val token = param.getObjectExtra(extraKey) ?: return
                        param.setObjectExtra(extraKey, null)
                        try {
                            val argsArr = param.args?.let { if (it.isEmpty()) emptyList() else it.asList() } ?: emptyList()
                            after(param.thisObject, argsArr, token)
                        } catch (t: Throwable) {
                            logError("legacy hookAround.after(${method.declaringClass.simpleName}.${method.name}) failed", t)
                        }
                    }
                })
                HookBridge.trackUnhook { handle.unhook() }
                true
            } catch (t: Throwable) {
                logError("legacy hookAround(${method.declaringClass.simpleName}.${method.name}) install failed", t)
                false
            }
        }

        override fun log(msg: String) {
            try {
                XposedBridge.log("[$TAG] $msg")
            } catch (_: Throwable) {
            }
        }

        override fun logError(msg: String, t: Throwable) {
            try {
                XposedBridge.log("[$TAG] ERROR: $msg: ${t.message}")
                XposedBridge.log(t)
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "HyperBar"
    }
}
