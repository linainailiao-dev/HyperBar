package com.hyperlyric.status.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hyperlyric.status.common.config.ConfigRepository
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

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            HyperBarTheme(themeConfig = themeConfig) {
                MainScreen(configRepository = configRepository)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        configRepository.pingSystemUi()
    }
}
