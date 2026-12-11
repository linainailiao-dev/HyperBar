package com.hyperlyric.status.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.hyperlyric.status.data.ConfigRepository
import com.hyperlyric.status.ui.theme.HyperStatusLyricTheme

class MainActivity : ComponentActivity() {

    private lateinit var configRepository: ConfigRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        configRepository = ConfigRepository.getInstance(applicationContext)
        setContent {
            HyperStatusLyricTheme {
                MainScreen(configRepository = configRepository)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        configRepository.pingSystemUi()
    }
}
