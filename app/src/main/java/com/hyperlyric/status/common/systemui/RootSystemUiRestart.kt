package com.hyperlyric.status.common.systemui

import java.io.IOException
import java.util.concurrent.TimeUnit

/** Only offered after the user confirms the separate legacy-module fallback. */
internal object RootSystemUiRestart {
    // Only the main process, never a wildcard or a PID from saved app status.
    internal val command = """
        old=${'$'}(/system/bin/pidof com.android.systemui) || exit 11
        case "${'$'}old" in ''|0|1|*[!0-9]*) exit 11 ;; esac
        kill -TERM "${'$'}old" || exit 12
        i=0
        while [ "${'$'}i" -lt 15 ]; do
            /system/bin/sleep 1
            new=${'$'}(/system/bin/pidof com.android.systemui)
            case "${'$'}new" in ''|0|1|*[!0-9]*) ;; *) [ "${'$'}new" != "${'$'}old" ] && exit 0 ;; esac
            i=${'$'}((i+1))
        done
        exit 13
    """.trimIndent()

    fun run(): RestartState = try {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        try {
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                RestartState.UNCONFIRMED
            } else {
                when (process.exitValue()) {
                    0 -> RestartState.SUCCESS
                    13 -> RestartState.UNCONFIRMED
                    else -> RestartState.ROOT_FAILED
                }
            }
        } finally {
            process.inputStream.close()
            process.outputStream.close()
        }
    } catch (_: IOException) {
        RestartState.ROOT_FAILED
    } catch (_: SecurityException) {
        RestartState.ROOT_FAILED
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        RestartState.UNCONFIRMED
    }
}
