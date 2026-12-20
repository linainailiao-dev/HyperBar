package com.hyperlyric.status.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.ui.LocalFinishSettingsEdit
import com.hyperlyric.status.home.MainScreen
import com.hyperlyric.status.home.theme.HyperBarTheme
import com.hyperlyric.status.home.theme.resolveIsDarkTheme

class MainActivity : ComponentActivity() {

    private lateinit var configRepository: ConfigRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configRepository = ConfigRepository.getInstance(applicationContext)
        setContent {
            val themeConfig by configRepository.themeFlow.collectAsStateWithLifecycle()
            val darkTheme = resolveIsDarkTheme(themeConfig)
            var darkCanvas by remember { mutableStateOf(false) }
            // Keep a single owner for system bar appearance, even on a theme change in fullscreen.
            val darkBars = darkTheme || darkCanvas
            DisposableEffect(darkBars) {
                val style = if (darkBars) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            HyperBarTheme(themeConfig = themeConfig) {
                val finishEdit = remember { { configRepository.flushPendingConfig(); Unit } }
                CompositionLocalProvider(LocalFinishSettingsEdit provides finishEdit) {
                    MainScreen(configRepository = configRepository, onDarkCanvasChanged = { darkCanvas = it })
                }
            }
        }
    }

    override fun onPause() {
        configRepository.flushPendingConfig()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        configRepository.pingSystemUi()
    }
}
