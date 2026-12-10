package com.mog30.pulselane.ui.gameplay

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mog30.pulselane.audio.PulseLaneAudioCoordinator
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.storage.PackStorageManager
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.renderer.gl.HudSnapshot
import com.mog30.pulselane.renderer.gl.PulseLaneGLRenderer
import com.mog30.pulselane.renderer.gl.PulseLaneGLSurfaceView
import com.mog30.pulselane.renderer.gl.TouchFrameBridge
import com.mog30.pulselane.ui.state.PlayResultSummary
import com.mog30.pulselane.ui.state.PulseLaneUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun GameplayScreen(
    level: LevelEntity,
    autoPlay: Boolean,
    appState: PulseLaneUiState,
    storageManager: PackStorageManager,
    onFinished: (PlayResultSummary) -> Unit,
    onExitToLibrary: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var session by remember(level.id, autoPlay) { mutableStateOf<LoadedGameplaySession?>(null) }
    var loadError by remember(level.id, autoPlay) { mutableStateOf<String?>(null) }
    var isPaused by remember(level.id, autoPlay) { mutableStateOf(false) }
    var hud by remember(level.id, autoPlay) { mutableStateOf(HudSnapshot()) }
    var finishedDispatched by remember(level.id, autoPlay) { mutableStateOf(false) }

    LaunchedEffect(level.id, autoPlay) {
        val result = runCatching {
            GameplaySessionLoader.load(
                level = level,
                settings = appState.settings,
                skinPacks = appState.skinPacks,
                effectPacks = appState.effectPacks,
                particlePacks = appState.particlePacks,
                backgroundPacks = appState.backgroundPacks,
                storageManager = storageManager,
                autoPlay = autoPlay,
            )
        }
        result.fold(
            onSuccess = { session = it },
            onFailure = { loadError = it.message ?: "Failed to load level" },
        )
    }

    if (loadError != null) {
        Box(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Card(shape = RoundedCornerShape(24.dp)) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Failed to Start Chart", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(loadError!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onExitToLibrary) { Text("Back to Library") }
                }
            }
        }
        return
    }

    val activeSession = session
    if (activeSession == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0xFF070912)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = appState.activePalette.primaryColor())
                Text("Loading ${level.title}...", color = Color.White)
            }
        }
        return
    }

    val audioCoordinator = remember(activeSession) {
        PulseLaneAudioCoordinator(
            context = context,
            bgmOffsetSeconds = activeSession.world.bpmOffsetSeconds,
            initialSettings = appState.settings,
            onAudioFocusLost = { isPaused = true },
        )
    }
    val touchBridge = remember(activeSession) { TouchFrameBridge() }
    val glRenderer = remember(activeSession) {
        PulseLaneGLRenderer(
            world = activeSession.world,
            clock = audioCoordinator.clock,
            touchBridge = touchBridge,
            packAssets = activeSession.glAssets,
            audioEventSink = audioCoordinator,
            onHudUpdate = { snapshot -> hud = snapshot },
        )
    }
    var glSurfaceView by remember(activeSession) { mutableStateOf<PulseLaneGLSurfaceView?>(null) }

    // Load BGM & SFX on IO thread, then kick off playback
    LaunchedEffect(activeSession) {
        withContext(Dispatchers.IO) {
            val bgm = activeSession.bgmFile
            if (bgm != null && bgm.isFile) {
                runCatching { audioCoordinator.loadBgm(bgm) }
            }
            val effData = activeSession.effectData
            val effDir = activeSession.effectAudioDir
            if (effData != null && effDir != null && effDir.isDirectory) {
                runCatching { audioCoordinator.loadEffectPack(effData, effDir) }
            }
        }
        audioCoordinator.start()
    }

    // Lifecycle & cleanup
    DisposableEffect(lifecycleOwner, activeSession) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isPaused = true
                    audioCoordinator.pause()
                    glSurfaceView?.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    glSurfaceView?.onResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glSurfaceView?.releaseResources()
            audioCoordinator.release()
        }
    }

    // Dispatch ResultScreen once level completes
    LaunchedEffect(hud.isFinished) {
        if (hud.isFinished && !finishedDispatched) {
            finishedDispatched = true
            audioCoordinator.pause()
            val s = activeSession.world.scoreAndLife
            onFinished(
                PlayResultSummary(
                    levelId = level.id,
                    levelTitle = level.title,
                    levelArtists = level.artists,
                    coverPath = level.coverPath,
                    effectiveRating = level.effectiveRating(),
                    score = s.normalizedScore,
                    accuracy = s.accuracy,
                    maxCombo = s.maxCombo,
                    perfectCount = s.perfectCount,
                    greatCount = s.greatCount,
                    goodCount = s.goodCount,
                    missCount = s.missCount,
                    fastCount = s.fastCount,
                    lateCount = s.lateCount,
                    meanErrorMs = s.meanErrorMs,
                    clearStatus = s.clearStatus,
                    rank = s.rank,
                    isNewBest = false,
                    autoPlay = autoPlay,
                ),
            )
        }
    }

    BackHandler {
        if (!isPaused) {
            isPaused = true
            audioCoordinator.pause()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Isolated OpenGL ES 3.0 Surface
        AndroidView(
            factory = { ctx ->
                PulseLaneGLSurfaceView(ctx, glRenderer).also { glSurfaceView = it }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Minimal Non-Intrusive Gameplay HUD Overlay
        GameplayHudOverlay(
            levelTitle = level.title,
            autoPlay = autoPlay,
            hud = hud,
            accentColor = appState.activePalette.primaryColor(),
            onPauseClick = {
                isPaused = true
                audioCoordinator.pause()
            },
        )

        // Pause Modal
        if (isPaused) {
            PauseOverlay(
                levelTitle = level.title,
                onResume = {
                    isPaused = false
                    audioCoordinator.resume()
                },
                onRestart = {
                    isPaused = false
                    finishedDispatched = false
                    touchBridge.reset()
                    activeSession.world.reset()
                    hud = HudSnapshot()
                    audioCoordinator.start()
                },
                onQuit = {
                    audioCoordinator.pause()
                    onExitToLibrary()
                },
            )
        }
    }
}

@Composable
private fun GameplayHudOverlay(
    levelTitle: String,
    autoPlay: Boolean,
    hud: HudSnapshot,
    accentColor: Color,
    onPauseClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        // Top HUD Strip
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Pause + Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(0.35f),
            ) {
                Surface(
                    onClick = onPauseClick,
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xAA0C101E),
                ) {
                    Text(
                        text = "II",
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Column {
                    Text(
                        text = levelTitle,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (autoPlay) {
                        Text(
                            text = "AUTOPLAY",
                            color = accentColor,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }

            // Center: HP Bar
            val hpFraction = if (hud.maxLife > 0) (hud.life.toFloat() / hud.maxLife.toFloat()).coerceIn(0f, 1f) else 0f
            val hpColor = when {
                hpFraction > 0.45f -> Color(0xFF39E5B6)
                hpFraction > 0.20f -> Color(0xFFFFCA28)
                else -> Color(0xFFFF4D6D)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(220.dp),
            ) {
                LinearProgressIndicator(
                    progress = { hpFraction },
                    color = hpColor,
                    trackColor = Color(0x66FFFFFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
                Text(
                    text = "LIFE ${hud.life}",
                    color = Color(0xCCFFFFFF),
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            // Right: Score + Accuracy
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.weight(0.35f),
            ) {
                Text(
                    text = String.format(Locale.US, "%07d", hud.score),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    text = String.format(Locale.US, "%.2f%%", hud.accuracy * 100.0),
                    color = Color(0xCCDAE6FF),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // Center-Right Combo & Judgment Indicator
        if (hud.combo > 0 || hud.lastJudgment != Judgment.NONE) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (hud.combo >= 2) {
                    Text(
                        text = hud.combo.toString(),
                        color = Color.White,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        text = "COMBO",
                        color = accentColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (hud.lastJudgment != Judgment.NONE) {
                    Spacer(Modifier.height(6.dp))
                    val jColor = when (hud.lastJudgment) {
                        Judgment.PERFECT -> Color(0xFFFFE066)
                        Judgment.GREAT -> Color(0xFFFF75B5)
                        Judgment.GOOD -> Color(0xFF56D8FF)
                        Judgment.MISS -> Color(0xFFFF5252)
                        Judgment.NONE -> Color.Transparent
                    }
                    Text(
                        text = hud.lastJudgment.name,
                        color = jColor,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                    )
                    if (hud.lastJudgment == Judgment.GREAT || hud.lastJudgment == Judgment.GOOD) {
                        val tag = if (hud.lastErrorMs < 0.0) "FAST" else "LATE"
                        Text(
                            text = String.format(Locale.US, "%s %+.0fms", tag, hud.lastErrorMs),
                            color = if (hud.lastErrorMs < 0.0) Color(0xFF66D9FF) else Color(0xFFFF9E80),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PauseOverlay(
    levelTitle: String,
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onQuit: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xBB05070E)),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 36.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("PAUSED", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                Text(
                    text = levelTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onResume,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text("Resume", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = onRestart,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Text("Restart")
                    }
                    OutlinedButton(
                        onClick = onQuit,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Text("Quit")
                    }
                }
            }
        }
    }
}
