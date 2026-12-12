package com.hyperlyric.status

import android.app.Application
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class HyperLyricApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CoroutineScope(Dispatchers.IO).launch {
            // Previous releases stored one SHA-256-named JSON file per recording.
            val legacy = File(filesDir, "lyric_cache")
            if (!legacy.isDirectory) return@launch
            val entryName = Regex("[a-f0-9]{64}[.]json")
            legacy.listFiles()?.forEach { file ->
                if (file.isFile && entryName.matches(file.name)) file.delete()
            }
            legacy.delete()
        }
    }
}

object ModuleStatus {
    /**
     * Self-hooked by XposedEntry to return true if the module package itself is in scope.
     * Note: Primary activation detection uses SystemUI live heartbeat via ContentProvider,
     * so users only need to enable com.android.systemui in Vector/LSPosed scope.
     */
    @JvmStatic
    fun isSelfHooked(): Boolean = false
}
