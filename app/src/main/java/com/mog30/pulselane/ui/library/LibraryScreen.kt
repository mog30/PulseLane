package com.mog30.pulselane.ui.library

import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.PlayRecordEntity
import com.mog30.pulselane.renderer.agsl.liquidMeshEdgeLighting
import com.mog30.pulselane.renderer.agsl.neuralExpressiveSparkle
import com.mog30.pulselane.ui.state.LevelSortOrder
import com.mog30.pulselane.ui.state.PulseLaneUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun LibraryScreen(
    state: PulseLaneUiState,
    onSelectLevel: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onSortChange: (LevelSortOrder) -> Unit,
    onToggleRatingMode: (LevelEntity) -> Unit,
    onPlayLevel: (String, Boolean) -> Unit,
    onDeleteLevel: (String) -> Unit,
    onCreateLevel: () -> Unit,
    onEditLevel: (String) -> Unit,
    onRequestImport: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissBanner: () -> Unit,
) {
    val infinite = rememberInfiniteTransition(label = "expressive_shader_time")
    val shaderTime by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 62.83f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 30_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shader_clock",
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "edge_pulse",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .neuralExpressiveSparkle(
                timeSeconds = shaderTime,
                quality = state.settings.uiEffectQuality,
                colors = state.activePalette,
                intensity = 0.72f,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Expressive Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "PulseLane",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Black,
                        color = state.activePalette.primaryColor(),
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                    ) {
                        Text(
                            text = "${state.levels.size} tracks • Speed ${String.format(Locale.US, "%.1f", state.settings.noteSpeed)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.isImporting) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    }
                    FilledTonalButton(
                        onClick = onCreateLevel,
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text("+ Create")
                    }
                    FilledTonalButton(
                        onClick = onRequestImport,
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text("Import .scp / .usc / .sus")
                    }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text("Settings")
                    }
                }
            }

            if (state.statusBanner != null) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = state.statusBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDismissBanner, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("OK")
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (state.levels.isEmpty()) {
                EmptyLibraryOnboarding(
                    onRequestImport = onRequestImport,
                    onCreateLevel = onCreateLevel,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Left Pane: Search, Sort & Scrollable Song List
                    Column(
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight(),
                    ) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = { Text("Search title, artist, charter...") },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            LevelSortOrder.entries.forEach { order ->
                                FilterChip(
                                    selected = state.sortOrder == order,
                                    onClick = { onSortChange(order) },
                                    label = { Text(order.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            items(state.filteredLevels, key = { it.id }) { level ->
                                LevelListCard(
                                    level = level,
                                    selected = level.id == state.selectedLevel?.id,
                                    accentColor = state.activePalette.primaryColor(),
                                    onClick = { onSelectLevel(level.id) },
                                )
                            }
                        }
                    }

                    // Right Pane: Selected Song Expressive Hero Stage
                    val selected = state.selectedLevel
                    if (selected != null) {
                        SelectedLevelHeroCard(
                            level = selected,
                            bestRecord = state.selectedLevelBestRecord,
                            shaderTime = shaderTime,
                            pulse = pulse,
                            state = state,
                            onToggleRatingMode = { onToggleRatingMode(selected) },
                            onPlay = { autoPlay -> onPlayLevel(selected.id, autoPlay) },
                            onEdit = { onEditLevel(selected.id) },
                            onDelete = { onDeleteLevel(selected.id) },
                            modifier = Modifier
                                .weight(0.55f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryOnboarding(
    onRequestImport: () -> Unit,
    onCreateLevel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 36.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Your Library is Empty",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Import Sonolus .scp packs (levels, skins, effects, particles, backgrounds) or standalone .usc / .sus charts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onRequestImport,
                        shape = RoundedCornerShape(20.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text("Import First Chart / Pack", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = onCreateLevel,
                        shape = RoundedCornerShape(20.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Text("Create in Editor", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun LevelListCard(
    level: LevelEntity,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.80f)
    }
    val borderMod = if (selected) {
        Modifier.border(2.dp, accentColor, RoundedCornerShape(18.dp))
    } else {
        Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .then(borderMod)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverThumbnail(
            coverPath = level.coverPath,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = level.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = level.artists.ifBlank { level.author.ifBlank { level.sourceFormat.name } },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DifficultyBadge(level = level)
    }
}

@Composable
private fun SelectedLevelHeroCard(
    level: LevelEntity,
    bestRecord: PlayRecordEntity?,
    shaderTime: Float,
    pulse: Float,
    state: PulseLaneUiState,
    onToggleRatingMode: () -> Unit,
    onPlay: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        ),
        modifier = modifier.liquidMeshEdgeLighting(
            timeSeconds = shaderTime,
            quality = state.settings.uiEffectQuality,
            colors = state.activePalette,
            cornerRadiusPx = 68f,
            borderThicknessPx = 12f,
            pulse = pulse,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                CoverThumbnail(
                    coverPath = level.coverPath,
                    modifier = Modifier
                        .size(124.dp)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(20.dp)),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = level.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (level.artists.isNotBlank()) {
                        Text(
                            text = level.artists,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (level.author.isNotBlank()) {
                        Text(
                            text = "Charter: ${level.author}",
                            style = MaterialTheme.typography.labelMedium,
                            color = state.activePalette.primaryColor(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DifficultyBadge(level = level, onClick = onToggleRatingMode)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = level.sourceFormat.name,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            if (bestRecord != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val badge = when {
                            bestRecord.isAllPerfect -> "ALL PERFECT"
                            bestRecord.isFullCombo -> "FULL COMBO"
                            else -> "BEST CLEAR"
                        }
                        Text(
                            text = "$badge • ${bestRecord.score}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = state.activePalette.accentColor(),
                        )
                        Text(
                            text = "${String.format(Locale.US, "%.2f", bestRecord.accuracy * 100f)}% • ${bestRecord.maxCombo}x",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (level.description.isNotBlank()) {
                Text(
                    text = level.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { onPlay(false) },
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = state.activePalette.primaryColor()),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "PLAY",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFF06131A),
                    )
                }
                FilledTonalButton(
                    onClick = { onPlay(true) },
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text("AUTO", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Text("Edit")
                }
                TextButton(onClick = onDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun DifficultyBadge(
    level: LevelEntity,
    onClick: (() -> Unit)? = null,
) {
    val rating = level.effectiveRating()
    val isAuto = level.useAutoRating || level.authorRating == null
    val text = when {
        rating == null -> "Lv. ?"
        isAuto -> String.format(Locale.US, "Lv. %.1f AUTO", rating)
        else -> "Lv. ${rating.toInt()}"
    }
    val mod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isAuto) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
        modifier = mod,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (isAuto) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun CoverThumbnail(
    coverPath: String?,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = coverPath) {
        value = if (coverPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val file = if (coverPath.startsWith("/")) File(coverPath) else File(context.filesDir, coverPath)
                if (!file.isFile) return@withContext null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
            }
        }
    }

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap!!,
            contentDescription = "Song cover",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF1A2847), Color(0xFF332056)),
                ),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "PL",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                color = Color(0xFF7BE8FF),
            )
        }
    }
}
