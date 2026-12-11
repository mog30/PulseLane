package com.mog30.pulselane.ui.editor

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.data.editor.EditorNoteJson
import com.mog30.pulselane.data.editor.EditorProjectJson
import com.mog30.pulselane.ui.library.CoverThumbnail
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val LANE_COUNT = 12
private const val JUDGE_LINE_BOTTOM_RATIO = 0.86f
private const val TIMELINE_SIDE_PADDING_PX = 56f

@Composable
fun LevelEditorScreen(
    initialProject: EditorProjectJson,
    externalCoverPath: String?,
    externalBgmPath: String?,
    statusBanner: String?,
    onPickCover: (projectId: String) -> Unit,
    onPickBgm: (projectId: String) -> Unit,
    onExportUsc: (EditorProjectJson) -> Unit,
    onSave: suspend (EditorProjectJson) -> Result<Unit>,
    onTestPlay: (EditorProjectJson) -> Unit,
    onDismissBanner: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var state by remember(initialProject.id) {
        mutableStateOf(EditorState(project = initialProject))
    }
    var showMetadataDialog by remember { mutableStateOf(false) }
    var showTimingDialog by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var localBanner by remember { mutableStateOf<String?>(null) }

    // Apply newly picked cover/BGM paths returned from MainActivity SAF launchers
    LaunchedEffect(externalCoverPath) {
        if (!externalCoverPath.isNullOrBlank() && externalCoverPath != state.project.coverPath) {
            state = EditorReducer.updateMetadata(state, coverPath = externalCoverPath)
            localBanner = "Cover image updated"
        }
    }
    LaunchedEffect(externalBgmPath) {
        if (!externalBgmPath.isNullOrBlank() && externalBgmPath != state.project.bgmPath) {
            state = EditorReducer.updateMetadata(state, bgmPath = externalBgmPath)
            localBanner = "BGM audio attached"
        }
    }

    val handleExitRequest = {
        if (state.isDirty) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(onBack = handleExitRequest)

    val maxBeatInChart = remember(state.project.slides, state.project.bpms, state.project.timeScales) {
        val noteMax = state.project.slides.flatten().maxOfOrNull { it.beat } ?: 0.0
        val bpmMax = state.project.bpms.maxOfOrNull { it.beat } ?: 0.0
        val tsMax = state.project.timeScales.maxOfOrNull { it.beat } ?: 0.0
        max(64.0, ceil(maxOf(noteMax, bpmMax, tsMax) / 16.0) * 16.0 + 32.0)
    }

    val activeBanner = localBanner ?: statusBanner

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E1A))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Top Editor Bar
        EditorTopBar(
            state = state,
            isSaving = isSaving,
            onBack = handleExitRequest,
            onOpenMeta = { showMetadataDialog = true },
            onUndo = { state = EditorReducer.undo(state) },
            onRedo = { state = EditorReducer.redo(state) },
            onExportUsc = { onExportUsc(state.project) },
            onSave = {
                if (!isSaving) {
                    isSaving = true
                    scope.launch {
                        val res = onSave(state.project)
                        isSaving = false
                        res.fold(
                            onSuccess = {
                                state = state.copy(isDirty = false)
                                localBanner = "Saved \"${state.project.title}\" to library"
                            },
                            onFailure = { err ->
                                localBanner = "Save failed: ${err.message ?: err.javaClass.simpleName}"
                            },
                        )
                    }
                }
            },
            onTestPlay = {
                state = state.copy(isDirty = false)
                onTestPlay(state.project)
            },
        )

        if (activeBanner != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = activeBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            localBanner = null
                            onDismissBanner()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("OK")
                    }
                }
            }
        }

        // Main Workspace: Left Tool Rail + Center Interactive 12-Lane Timeline
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorToolRail(
                state = state,
                onSelectTool = { tool ->
                    state = state.copy(
                        selectedTool = tool,
                        activeSlideIndex = if (tool == EditorTool.SLIDE) state.activeSlideIndex else null,
                    )
                },
                onFinishSlide = { state = EditorReducer.finishSlide(state) },
                onSelectWidth = { w -> state = state.copy(noteWidth = w) },
                onSelectFlickDir = { dir -> state = state.copy(selectedFlickDirection = dir) },
                onSelectEase = { ease -> state = state.copy(selectedConnectorEase = ease) },
                onSelectDivision = { div -> state = state.copy(beatDivision = div) },
                onOpenTimingDialog = { showTimingDialog = true },
                modifier = Modifier
                    .width(214.dp)
                    .fillMaxHeight(),
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditorTimelineCanvas(
                    state = state,
                    onTapLaneBeat = { rawBeat, rawLane ->
                        state = EditorReducer.placeOrEraseAt(state, rawBeat, rawLane)
                    },
                    onScrollDeltaBeats = { deltaBeats ->
                        val nextScroll = (state.scrollBeat + deltaBeats).coerceIn(0.0, maxBeatInChart)
                        state = state.copy(scrollBeat = nextScroll)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                // Bottom Scrub & Zoom Bar
                EditorTimelineFooter(
                    scrollBeat = state.scrollBeat,
                    maxBeat = maxBeatInChart,
                    zoomPxPerBeat = state.zoomPxPerBeat,
                    onScrollBeatChange = { b -> state = state.copy(scrollBeat = b.coerceIn(0.0, maxBeatInChart)) },
                    onZoomChange = { z -> state = state.copy(zoomPxPerBeat = z.coerceIn(44f, 180f)) },
                )
            }
        }
    }

    if (showMetadataDialog) {
        EditorMetadataDialog(
            state = state,
            onPickCover = { onPickCover(state.project.id) },
            onClearCover = { state = EditorReducer.updateMetadata(state, coverPath = null) },
            onPickBgm = { onPickBgm(state.project.id) },
            onClearBgm = { state = EditorReducer.updateMetadata(state, bgmPath = "") },
            onApply = { title, artists, author, description, tags, authorRating, useAutoRating, bgmOffsetMs ->
                state = EditorReducer.updateMetadata(
                    state = state,
                    title = title,
                    artists = artists,
                    author = author,
                    description = description,
                    tags = tags,
                    authorRating = authorRating,
                    useAutoRating = useAutoRating,
                    bgmOffsetMs = bgmOffsetMs,
                )
                showMetadataDialog = false
            },
            onDismiss = { showMetadataDialog = false },
        )
    }

    if (showTimingDialog) {
        EditorTimingDialog(
            state = state,
            onUpsertBpm = { beat, bpm -> state = EditorReducer.upsertBpm(state, beat, bpm) },
            onRemoveBpm = { beat -> state = EditorReducer.removeBpm(state, beat) },
            onUpsertTimeScale = { beat, ts -> state = EditorReducer.upsertTimeScale(state, beat, ts) },
            onRemoveTimeScale = { beat -> state = EditorReducer.removeTimeScale(state, beat) },
            onDismiss = { showTimingDialog = false },
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Unsaved Chart Changes") },
            text = { Text("Leave the level editor without saving your latest edits?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("Keep Editing")
                }
            },
        )
    }
}

