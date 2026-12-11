package com.hyperlyric.status.xposed

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers

/**
 * Hooks lightweight MiuiNotificationListener (59 insns / 23 insns) AFTER user unlock
 * to capture Meizu/Flyme/MIUI status-bar lyric notifications without hooking NotifCollection.
 */
class NotificationLyricHook(
    private val classLoader: ClassLoader,
    private val activeMediaPackageProvider: () -> String?,
    private val onLyricReceived: (packageName: String, rawText: String) -> Unit,
    private val onLyricCleared: (packageName: String) -> Unit
) {

    @Volatile var hooked: Boolean = false; private set
    @Volatile private var lastLyricSenderPkg: String? = null

    fun install() {
        val cls = try {
            XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.MiuiNotificationListener",
                classLoader
            )
        } catch (_: Throwable) {
            null
        } ?: return

        try {
            XposedHelpers.findAndHookMethod(
                cls,
                "onNotificationPosted",
                StatusBarNotification::class.java,
                NotificationListenerService.RankingMap::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sbn = param.args[0] as? StatusBarNotification ?: return
                        handleNotificationPosted(sbn)
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                cls,
                "onNotificationRemoved",
                StatusBarNotification::class.java,
                NotificationListenerService.RankingMap::class.java,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sbn = param.args[0] as? StatusBarNotification ?: return
                        if (sbn.packageName == lastLyricSenderPkg) {
                            val notif = sbn.notification
                            if (notif != null && (hasStatusBarLyricFlag(notif) || sbn.packageName == activeMediaPackageProvider())) {
                                lastLyricSenderPkg = null
                                onLyricCleared(sbn.packageName)
                            }
                        }
                    }
                }
            )

            hooked = true
            XposedEntry.log("Stage 2 hooked MiuiNotificationListener for notification lyrics")
        } catch (t: Throwable) {
            XposedEntry.logError("NotificationLyricHook.install", t)
        }
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification) {
        try {
            val notif = sbn.notification ?: return
            val pkg = sbn.packageName ?: return
            val extras = notif.extras

            val explicitFlag = hasStatusBarLyricFlag(notif)
            val isMediaPkg = pkg == activeMediaPackageProvider()
            val extraLyric = extras?.getCharSequence("lyric")?.toString()
                ?: extras?.getCharSequence("miui.lyric")?.toString()
                ?: extras?.getCharSequence("android.lyric")?.toString()

            if (!extraLyric.isNullOrBlank()) {
                lastLyricSenderPkg = pkg
                onLyricReceived(pkg, extraLyric)
                return
            }

            val ticker = notif.tickerText?.toString()?.trim().orEmpty()
            if (explicitFlag) {
                if (ticker.isNotEmpty()) {
                    lastLyricSenderPkg = pkg
                    onLyricReceived(pkg, ticker)
                } else if (pkg == lastLyricSenderPkg) {
                    lastLyricSenderPkg = null
                    onLyricCleared(pkg)
                }
                return
            }

            if (isMediaPkg && ticker.isNotEmpty()) {
                val notifTitle = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                if (ticker != notifTitle && ticker.length >= 2) {
                    lastLyricSenderPkg = pkg
                    onLyricReceived(pkg, ticker)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun hasStatusBarLyricFlag(notif: Notification): Boolean {
        val flags = notif.flags
        if ((flags and FLAG_ALWAYS_SHOW_TICKER) != 0 || (flags and FLAG_ONLY_UPDATE_TICKER) != 0) {
            return true
        }
        val extras = notif.extras ?: return false
        return extras.getBoolean("ticker_icon_switch", false) ||
            extras.getBoolean("is_lyric", false) ||
            extras.containsKey("ticker_icon")
    }

    companion object {
        private const val FLAG_ALWAYS_SHOW_TICKER = 0x01000000
        private const val FLAG_ONLY_UPDATE_TICKER = 0x02000000
    }
}
