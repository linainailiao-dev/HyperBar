package com.hyperlyric.status.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.lyric.engine.OnlineLyricFetcher
import com.hyperlyric.status.lyric.model.TrackMetadata

/**
 * Cross-process bridge between com.android.systemui (Xposed hook) and this companion app.
 * Allows SystemUI to:
 * 1. Fetch current AppConfig without needing world-readable SharedPreferences
 * 2. Request bilingual synced lyrics (fresh online lookup in the companion app process)
 * 3. Report live hook telemetry & activation heartbeat back to the companion UI
 */
class LyricProvider : ContentProvider() {

    private val fetcher by lazy { OnlineLyricFetcher() }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val caller = callingPackage
        val isTrustedCaller = caller == null ||
            caller == IpcContract.SYSTEMUI_PACKAGE ||
            caller == IpcContract.MODULE_PACKAGE ||
            caller == "android"

        val configRepo = ConfigRepository.getInstance(ctx)

        return when (method) {
            IpcContract.METHOD_GET_CONFIG -> {
                Bundle().apply {
                    putString(IpcContract.KEY_CONFIG_JSON, configRepo.getConfig().toJson())
                }
            }

            IpcContract.METHOD_FETCH_LYRIC -> {
                if (!isTrustedCaller) return Bundle()
                val title = extras?.getString(IpcContract.KEY_TITLE).orEmpty()
                val artist = extras?.getString(IpcContract.KEY_ARTIST).orEmpty()
                val album = extras?.getString(IpcContract.KEY_ALBUM).orEmpty()
                val durationMs = extras?.getLong(IpcContract.KEY_DURATION_MS, 0L) ?: 0L
                val pkg = extras?.getString(IpcContract.KEY_PACKAGE_NAME).orEmpty()
                val track = fetcher.fetchBilingualLyric(
                    TrackMetadata(
                        packageName = pkg,
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durationMs
                    )
                )
                Bundle().apply {
                    if (track != null) {
                        putString(IpcContract.KEY_LYRIC_JSON, track.toJson())
                    }
                }
            }

            IpcContract.METHOD_REPORT_STATUS -> {
                if (!isTrustedCaller) return Bundle()
                val statusJson = extras?.getString(IpcContract.KEY_STATUS_JSON)
                if (statusJson.isNullOrBlank()) return Bundle()
                val status = SystemUiStatus.fromJson(statusJson)
                configRepo.saveStatus(status)
                val approved = caller == IpcContract.SYSTEMUI_PACKAGE && status.connected &&
                    status.systemUiPid == Binder.getCallingPid() &&
                    configRepo.systemUiRestart.onSystemUiReport(
                        status.systemUiPid, extras.getString(IpcContract.KEY_RESTART_REQUEST)
                    )
                Bundle().apply {
                    putBoolean("ok", true)
                    if (approved) putBoolean(IpcContract.KEY_RESTART_APPROVED, true)
                }
            }

            IpcContract.METHOD_GET_STATUS -> {
                Bundle().apply {
                    putString(IpcContract.KEY_STATUS_JSON, configRepo.getStatus().toJson())
                }
            }

            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