@Composable
private fun EditorTopBar(
    state: EditorState,
    isSaving: Boolean,
    onBack: () -> Unit,
    onOpenMeta: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExportUsc: () -> Unit,
    onSave: () -> Unit,
    onTestPlay: () -> Unit,
) {
    val diff = state.difficulty
    val ratingLabel = if (state.project.useAutoRating || state.project.authorRating == null) {
        String.format(Locale.US, "AUTO Lv. %.1f", diff.rating)
    } else {
        String.format(Locale.US, "Lv. %d (Auto %.1f)", state.project.authorRating, diff.rating)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF131A2D),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onBack,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Back")
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenMeta)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = state.project.title.ifBlank { "Untitled Chart" } + if (state.isDirty) " *" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$ratingLabel • ${diff.noteCount} notes • ${String.format(Locale.US, "%.1f", diff.peakNps)} NPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF7CE8FF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            TextButton(
                onClick = onUndo,
                enabled = state.canUndo,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("Undo")
            }
            TextButton(
                onClick = onRedo,
                enabled = state.canRedo,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("Redo")
            }

            FilledTonalButton(
                onClick = onOpenMeta,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Meta")
            }
            OutlinedButton(
                onClick = onExportUsc,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(".usc")
            }
            FilledTonalButton(
                onClick = onSave,
                enabled = !isSaving,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(if (isSaving) "..." else "Save")
            }
            Button(
                onClick = onTestPlay,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39C5BB)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Test Play", color = Color(0xFF06131A), fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun EditorToolRail(
    state: EditorState,
    onSelectTool: (EditorTool) -> Unit,
    onFinishSlide: () -> Unit,
    onSelectWidth: (Int) -> Unit,
    onSelectFlickDir: (ChartFlickDirection) -> Unit,
    onSelectEase: (ChartConnectorEase) -> Unit,
    onSelectDivision: (BeatDivision) -> Unit,
    onOpenTimingDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF131A2D),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "NOTE TOOLS",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF8DA2CE),
                fontWeight = FontWeight.Bold,
            )

            // 2-column tool grid
            EditorTool.entries.chunked(2).forEach { rowTools ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowTools.forEach { tool ->
                        val selected = state.selectedTool == tool
                        val accent = toolAccentColor(tool)
                        CompactPill(
                            label = tool.label,
                            selected = selected,
                            accent = accent,
                            onClick = { onSelectTool(tool) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (state.activeSlideIndex != null) {
                Button(
                    onClick = onFinishSlide,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF35F0A8)),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Finish Active Slide", color = Color(0xFF06131A), fontWeight = FontWeight.Bold)
                }
            }

            // Width selector (1..6 lanes)
            Text(
                text = "WIDTH (${state.noteWidth} lanes)",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF8DA2CE),
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                (1..6).forEach { w ->
                    CompactPill(
                        label = "$w",
                        selected = state.noteWidth == w,
                        accent = Color(0xFF7CE8FF),
                        onClick = { onSelectWidth(w) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Flick direction selector
            if (state.selectedTool == EditorTool.FLICK || state.selectedTool == EditorTool.CRITICAL_FLICK) {
                Text(
                    text = "FLICK DIRECTION",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF8DA2CE),
                    fontWeight = FontWeight.Bold,
                )
                val dirs = listOf(
                    ChartFlickDirection.UP_LEFT to "↖",
                    ChartFlickDirection.UP to "↑",
                    ChartFlickDirection.UP_RIGHT to "↗",
                    ChartFlickDirection.DOWN to "↓",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    dirs.forEach { (dir, symbol) ->
                        CompactPill(
                            label = symbol,
                            selected = state.selectedFlickDirection == dir,
                            accent = Color(0xFFFF5EA8),
                            onClick = { onSelectFlickDir(dir) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Slide curve ease selector
            if (state.selectedTool == EditorTool.SLIDE) {
                Text(
                    text = "SLIDE CURVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF8DA2CE),
                    fontWeight = FontWeight.Bold,
                )
                val eases = listOf(
                    ChartConnectorEase.LINEAR to "Lin",
                    ChartConnectorEase.IN to "In",
                    ChartConnectorEase.OUT to "Out",
                    ChartConnectorEase.IN_OUT to "I/O",
                    ChartConnectorEase.OUT_IN to "O/I",
                )
                eases.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        row.forEach { (ease, lbl) ->
                            CompactPill(
                                label = lbl,
                                selected = state.selectedConnectorEase == ease,
                                accent = Color(0xFF35F0A8),
                                onClick = { onSelectEase(ease) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Beat snap division
            Text(
                text = "BEAT SNAP (${state.beatDivision.label})",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF8DA2CE),
                fontWeight = FontWeight.Bold,
            )
            BeatDivision.entries.chunked(3).forEach { rowDivs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowDivs.forEach { div ->
                        CompactPill(
                            label = div.label,
                            selected = state.beatDivision == div,
                            accent = Color(0xFFA88BFF),
                            onClick = { onSelectDivision(div) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // BPM / TimeScale events trigger
            val currentBpm = state.project.bpms.lastOrNull { it.beat <= state.scrollBeat + 1e-6 }?.bpm
                ?: state.project.bpms.firstOrNull()?.bpm ?: 120.0
            OutlinedButton(
                onClick = onOpenTimingDialog,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "BPM ${String.format(Locale.US, "%.0f", currentBpm)} / TS (${state.project.timeScales.size})",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CompactPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) accent.copy(alpha = 0.24f) else Color(0xFF1D2640)
    val borderColor = if (selected) accent else Color(0xFF2B3759)
    val textColor = if (selected) Color.White else Color(0xFFB4C2DF)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun EditorTimelineCanvas(
    state: EditorState,
    onTapLaneBeat: (rawBeat: Double, rawLane: Int) -> Unit,
    onScrollDeltaBeats: (deltaBeats: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(210, 170, 194, 235)
            textSize = 24f
            typeface = Typeface.MONOSPACE
        }
    }
    val eventPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(255, 255, 214, 102)
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0E1424))
            .border(1.dp, Color(0xFF233050), RoundedCornerShape(16.dp)),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state.scrollBeat, state.zoomPxPerBeat, state.selectedTool, state.noteWidth, state.beatDivision) {
                    detectTapGestures { offset ->
                        val gridLeft = TIMELINE_SIDE_PADDING_PX
                        val gridRight = size.width - TIMELINE_SIDE_PADDING_PX
                        val gridWidth = max(1f, gridRight - gridLeft)
                        val judgeY = size.height * JUDGE_LINE_BOTTOM_RATIO
                        val rawBeat = state.scrollBeat + (judgeY - offset.y) / state.zoomPxPerBeat
                        val normalizedX = ((offset.x - gridLeft) / gridWidth).coerceIn(0f, 0.9999f)
                        val rawLane = floor(normalizedX * LANE_COUNT).toInt() - 6
                        if (rawBeat >= -0.25) {
                            onTapLaneBeat(rawBeat, rawLane)
                        }
                    }
                }
                .pointerInput(state.zoomPxPerBeat) {
                    detectVerticalDragGestures { _, dragAmount ->
                        val deltaBeats = dragAmount / state.zoomPxPerBeat
                        onScrollDeltaBeats(deltaBeats.toDouble())
                    }
                },
        ) {
            val gridLeft = TIMELINE_SIDE_PADDING_PX
            val gridRight = size.width - TIMELINE_SIDE_PADDING_PX
            val gridWidth = max(1f, gridRight - gridLeft)
            val laneWidth = gridWidth / LANE_COUNT
            val judgeY = size.height * JUDGE_LINE_BOTTOM_RATIO
            val pxPerBeat = state.zoomPxPerBeat

            fun laneToX(lane: Double): Float = gridLeft + ((lane + 6.0).toFloat() * laneWidth)
            fun beatToY(beat: Double): Float = judgeY - ((beat - state.scrollBeat).toFloat() * pxPerBeat)

            // 1. Alternating lane shading & lane borders
            for (i in 0 until LANE_COUNT) {
                if (i % 2 == 1) {
                    drawRect(
                        color = Color(0xFF121B30),
                        topLeft = Offset(gridLeft + i * laneWidth, 0f),
                        size = Size(laneWidth, size.height),
                    )
                }
                val x = gridLeft + i * laneWidth
                val isCenter = i == 6
                drawLine(
                    color = if (isCenter) Color(0xFF476094) else Color(0xFF202C49),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = if (isCenter) 2.2f else 1f,
                )
            }
            drawLine(
                color = Color(0xFF3E5688),
                start = Offset(gridLeft, 0f),
                end = Offset(gridLeft, size.height),
                strokeWidth = 2.4f,
            )
            drawLine(
                color = Color(0xFF3E5688),
                start = Offset(gridRight, 0f),
                end = Offset(gridRight, size.height),
                strokeWidth = 2.4f,
            )

            // 2. Visible beat & snap grid lines
            val minVisibleBeat = max(0.0, floor(state.scrollBeat - (size.height - judgeY) / pxPerBeat))
            val maxVisibleBeat = ceil(state.scrollBeat + judgeY / pxPerBeat) + 1.0
            val steps = state.beatDivision.stepsPerBeat
            val startStep = (minVisibleBeat * steps).toInt()
            val endStep = (maxVisibleBeat * steps).toInt()

            for (step in startStep..endStep) {
                val beat = step.toDouble() / steps.toDouble()
                val y = beatToY(beat)
                if (y < -20f || y > size.height + 20f) continue
                val isWholeBeat = step % steps == 0
                val isMeasure = isWholeBeat && ((step / steps) % 4 == 0)
                val color = when {
                    isMeasure -> Color(0xFF5673AD)
                    isWholeBeat -> Color(0xFF2F426C)
                    else -> Color(0xFF1A2540)
                }
                drawLine(
                    color = color,
                    start = Offset(gridLeft, y),
                    end = Offset(gridRight, y),
                    strokeWidth = if (isMeasure) 2.2f else 1f,
                )
                if (isMeasure) {
                    val measureNumber = (step / steps) / 4 + 1
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText("M$measureNumber", 6f, y + 8f, labelPaint)
                    }
                }
            }

            // 3. BPM & TimeScale markers
            for (bpm in state.project.bpms) {
                val y = beatToY(bpm.beat)
                if (y in -24f..(size.height + 24f)) {
                    drawLine(
                        color = Color(0xFFFFD666),
                        start = Offset(gridLeft, y),
                        end = Offset(gridRight, y),
                        strokeWidth = 2f,
                    )
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            "${bpm.bpm.toInt()}",
                            gridRight + 6f,
                            y + 7f,
                            eventPaint,
                        )
                    }
                }
            }
            for (ts in state.project.timeScales) {
                val y = beatToY(ts.beat)
                if (y in -24f..(size.height + 24f)) {
                    drawLine(
                        color = Color(0xFFB388FF),
                        start = Offset(gridLeft, y),
                        end = Offset(gridRight, y),
                        strokeWidth = 1.8f,
                    )
                }
            }

            // 4. Slide connector ribbons
            state.project.slides.forEachIndexed { slideIdx, rawChain ->
                if (rawChain.size < 2) return@forEachIndexed
                val chain = rawChain.sortedBy { it.beat }
                val isActiveSlide = slideIdx == state.activeSlideIndex
                val ribbonColor = when {
                    isActiveSlide -> Color(0x9935F0A8)
                    chain.first().isCritical -> Color(0x88FFD84D)
                    else -> Color(0x8835F0A8)
                }
                for (i in 0 until chain.lastIndex) {
                    val a = chain[i]
                    val b = chain[i + 1]
                    val yA = beatToY(a.beat)
                    val yB = beatToY(b.beat)
                    if (max(yA, yB) < -40f || min(yA, yB) > size.height + 40f) continue
                    drawSlideSegment(
                        a = a,
                        b = b,
                        laneToX = ::laneToX,
                        beatToY = ::beatToY,
                        color = ribbonColor,
                    )
                }
            }

            // 5. Notes
            state.project.slides.forEachIndexed { slideIdx, chain ->
                val isSlideChain = chain.size >= 2 || slideIdx == state.activeSlideIndex
                for (note in chain) {
                    val y = beatToY(note.beat)
                    if (y < -28f || y > size.height + 28f) continue
                    val leftX = laneToX(note.left) + 2f
                    val widthPx = max(8f, (note.size.toFloat() * laneWidth) - 4f)
                    drawEditorNote(
                        note = note,
                        isSlideNode = isSlideChain,
                        leftX = leftX,
                        centerY = y,
                        widthPx = widthPx,
                    )
                }
            }

            // 6. Judgment reference line at scrollBeat
            drawLine(
                color = Color(0xFF39E5FF),
                start = Offset(gridLeft - 10f, judgeY),
                end = Offset(gridRight + 10f, judgeY),
                strokeWidth = 3.5f,
            )
        }
    }
}

private fun DrawScope.drawSlideSegment(
    a: EditorNoteJson,
    b: EditorNoteJson,
    laneToX: (Double) -> Float,
    beatToY: (Double) -> Float,
    color: Color,
) {
    val ease = runCatching { ChartConnectorEase.valueOf(a.connectorEase) }.getOrDefault(ChartConnectorEase.LINEAR)
    val steps = if (ease == ChartConnectorEase.LINEAR || ease == ChartConnectorEase.NONE) 1 else 10
    val path = Path()
    for (s in 0..steps) {
        val t = s.toDouble() / steps.toDouble()
        val f = applyConnectorEase(t, ease)
        val beat = a.beat + (b.beat - a.beat) * t
        val left = a.left + (b.left - a.left) * f
        val x = laneToX(left)
        val y = beatToY(beat)
        if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    for (s in steps downTo 0) {
        val t = s.toDouble() / steps.toDouble()
        val f = applyConnectorEase(t, ease)
        val beat = a.beat + (b.beat - a.beat) * t
        val right = (a.left + a.size) + ((b.left + b.size) - (a.left + a.size)) * f
        path.lineTo(laneToX(right), beatToY(beat))
    }
    path.close()
    drawPath(path = path, color = color)
}

private fun applyConnectorEase(t: Double, ease: ChartConnectorEase): Double = when (ease) {
    ChartConnectorEase.NONE, ChartConnectorEase.LINEAR -> t
    ChartConnectorEase.IN -> t * t
    ChartConnectorEase.OUT -> 1.0 - (1.0 - t) * (1.0 - t)
    ChartConnectorEase.IN_OUT -> if (t < 0.5) 2.0 * t * t else 1.0 - 2.0 * (1.0 - t) * (1.0 - t)
    ChartConnectorEase.OUT_IN -> if (t < 0.5) 0.5 * (1.0 - (1.0 - 2.0 * t) * (1.0 - 2.0 * t)) else 0.5 + 0.5 * (2.0 * t - 1.0) * (2.0 * t - 1.0)
}

private fun DrawScope.drawEditorNote(
    note: EditorNoteJson,
    isSlideNode: Boolean,
    leftX: Float,
    centerY: Float,
    widthPx: Float,
) {
    val noteType = runCatching { ChartNoteType.valueOf(note.noteType) }.getOrDefault(ChartNoteType.DEFAULT)
    val flick = runCatching { ChartFlickDirection.valueOf(note.flickDirection) }.getOrDefault(ChartFlickDirection.NONE)
    val noteHeight = 16f
    val topY = centerY - noteHeight / 2f

    val fillColor = when {
        noteType == ChartNoteType.DAMAGE -> Color(0xFFFF3B5C)
        noteType == ChartNoteType.TRACE -> Color(0xFF5BFF9A)
        note.isCritical -> Color(0xFFFFD84D)
        flick != ChartFlickDirection.NONE -> Color(0xFFFF5EA8)
        isSlideNode -> Color(0xFF35F0A8)
        else -> Color(0xFF39E5FF)
    }

    if (noteType == ChartNoteType.TRACE) {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(leftX, topY + 2f),
            size = Size(widthPx, noteHeight - 4f),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 3f),
        )
    } else {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(leftX, topY),
            size = Size(widthPx, noteHeight),
            cornerRadius = CornerRadius(6f, 6f),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.65f),
            topLeft = Offset(leftX + 3f, topY + 2f),
            size = Size(max(2f, widthPx - 6f), 4f),
            cornerRadius = CornerRadius(3f, 3f),
        )
    }

    // Flick chevron indicator above the note
    if (flick != ChartFlickDirection.NONE) {
        val cx = leftX + widthPx / 2f
        val leanX = when (flick) {
            ChartFlickDirection.UP_LEFT, ChartFlickDirection.DOWN_LEFT -> -10f
            ChartFlickDirection.UP_RIGHT, ChartFlickDirection.DOWN_RIGHT -> 10f
            else -> 0f
        }
        val tipY = if (flick == ChartFlickDirection.DOWN || flick == ChartFlickDirection.DOWN_LEFT || flick == ChartFlickDirection.DOWN_RIGHT) {
            centerY + 20f
        } else {
            centerY - 22f
        }
        val arrowPath = Path().apply {
            moveTo(cx + leanX, tipY)
            lineTo(cx - 10f, centerY - 6f)
            lineTo(cx + 10f, centerY - 6f)
            close()
        }
        drawPath(arrowPath, color = if (note.isCritical) Color(0xFFFFEA8A) else Color(0xFFFF7EC0))
    }
}

@Composable
private fun EditorTimelineFooter(
    scrollBeat: Double,
    maxBeat: Double,
    zoomPxPerBeat: Float,
    onScrollBeatChange: (Double) -> Unit,
    onZoomChange: (Float) -> Unit,
) {
    val measure = (scrollBeat / 4.0).toInt() + 1
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF131A2D),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = String.format(Locale.US, "Beat %.2f (M%d)", scrollBeat, measure),
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF7CE8FF),
                fontWeight = FontWeight.Bold,
            )
            TextButton(
                onClick = { onScrollBeatChange(scrollBeat - 4.0) },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("-4")
            }
            Slider(
                value = scrollBeat.toFloat().coerceIn(0f, maxBeat.toFloat()),
                onValueChange = { onScrollBeatChange(it.toDouble()) },
                valueRange = 0f..maxBeat.toFloat(),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onScrollBeatChange(scrollBeat + 4.0) },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("+4")
            }
            TextButton(
                onClick = { onZoomChange(zoomPxPerBeat - 16f) },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("Z-")
            }
            TextButton(
                onClick = { onZoomChange(zoomPxPerBeat + 16f) },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("Z+")
            }
        }
    }
}

