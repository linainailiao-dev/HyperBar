package com.hyperlyric.status.lyric.hook

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hyperlyric.status.common.hook.HookBridge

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

    private val hooks = HookBridge.Hooks()
    @Volatile private var active = false

    fun stop() {
        active = false
        hooks.clear()
        hooked = false
        lastLyricSenderPkg = null
    }

    fun install() {
        if (active) return
        hooked = hooks.installChecked(::installCallbacks)
        active = hooked
    }

    private fun installCallbacks(): Boolean {
        val cls = HookBridge.findClassOrNull(
            "com.android.systemui.statusbar.notification.MiuiNotificationListener",
            classLoader
        ) ?: return false

        return try {
            val ok1 = HookBridge.hookAfter(
                cls,
                "onNotificationPosted",
                StatusBarNotification::class.java,
                NotificationListenerService.RankingMap::class.java
            ) { _, args ->
                if (!active) return@hookAfter
                val sbn = args.getOrNull(0) as? StatusBarNotification ?: return@hookAfter
                handleNotificationPosted(sbn)
            }

            // Removal alone cannot provide lyrics. Do not retain an orphan listener on failure.
            if (!ok1) return false
            HookBridge.hookAfter(
                cls,
                "onNotificationRemoved",
                StatusBarNotification::class.java,
                NotificationListenerService.RankingMap::class.java,
                Int::class.javaPrimitiveType!!
            ) { _, args ->
                if (!active) return@hookAfter
                val sbn = args.getOrNull(0) as? StatusBarNotification ?: return@hookAfter
                if (sbn.packageName == lastLyricSenderPkg) {
                    val notif = sbn.notification
                    if (notif != null && (hasStatusBarLyricFlag(notif) || sbn.packageName == activeMediaPackageProvider())) {
                        lastLyricSenderPkg = null
                        onLyricCleared(sbn.packageName)
                    }
                }
            }

            HookBridge.log("Stage 2 hooked MiuiNotificationListener for notification lyrics")
            true
        } catch (t: Throwable) {
            HookBridge.logError("NotificationLyricHook.install", t)
            false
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
            // NetEase's normal MediaStyle notification is not a status-bar lyric.
            if (isPlaybackNotice(pkg, ticker)) return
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
        private val NETEASE_NOTICE = Regex("""网易云音乐\s*正在播放(?:中)?[.…。]*""")

        internal fun isPlaybackNotice(pkg: String, ticker: String): Boolean =
            pkg.startsWith("com.netease.cloudmusic") && NETEASE_NOTICE.matches(ticker.trim())

        private const val FLAG_ALWAYS_SHOW_TICKER = 0x01000000
        private const val FLAG_ONLY_UPDATE_TICKER = 0x02000000
    }
}
