package com.hyperlyric.status.lyric.hook

import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.coordinator.SystemUiBindings

/** A lyric toggle must not tear down another client's tint or clock callbacks. */
internal class StatusBarHookGroups {
    private val shared = HookBridge.Hooks()
    private val clock = HookBridge.Hooks()
    private val lyric = HookBridge.Hooks()
    private var sharedInstalled = false
    private var clockInstalled = false
    private var lyricInstalled = false

    fun needsRetry(plan: SystemUiBindings): Boolean =
        (plan.needsBar && !sharedInstalled) ||
            (plan.needsClockVisibility && !clockInstalled) ||
            (plan.lyrics && !lyricInstalled)

    fun update(
        plan: SystemUiBindings,
        tintAndIsland: () -> Unit,
        clockVisibility: () -> Unit,
        lyricOnly: () -> Unit
    ): Boolean {
        var changed = false
        sharedInstalled = sync(shared, sharedInstalled, plan.needsBar, tintAndIsland) { changed = true }
        clockInstalled = sync(clock, clockInstalled, plan.needsClockVisibility, clockVisibility) { changed = true }
        lyricInstalled = sync(lyric, lyricInstalled, plan.lyrics, lyricOnly) { changed = true }
        return changed
    }

    private inline fun sync(
        group: HookBridge.Hooks,
        wasInstalled: Boolean,
        want: Boolean,
        noinline install: () -> Unit,
        onChanged: () -> Unit
    ): Boolean {
        if (want) {
            if (wasInstalled) return true
            val ok = try {
                group.installChecked {
                    install()
                    !group.isEmpty
                }
            } catch (t: Throwable) {
                HookBridge.logError("StatusBarHookGroups.install", t)
                false
            }
            if (ok) onChanged()
            return ok
        }
        if (!wasInstalled && group.isEmpty) return false
        group.clear()
        onChanged()
        return false
    }
}