@Composable
private fun EditorMetadataDialog(
    state: EditorState,
    onPickCover: () -> Unit,
    onClearCover: () -> Unit,
    onPickBgm: () -> Unit,
    onClearBgm: () -> Unit,
    onApply: (
        title: String,
        artists: String,
        author: String,
        description: String,
        tags: List<String>,
        authorRating: Int?,
        useAutoRating: Boolean,
        bgmOffsetMs: Double,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(state.project) { mutableStateOf(state.project.title) }
    var artists by remember(state.project) { mutableStateOf(state.project.artists) }
    var author by remember(state.project) { mutableStateOf(state.project.author) }
    var description by remember(state.project) { mutableStateOf(state.project.description) }
    var tagsText by remember(state.project) { mutableStateOf(state.project.tags.joinToString(", ")) }
    var useAutoRating by remember(state.project) { mutableStateOf(state.project.useAutoRating) }
    var authorRatingText by remember(state.project) {
        mutableStateOf(state.project.authorRating?.toString() ?: state.difficulty.suggestedLevel.toString())
    }
    var bgmOffsetText by remember(state.project) { mutableStateOf(state.project.bgmOffsetMs.toString()) }

    val diff = state.difficulty

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Level Metadata, Media & Difficulty", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Cover & BGM pickers
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverThumbnail(
                        coverPath = state.project.coverPath,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilledTonalButton(
                                onClick = onPickCover,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Pick Cover")
                            }
                            if (!state.project.coverPath.isNullOrBlank()) {
                                TextButton(onClick = onClearCover) { Text("Clear") }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalButton(
                                onClick = onPickBgm,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Pick BGM")
                            }
                            if (state.project.bgmPath.isNotBlank()) {
                                TextButton(onClick = onClearBgm) { Text("Clear") }
                            }
                        }
                        Text(
                            text = if (state.project.bgmPath.isBlank()) {
                                "BGM: none attached"
                            } else {
                                "BGM: ${state.project.bgmPath.substringAfterLast('/')}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Live osu!-style auto-difficulty card & author override
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Auto Difficulty: Lv. %.1f (Suggested %d)",
                                diff.rating,
                                diff.suggestedLevel,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Speed %.1f • Chord %.1f • Move %.1f • Tech %.1f",
                                diff.speedRating,
                                diff.chordRating,
                                diff.movementRating,
                                diff.techRating,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Use Auto Difficulty", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = useAutoRating, onCheckedChange = { useAutoRating = it })
                        }
                        if (!useAutoRating) {
                            OutlinedTextField(
                                value = authorRatingText,
                                onValueChange = { authorRatingText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Author Difficulty Level (1..40)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Song Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artists,
                    onValueChange = { artists = it },
                    label = { Text("Artists") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Charter / Author") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = { Text("Tags (comma separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bgmOffsetText,
                    onValueChange = { bgmOffsetText = it },
                    label = { Text("BGM Offset (ms)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedTags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val parsedAuthorRating = authorRatingText.toIntOrNull()?.coerceIn(1, 40)
                    val parsedOffset = bgmOffsetText.toDoubleOrNull() ?: state.project.bgmOffsetMs
                    onApply(
                        title.trim().ifEmpty { "Untitled Chart" },
                        artists.trim(),
                        author.trim(),
                        description.trim(),
                        parsedTags,
                        parsedAuthorRating,
                        useAutoRating,
                        parsedOffset,
                    )
                },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun EditorTimingDialog(
    state: EditorState,
    onUpsertBpm: (beat: Double, bpm: Double) -> Unit,
    onRemoveBpm: (beat: Double) -> Unit,
    onUpsertTimeScale: (beat: Double, ts: Double) -> Unit,
    onRemoveTimeScale: (beat: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultBeat = String.format(Locale.US, "%.2f", EditorReducer.snapBeat(state.scrollBeat, state.beatDivision))
    var bpmBeatText by remember { mutableStateOf(defaultBeat) }
    var bpmValueText by remember {
        mutableStateOf(
            String.format(
                Locale.US,
                "%.1f",
                state.project.bpms.lastOrNull()?.bpm ?: 120.0,
            ),
        )
    }
    var tsBeatText by remember { mutableStateOf(defaultBeat) }
    var tsValueText by remember { mutableStateOf("1.0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("BPM & TimeScale Events", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Add / Update BPM", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = bpmBeatText,
                        onValueChange = { bpmBeatText = it },
                        label = { Text("Beat") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = bpmValueText,
                        onValueChange = { bpmValueText = it },
                        label = { Text("BPM") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            val b = bpmBeatText.toDoubleOrNull() ?: return@FilledTonalButton
                            val v = bpmValueText.toDoubleOrNull() ?: return@FilledTonalButton
                            onUpsertBpm(b, v)
                        },
                    ) {
                        Text("Set")
                    }
                }
                state.project.bpms.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format(Locale.US, "Beat %.2f -> %.2f BPM", item.beat, item.bpm),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (state.project.bpms.size > 1) {
                            TextButton(onClick = { onRemoveBpm(item.beat) }) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text("Add / Update TimeScale", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = tsBeatText,
                        onValueChange = { tsBeatText = it },
                        label = { Text("Beat") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = tsValueText,
                        onValueChange = { tsValueText = it },
                        label = { Text("Scale") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            val b = tsBeatText.toDoubleOrNull() ?: return@FilledTonalButton
                            val v = tsValueText.toDoubleOrNull() ?: return@FilledTonalButton
                            onUpsertTimeScale(b, v)
                        },
                    ) {
                        Text("Set")
                    }
                }
                state.project.timeScales.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format(Locale.US, "Beat %.2f -> %.2fx", item.beat, item.timeScale),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { onRemoveTimeScale(item.beat) }) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

private fun toolAccentColor(tool: EditorTool): Color = when (tool) {
    EditorTool.TAP -> Color(0xFF39E5FF)
    EditorTool.CRITICAL_TAP -> Color(0xFFFFD84D)
    EditorTool.FLICK -> Color(0xFFFF5EA8)
    EditorTool.CRITICAL_FLICK -> Color(0xFFFFB74D)
    EditorTool.TRACE -> Color(0xFF5BFF9A)
    EditorTool.SLIDE -> Color(0xFF35F0A8)
    EditorTool.DAMAGE -> Color(0xFFFF3B5C)
    EditorTool.ERASER -> Color(0xFFA0AEC0)
}
