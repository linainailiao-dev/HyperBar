package com.hyperlyric.status.xposed

import com.hyperlyric.status.model.IpcContract
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            when (lpparam.packageName) {
                IpcContract.SYSTEMUI_PACKAGE -> {
                    // Strictly only hook the main SystemUI process; never touch :fgservices, :screenshot, :tuner, etc.
                    if (lpparam.processName != IpcContract.SYSTEMUI_PACKAGE) return
                    log("Boot-safe init scheduled for ${lpparam.processName}")
                    SystemUiLyricCoordinator.initBootSafe(lpparam.classLoader)
                }

                IpcContract.MODULE_PACKAGE -> {
                    if (lpparam.processName != IpcContract.MODULE_PACKAGE) return
                    XposedHelpers.findAndHookMethod(
                        "com.hyperlyric.status.ModuleStatus",
                        lpparam.classLoader,
                        "isSelfHooked",
                        XC_MethodReplacement.returnConstant(true)
                    )
                }
            }
        } catch (t: Throwable) {
            logError("handleLoadPackage failed safely", t)
        }
    }

    companion object {
        private const val TAG = "HyperStatusLyric"

        fun log(msg: String) {
            try {
                XposedBridge.log("[$TAG] $msg")
            } catch (_: Throwable) {
            }
        }

        fun logError(msg: String, t: Throwable) {
            try {
                XposedBridge.log("[$TAG] ERROR: $msg: ${t.message}")
                XposedBridge.log(t)
            } catch (_: Throwable) {
            }
        }
    }
}
