package com.localdoc.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.repository.SettingsRepository
import com.localdoc.ai.presentation.navigation.LocalDocNavHost
import com.localdoc.ai.presentation.theme.LocalDocTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.observeSettings()
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            LocalDocTheme(
                themeMode = settings.themeMode,
                useDynamicColors = settings.useDynamicColors
            ) {
                LocalDocNavHost()
            }
        }
    }
}
