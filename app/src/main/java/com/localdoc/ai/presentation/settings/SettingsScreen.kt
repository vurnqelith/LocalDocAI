package com.localdoc.ai.presentation.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.ThemeMode
import com.localdoc.ai.presentation.components.RamMonitorBadge
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    onOpenFolderOrganizer: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val inf = state.settings.inference

    var systemPromptDraft by remember(inf.systemPrompt) { mutableStateOf(inf.systemPrompt) }

    LaunchedEffect(state.feedbackMessage) {
        state.feedbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                actions = {
                    RamMonitorBadge(
                        snapshot = state.ramSnapshot,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Appearance
            item {
                SettingsSectionCard(title = "Appearance") {
                    Text(
                        "Theme",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.label, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    SwitchRow(
                        title = "Dynamic Accent Colors",
                        subtitle = "Match system wallpaper accents (Android 12+). OLED Dark keeps pure #000000 background.",
                        checked = state.settings.useDynamicColors,
                        onCheckedChange = viewModel::setDynamicColors
                    )
                }
            }

            // Inference Settings
            item {
                SettingsSectionCard(title = "Inference Parameters") {
                    SliderSettingRow(
                        title = "Context Window",
                        valueLabel = "${inf.contextWindow} tokens",
                        subtitle = if (inf.contextWindow > 2048) "Higher KV cache RAM usage on 6GB devices" else "Optimal for 6GB RAM",
                        value = inf.contextWindow.toFloat(),
                        valueRange = 512f..4096f,
                        steps = 6,
                        onValueChange = { viewModel.setContextWindow((it / 512f).roundToInt() * 512) }
                    )

                    SliderSettingRow(
                        title = "Temperature",
                        valueLabel = String.format(Locale.US, "%.2f", inf.temperature),
                        subtitle = "Lower = more factual & grounded",
                        value = inf.temperature,
                        valueRange = 0f..1.5f,
                        onValueChange = { viewModel.setTemperature((it * 20f).roundToInt() / 20f) }
                    )

                    SliderSettingRow(
                        title = "Top-P",
                        valueLabel = String.format(Locale.US, "%.2f", inf.topP),
                        subtitle = "Nucleus sampling cutoff",
                        value = inf.topP,
                        valueRange = 0.1f..1.0f,
                        onValueChange = { viewModel.setTopP((it * 20f).roundToInt() / 20f) }
                    )

                    SliderSettingRow(
                        title = "Repeat Penalty",
                        valueLabel = String.format(Locale.US, "%.2f", inf.repeatPenalty),
                        subtitle = "Prevents repetitive loops",
                        value = inf.repeatPenalty,
                        valueRange = 1.0f..1.5f,
                        onValueChange = { viewModel.setRepeatPenalty((it * 20f).roundToInt() / 20f) }
                    )

                    SliderSettingRow(
                        title = "CPU Threads",
                        valueLabel = "${inf.cpuThreads} threads",
                        subtitle = "Detected ${state.coreInfo.performanceCores} performance / ${state.coreInfo.totalCores} total cores (rec: ${state.coreInfo.recommendedThreads})",
                        value = inf.cpuThreads.toFloat(),
                        valueRange = 1f..state.coreInfo.totalCores.coerceAtLeast(2).toFloat(),
                        steps = (state.coreInfo.totalCores - 2).coerceAtLeast(0),
                        onValueChange = { viewModel.setCpuThreads(it.roundToInt()) }
                    )

                    SliderSettingRow(
                        title = "Max Output Tokens",
                        valueLabel = "${inf.maxNewTokens} tokens",
                        subtitle = "Upper bound per response",
                        value = inf.maxNewTokens.toFloat(),
                        valueRange = 128f..1536f,
                        steps = 10,
                        onValueChange = { viewModel.setMaxNewTokens((it / 128f).roundToInt() * 128) }
                    )

                    OutlinedButton(
                        onClick = viewModel::resetDefaults,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null)
                        Spacer(Modifier.padding(end = 6.dp))
                        Text("Reset 6GB RAM Defaults")
                    }
                }
            }

            // System Prompt
            item {
                SettingsSectionCard(title = "System Prompt") {
                    OutlinedTextField(
                        value = systemPromptDraft,
                        onValueChange = { systemPromptDraft = it },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { viewModel.setSystemPrompt(systemPromptDraft.trim()) },
                        enabled = systemPromptDraft.trim() != inf.systemPrompt && systemPromptDraft.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save System Prompt")
                    }
                }
            }

            // Memory & OCR Safety
            item {
                SettingsSectionCard(title = "6GB RAM Protection & OCR") {
                    SwitchRow(
                        title = "Auto-clear KV Cache on Low RAM",
                        subtitle = "Responds to Android ComponentCallbacks2 trim events to avoid Low Memory Killer.",
                        checked = state.settings.autoClearKvOnLowRam,
                        onCheckedChange = viewModel::setAutoClearKvOnLowRam
                    )
                    SwitchRow(
                        title = "Offline OCR Fallback for Scanned PDFs",
                        subtitle = "Runs bundled Google ML Kit Text Recognition when a PDF page has no selectable text.",
                        checked = state.settings.enableOcrFallback,
                        onCheckedChange = viewModel::setEnableOcrFallback
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Free RAM: ${Formatters.formatBytes(state.ramSnapshot.availableBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Indexed chunks: ${state.totalChunksIndexed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = viewModel::clearKvCacheNow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null)
                        Spacer(Modifier.padding(end = 6.dp))
                        Text("Clear KV Cache Now")
                    }
                }
            }

            // Opt-in Internet & Agentic Tools
            item {
                SettingsSectionCard(title = "Internet & Agentic Tools") {
                    SwitchRow(
                        title = "Online Web Tools (OFF by default)",
                        subtitle = if (state.settings.enableOnlineTools) {
                            "ON: General Chat can search DuckDuckGo / Wikipedia and read public URLs. No API keys or cloud LLMs."
                        } else {
                            "OFF: Strictly offline. Zero network connections are ever made."
                        },
                        checked = state.settings.enableOnlineTools,
                        onCheckedChange = viewModel::setEnableOnlineTools
                    )
                    SwitchRow(
                        title = "Enable Agentic Tools",
                        subtitle = "Allows General Chat to use Calculator, Date/Time, Library Search, and (if enabled above) Web Search.",
                        checked = state.settings.enableAgentTools,
                        onCheckedChange = viewModel::setEnableAgentTools
                    )
                    SliderSettingRow(
                        title = "Max Agent Steps",
                        valueLabel = "${state.settings.agentMaxSteps} steps",
                        subtitle = "Higher values help bigger phones (1.7B–4B models); 2–3 is best on smaller devices.",
                        value = state.settings.agentMaxSteps.toFloat(),
                        valueRange = 1f..5f,
                        steps = 3,
                        onValueChange = { viewModel.setAgentMaxSteps(it.roundToInt()) }
                    )
                    OutlinedButton(
                        onClick = onOpenFolderOrganizer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null)
                        Spacer(Modifier.padding(end = 6.dp))
                        Text("Open Phone Folder Organizer")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun SliderSettingRow(
    title: String,
    valueLabel: String,
    subtitle: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
