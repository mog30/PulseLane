package com.mog30.pulselane.ui.result

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mog30.pulselane.data.db.entity.UiEffectQuality
import com.mog30.pulselane.engine.judgment.ClearStatus
import com.mog30.pulselane.engine.judgment.ScoreRank
import com.mog30.pulselane.renderer.agsl.PaletteShaderColors
import com.mog30.pulselane.renderer.agsl.liquidMeshEdgeLighting
import com.mog30.pulselane.renderer.agsl.neuralExpressiveSparkle
import com.mog30.pulselane.ui.library.CoverThumbnail
import com.mog30.pulselane.ui.state.PlayResultSummary
import java.util.Locale

@Composable
fun ResultScreen(
    summary: PlayResultSummary,
    palette: PaletteShaderColors,
    effectQuality: UiEffectQuality,
    onRetry: () -> Unit,
    onBackToLibrary: () -> Unit,
) {
    BackHandler(onBack = onBackToLibrary)

    val infinite = rememberInfiniteTransition(label = "result_shader_time")
    val shaderTime by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 62.83f,
        animationSpec = infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Restart),
        label = "result_clock",
    )

    val rankLabel = when (summary.rank) {
        ScoreRank.S_PLUS -> "S+"
        ScoreRank.S -> "S"
        ScoreRank.A -> "A"
        ScoreRank.B -> "B"
        ScoreRank.C -> "C"
        ScoreRank.D -> "D"
    }
    val rankColor = when (summary.rank) {
        ScoreRank.S_PLUS -> Color(0xFFFFE066)
        ScoreRank.S -> Color(0xFF56E8FF)
        ScoreRank.A -> Color(0xFFFF75B5)
        ScoreRank.B -> Color(0xFF81C784)
        ScoreRank.C -> Color(0xFFFFB74D)
        ScoreRank.D -> Color(0xFFE57373)
    }
    val clearLabel = when (summary.clearStatus) {
        ClearStatus.ALL_PERFECT -> "ALL PERFECT"
        ClearStatus.FULL_COMBO -> "FULL COMBO"
        ClearStatus.CLEAR -> "STAGE CLEAR"
        ClearStatus.FAILED -> "STAGE FAILED"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .neuralExpressiveSparkle(
                timeSeconds = shaderTime,
                quality = effectQuality,
                colors = palette,
                intensity = 0.80f,
            )
            .padding(24.dp),
    ) {
        Card(
            shape = RoundedCornerShape(30.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
            modifier = Modifier
                .fillMaxSize()
                .liquidMeshEdgeLighting(
                    timeSeconds = shaderTime,
                    quality = effectQuality,
                    colors = palette,
                    cornerRadiusPx = 72f,
                    borderThicknessPx = 12f,
                    pulse = if (summary.clearStatus == ClearStatus.ALL_PERFECT) 0.9f else 0.45f,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // Left Column: Song Info + Rank Badge
                Column(
                    modifier = Modifier.weight(0.42f).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverThumbnail(
                            coverPath = summary.coverPath,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = summary.levelTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (summary.levelArtists.isNotBlank()) {
                                Text(
                                    text = summary.levelArtists,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = rankLabel,
                            fontSize = 84.sp,
                            fontWeight = FontWeight.Black,
                            color = rankColor,
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = rankColor.copy(alpha = 0.18f),
                        ) {
                            Text(
                                text = clearLabel,
                                color = rankColor,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                        if (summary.isNewBest) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "NEW HIGH SCORE!",
                                color = palette.accentColor(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                            )
                        } else if (summary.autoPlay) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "AUTOPLAY (NOT SAVED)",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryColor()),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Retry", fontWeight = FontWeight.Black, color = Color(0xFF06131A))
                        }
                        FilledTonalButton(
                            onClick = onBackToLibrary,
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Library", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Right Column: Score, Accuracy & Judgment Breakdown
                Column(
                    modifier = Modifier.weight(0.58f).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column {
                            Text("SCORE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = String.format(Locale.US, "%,d", summary.score),
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.White,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("ACCURACY", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = String.format(Locale.US, "%.2f%%", summary.accuracy * 100.0),
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryColor(),
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            JudgmentRow("PERFECT", summary.perfectCount, Color(0xFFFFE066))
                            JudgmentRow("GREAT", summary.greatCount, Color(0xFFFF75B5))
                            JudgmentRow("GOOD", summary.goodCount, Color(0xFF56D8FF))
                            JudgmentRow("MISS", summary.missCount, Color(0xFFFF5252))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatChip("MAX COMBO", "${summary.maxCombo}x")
                        StatChip("FAST / LATE", "${summary.fastCount} / ${summary.lateCount}")
                        StatChip("MEAN OFFSET", String.format(Locale.US, "%+.1f ms", summary.meanErrorMs))
                    }
                }
            }
        }
    }
}

@Composable
private fun JudgmentRow(label: String, count: Int, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black)
        Text(text = count.toString(), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}
