package com.mog30.pulselane.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mog30.pulselane.audio.OffsetCalibrator
import com.mog30.pulselane.data.db.entity.SettingsEntity
import com.mog30.pulselane.data.db.entity.UiEffectQuality
import com.mog30.pulselane.engine.math.MathUtils
import com.mog30.pulselane.renderer.agsl.EffectShaderPolicy
import com.mog30.pulselane.ui.state.PulseLaneUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: PulseLaneUiState,
    onUpdateSettings: ((SettingsEntity) -> SettingsEntity) -> Unit,
    onRequestImport: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var showCalibrationDialog by remember { mutableStateOf(false) }
    val settings = state.settings
    val shaderPolicy = remember(settings.uiEffectQuality) {
        EffectShaderPolicy.resolve(settings.uiEffectQuality, Build.VERSION.SDK_INT)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(onClick = onBack, shape = RoundedCornerShape(16.dp)) {
                        Text("Back")
                    }
                    Text(
                        text = "Settings & Resource Packs",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                    )
                }
                FilledTonalButton(onClick = onRequestImport, shape = RoundedCornerShape(16.dp)) {
                    Text("Import .scp Pack")
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Left column: Gameplay, Audio & Visual Quality
                Column(
                    modifier = Modifier
                        .weight(0.54f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Gameplay card
                    SettingsSectionCard(title = "Gameplay & Timing") {
                        val preemptMs = (MathUtils.preemptTime(settings.noteSpeed.toDouble()) * 1000.0).roundToInt()
                        SliderSettingRow(
                            label = "Note Speed",
                            valueText = String.format(Locale.US, "%.1f (%d ms)", settings.noteSpeed, preemptMs),
                            value = settings.noteSpeed,
                            range = 1.0f..12.0f,
                            onValueChange = { v ->
                                val rounded = (v * 10f).roundToInt() / 10f
                                onUpdateSettings { it.copy(noteSpeed = rounded) }
                            },
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                SliderSettingRow(
                                    label = "Audio Offset",
                                    valueText = String.format(Locale.US, "%+d ms", settings.audioOffsetMs),
                                    value = settings.audioOffsetMs.toFloat(),
                                    range = -250f..250f,
                                    onValueChange = { v ->
                                        onUpdateSettings { it.copy(audioOffsetMs = v.roundToInt()) }
                                    },
                                )
                            }
                            FilledTonalButton(
                                onClick = { showCalibrationDialog = true },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.padding(start = 8.dp),
                            ) {
                                Text("Calibrate", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        SliderSettingRow(
                            label = "Input / Visual Offset",
                            valueText = String.format(Locale.US, "%+d ms", settings.visualOffsetMs),
                            value = settings.visualOffsetMs.toFloat(),
                            range = -150f..150f,
                            onValueChange = { v ->
                                onUpdateSettings { it.copy(visualOffsetMs = v.roundToInt()) }
                            },
                        )

                        ToggleSettingRow(
                            label = "Mirror Mode",
                            checked = settings.mirrorEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(mirrorEnabled = c) } },
                        )
                        ToggleSettingRow(
                            label = "Simultaneous Note Lines",
                            checked = settings.simLineEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(simLineEnabled = c) } },
                        )
                    }

                    // Audio card
                    SettingsSectionCard(title = "Audio") {
                        SliderSettingRow(
                            label = "BGM Volume",
                            valueText = "${(settings.bgmVolume * 100f).roundToInt()}%",
                            value = settings.bgmVolume,
                            range = 0f..1f,
                            onValueChange = { v -> onUpdateSettings { it.copy(bgmVolume = v) } },
                        )
                        ToggleSettingRow(
                            label = "Sound Effects (SFX)",
                            checked = settings.sfxEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(sfxEnabled = c) } },
                        )
                        SliderSettingRow(
                            label = "SFX Volume",
                            valueText = "${(settings.sfxVolume * 100f).roundToInt()}%",
                            value = settings.sfxVolume,
                            range = 0f..1f,
                            onValueChange = { v -> onUpdateSettings { it.copy(sfxVolume = v) } },
                        )
                    }

                    // Visual & AGSL Shaders card
                    SettingsSectionCard(title = "Expressive Shaders & Effects") {
                        val agslStatus = if (shaderPolicy.useAgsl) {
                            "AGSL RuntimeShader Active (API ${Build.VERSION.SDK_INT})"
                        } else {
                            "Lightweight Gradient Fallback (API ${Build.VERSION.SDK_INT})"
                        }
                        Text(
                            text = agslStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = state.activePalette.primaryColor(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UiEffectQuality.entries.forEach { q ->
                                FilterChip(
                                    selected = settings.uiEffectQuality == q,
                                    onClick = { onUpdateSettings { it.copy(uiEffectQuality = q) } },
                                    label = { Text(q.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                        ToggleSettingRow(
                            label = "Note & Slot Effects",
                            checked = settings.noteEffectEnabled,
                            onCheckedChange = { c ->
                                onUpdateSettings { it.copy(noteEffectEnabled = c, slotEffectEnabled = c, laneEffectEnabled = c) }
                            },
                        )
                    }
                }

                // Right column: Sonolus Resource Pack Selectors
                Column(
                    modifier = Modifier
                        .weight(0.46f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PackSelectorCard(
                        title = "Skin Pack (${state.skinPacks.size})",
                        selectedId = settings.activeSkinId,
                        items = state.skinPacks.map { it.id to it.title },
                        onSelect = { id -> onUpdateSettings { it.copy(activeSkinId = id) } },
                    )
                    PackSelectorCard(
                        title = "Effect / SFX Pack (${state.effectPacks.size})",
                        selectedId = settings.activeEffectId,
                        items = state.effectPacks.map { it.id to it.title },
                        onSelect = { id -> onUpdateSettings { it.copy(activeEffectId = id) } },
                    )
                    PackSelectorCard(
                        title = "Particle Pack (${state.particlePacks.size})",
                        selectedId = settings.activeParticleId,
                        items = state.particlePacks.map { it.id to it.title },
                        onSelect = { id -> onUpdateSettings { it.copy(activeParticleId = id) } },
                    )
                    PackSelectorCard(
                        title = "Background Pack (${state.backgroundPacks.size})",
                        selectedId = settings.activeBackgroundId,
                        items = state.backgroundPacks.map { it.id to it.title },
                        onSelect = { id -> onUpdateSettings { it.copy(activeBackgroundId = id) } },
                    )
                }
            }
        }
    }

    if (showCalibrationDialog) {
        OffsetCalibrationDialog(
            onApplyOffset = { recommendedMs ->
                onUpdateSettings { it.copy(audioOffsetMs = recommendedMs.coerceIn(-250, 250)) }
                showCalibrationDialog = false
            },
            onDismiss = { showCalibrationDialog = false },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun SliderSettingRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun ToggleSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PackSelectorCard(
    title: String,
    selectedId: String?,
    items: List<Pair<String, String>>,
    onSelect: (String?) -> Unit,
) {
    SettingsSectionCard(title = title) {
        PackOptionRow(
            label = "Auto (Level Default / Built-in)",
            selected = selectedId == null,
            onClick = { onSelect(null) },
        )
        for ((id, label) in items) {
            PackOptionRow(
                label = label.ifBlank { id },
                selected = selectedId == id,
                onClick = { onSelect(id) },
            )
        }
    }
}

@Composable
private fun PackOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = "ACTIVE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun OffsetCalibrationDialog(
    onApplyOffset: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val calibrator = remember { OffsetCalibrator(beatIntervalSeconds = 0.5) } // 120 BPM
    val startNano = remember { mutableLongStateOf(System.nanoTime()) }
    var beatPulse by remember { mutableStateOf(false) }
    var tapCount by remember { mutableIntStateOf(0) }
    var lastErrorMs by remember { mutableDoubleStateOf(0.0) }
    var result by remember { mutableStateOf(calibrator.computeResult()) }

    LaunchedEffect(Unit) {
        startNano.longValue = System.nanoTime()
        while (true) {
            val elapsed = (System.nanoTime() - startNano.longValue) / 1_000_000_000.0
            val phase = (elapsed % 0.5) / 0.5
            beatPulse = phase < 0.18
            delay(16L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audio Offset Calibration (120 BPM)", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Tap the pad in rhythm with the pulsing indicator (at least 6 taps).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(if (beatPulse) Color(0xFF38E8FF) else Color(0xFF23304C))
                        .clickable {
                            val nowSec = (System.nanoTime() - startNano.longValue) / 1_000_000_000.0
                            lastErrorMs = calibrator.recordTap(nowSec)
                            tapCount = calibrator.sampleCount
                            result = calibrator.computeResult()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "TAP",
                        fontWeight = FontWeight.Black,
                        color = if (beatPulse) Color(0xFF04131A) else Color.White,
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "Taps: %d • Last: %+.1f ms • Recommended: %+d ms (jitter %.1f ms)",
                        tapCount,
                        lastErrorMs,
                        result.recommendedOffsetMs,
                        result.jitterStdDevMs,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApplyOffset(result.recommendedOffsetMs) },
                enabled = tapCount >= 3,
            ) {
                Text("Apply ${String.format(Locale.US, "%+d ms", result.recommendedOffsetMs)}")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        calibrator.reset()
                        tapCount = 0
                        lastErrorMs = 0.0
                        result = calibrator.computeResult()
                    },
                ) {
                    Text("Reset")
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )
}
