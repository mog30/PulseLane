package com.mog30.pulselane.renderer.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import com.mog30.pulselane.core.model.sonolus.BackgroundConfigurationJson
import com.mog30.pulselane.core.model.sonolus.BackgroundDataJson
import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.SkinDataJson
import com.mog30.pulselane.engine.judgment.ClearStatus
import com.mog30.pulselane.engine.judgment.InputAssignmentSolver
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.MutableTouch
import com.mog30.pulselane.engine.world.GameEventBuffer
import com.mog30.pulselane.engine.world.GameEventType
import com.mog30.pulselane.engine.world.GameWorld
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Authoritative song-time provider (implemented by Stage 4 low-latency Audio Engine or monotonic clock).
 */
interface PlaybackClock {
    fun currentSongTimeSeconds(): Double
    fun isPaused(): Boolean
}

/**
 * Default monotonic clock based on [System.nanoTime] for standalone/silent simulation & fallback.
 */
class MonotonicPlaybackClock(
    private val leadInSeconds: Double = 1.5,
) : PlaybackClock {
    private var startNano: Long = System.nanoTime()
    private var pausedAtSeconds: Double = -leadInSeconds

    @Volatile
    private var paused: Boolean = false

    fun reset(startOffsetSeconds: Double = -leadInSeconds) {
        startNano = System.nanoTime() - (startOffsetSeconds * 1_000_000_000.0).toLong()
        pausedAtSeconds = startOffsetSeconds
    }

    fun setPaused(isPaused: Boolean) {
        if (paused == isPaused) return
        if (isPaused) {
            pausedAtSeconds = currentSongTimeSeconds()
            paused = true
        } else {
            startNano = System.nanoTime() - (pausedAtSeconds * 1_000_000_000.0).toLong()
            paused = false
        }
    }

    override fun currentSongTimeSeconds(): Double {
        if (paused) return pausedAtSeconds
        return (System.nanoTime() - startNano) / 1_000_000_000.0
    }

    override fun isPaused(): Boolean = paused
}

/**
 * Hook invoked on the GL thread with the current frame's Zero-GC [GameEventBuffer]
 * so Stage 4's low-latency audio engine can fire SFX with sub-millisecond latency.
 */
fun interface GameAudioEventSink {
    fun onFrameEvents(events: GameEventBuffer)
}

/**
 * Lightweight immutable HUD state snapshot pushed asynchronously from GL thread to Compose UI.
 */
data class HudSnapshot(
    val score: Int = 0,
    val combo: Int = 0,
    val maxCombo: Int = 0,
    val life: Int = 1000,
    val maxLife: Int = 1000,
    val accuracy: Double = 1.0,
    val lastJudgment: Judgment = Judgment.NONE,
    val lastErrorMs: Double = 0.0,
    val clearStatus: ClearStatus = ClearStatus.CLEAR,
    val isFinished: Boolean = false,
    val songTimeSeconds: Double = 0.0,
)

data class GlPackAssets(
    val skinTextureFile: File? = null,
    val skinData: SkinDataJson? = null,
    val particleTextureFile: File? = null,
    val particleData: ParticleDataJson? = null,
    val backgroundImageFile: File? = null,
    val backgroundData: BackgroundDataJson = BackgroundDataJson(),
    val backgroundConfig: BackgroundConfigurationJson = BackgroundConfigurationJson(),
    val backgroundDimAlpha: Float = BackgroundRenderer.DEFAULT_DIM_ALPHA,
)

/**
 * Dedicated OpenGL ES 3.0 renderer for PulseLane, strictly isolated from Jetpack Compose recompositions.
 * Performs Zero-GC frame simulation, batching, and rendering in `onDrawFrame`.
 */
class PulseLaneGLRenderer(
    val world: GameWorld,
    val clock: PlaybackClock,
    val touchBridge: TouchFrameBridge,
    private val packAssets: GlPackAssets = GlPackAssets(),
    private val audioEventSink: GameAudioEventSink? = null,
    private val onHudUpdate: ((HudSnapshot) -> Unit)? = null,
) : GLSurfaceView.Renderer {

    private val batch = QuadBatchRenderer()
    private var skinAtlas: GlTextureAtlas? = null
    private var particleAtlas: GlTextureAtlas? = null
    private var backgroundAtlas: GlTextureAtlas? = null

    private var backgroundRenderer = BackgroundRenderer(
        data = packAssets.backgroundData,
        config = packAssets.backgroundConfig,
        dimAlpha = packAssets.backgroundDimAlpha,
        hasTexture = false,
    )
    private var stageAndNoteRenderer = StageAndNoteRenderer(uvTable = null)
    private var connectorRenderer = ConnectorRenderer(uvTable = null)
    private var particleSystem = ParticleSystemRenderer(uvTable = null, particleData = packAssets.particleData)

    // Preallocated per-frame touch array (Zero-GC)
    private val frameTouches: Array<MutableTouch> = Array(InputAssignmentSolver.MAX_TOUCHES) { MutableTouch() }

    @Volatile
    var viewportWidth: Int = 1920
        private set

    @Volatile
    var viewportHeight: Int = 1080
        private set

    private var aspectRatio: Float = (16.0 / 9.0).toFloat()
    private var lastFrameTimeSeconds: Double = Double.NaN
    private var lastHudPushTimeNano: Long = 0L
    private var lastJudgment: Judgment = Judgment.NONE
    private var lastErrorMs: Double = 0.0
    private var lastReportedCombo: Int = -1
    private var lastReportedScore: Int = -1
    private var lastReportedLife: Int = -1
    private var lastReportedFinished: Boolean = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.03f, 0.04f, 0.08f, 1.0f)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        batch.initGl()
        loadPackTextures()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        viewportWidth = w
        viewportHeight = h
        aspectRatio = w.toFloat() / h.toFloat()
        GLES30.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val now = clock.currentSongTimeSeconds()
        val paused = clock.isPaused()
        val dt = if (lastFrameTimeSeconds.isNaN() || paused) {
            0.0
        } else {
            (now - lastFrameTimeSeconds).coerceIn(0.0, 0.1)
        }
        lastFrameTimeSeconds = now

        if (!paused) {
            val touchCount = touchBridge.drainFrameTouches(frameTouches, now, if (dt > 0.0) dt else 1.0 / 60.0)
            world.step(now, dt, frameTouches, touchCount)
            particleSystem.consumeEvents(world.events, world.layout)
            audioEventSink?.onFrameEvents(world.events)
            particleSystem.update(dt.toFloat())
            captureLastJudgment(world.events)
        }

        val writer = batch.writer
        val aspect = aspectRatio

        // Pass 0: Background image + mask/dim scrim
        backgroundRenderer.emitBackground(aspect.toDouble(), world.layout, writer)
        batch.flush(aspect, backgroundAtlas, additive = false)

        // Pass 1: Stage lanes, dividers, borders, judgment line, and slot flashes
        stageAndNoteRenderer.emitStage(world, writer)
        particleSystem.emitSlotEffects(world.layout, writer)
        batch.flush(aspect, skinAtlas, additive = false)

        // Pass 2: Slide / guide / damage connector ribbons and active slide heads
        connectorRenderer.emitConnectors(world, writer)
        batch.flush(aspect, skinAtlas, additive = false)

        // Pass 3: SimLines, notes, ticks, and flick arrows
        stageAndNoteRenderer.emitSimLines(world, writer)
        stageAndNoteRenderer.emitNotes(world, writer)
        batch.flush(aspect, skinAtlas, additive = false)

        // Pass 4: Additive particle hit bursts
        particleSystem.emitParticles(writer)
        batch.flush(aspect, particleAtlas, additive = true)

        maybeNotifyHud(now)
    }

    fun releaseGl() {
        batch.release()
        skinAtlas?.release()
        skinAtlas = null
        particleAtlas?.release()
        particleAtlas = null
        backgroundAtlas?.release()
        backgroundAtlas = null
    }

    private fun loadPackTextures() {
        skinAtlas?.release()
        skinAtlas = null
        val skinFile = packAssets.skinTextureFile
        val skinData = packAssets.skinData
        if (skinFile != null && skinFile.isFile && skinData != null) {
            val uv = SpriteAtlasUvTable.fromSkinData(skinData)
            skinAtlas = runCatching { GlTextureAtlas.loadFromFile(skinFile, uv, skinData.interpolation) }.getOrNull()
        }

        particleAtlas?.release()
        particleAtlas = null
        val pFile = packAssets.particleTextureFile
        val pData = packAssets.particleData
        if (pFile != null && pFile.isFile && pData != null) {
            val uv = SpriteAtlasUvTable.fromParticleData(pData)
            particleAtlas = runCatching { GlTextureAtlas.loadFromFile(pFile, uv, pData.interpolation) }.getOrNull()
        }

        backgroundAtlas?.release()
        backgroundAtlas = null
        val bgFile = packAssets.backgroundImageFile
        if (bgFile != null && bgFile.isFile) {
            val fullUv = SpriteAtlasUvTable(1, 1, floatArrayOf(0f, 0f, 1f, 1f), emptyMap())
            backgroundAtlas = runCatching { GlTextureAtlas.loadFromFile(bgFile, fullUv, interpolation = true) }.getOrNull()
        }

        backgroundRenderer = BackgroundRenderer(
            data = packAssets.backgroundData,
            config = packAssets.backgroundConfig,
            dimAlpha = packAssets.backgroundDimAlpha,
            hasTexture = backgroundAtlas != null,
        )
        stageAndNoteRenderer = StageAndNoteRenderer(skinAtlas?.uvTable)
        connectorRenderer = ConnectorRenderer(skinAtlas?.uvTable)
        particleSystem = ParticleSystemRenderer(particleAtlas?.uvTable, pData)
    }

    private fun captureLastJudgment(events: GameEventBuffer) {
        for (i in 0 until events.count) {
            val ev = events.get(i)
            if (ev.type == GameEventType.NOTE_JUDGED && ev.judgment != Judgment.NONE) {
                lastJudgment = ev.judgment
                lastErrorMs = ev.errorSeconds * 1000.0
            }
        }
    }

    private fun maybeNotifyHud(nowSeconds: Double) {
        val callback = onHudUpdate ?: return
        val s = world.scoreAndLife
        val nowNano = System.nanoTime()
        val stateChanged = s.combo != lastReportedCombo ||
            s.normalizedScore != lastReportedScore ||
            s.life != lastReportedLife ||
            world.isFinished != lastReportedFinished

        if (!stateChanged && nowNano - lastHudPushTimeNano < HUD_THROTTLE_NANOS) return

        lastHudPushTimeNano = nowNano
        lastReportedCombo = s.combo
        lastReportedScore = s.normalizedScore
        lastReportedLife = s.life
        lastReportedFinished = world.isFinished

        callback(
            HudSnapshot(
                score = s.normalizedScore,
                combo = s.combo,
                maxCombo = s.maxCombo,
                life = s.life,
                maxLife = s.maxLife,
                accuracy = s.accuracy,
                lastJudgment = lastJudgment,
                lastErrorMs = lastErrorMs,
                clearStatus = s.clearStatus,
                isFinished = world.isFinished,
                songTimeSeconds = nowSeconds,
            ),
        )
    }

    companion object {
        private const val HUD_THROTTLE_NANOS = 33_000_000L // ~30Hz idle, instant on judgment change
    }
}

/**
 * Isolated OpenGL ES 3.0 [GLSurfaceView] routing touch events directly to [TouchFrameBridge]
 * without triggering Jetpack Compose recompositions.
 */
class PulseLaneGLSurfaceView(
    context: Context,
    val gameRenderer: PulseLaneGLRenderer,
) : GLSurfaceView(context) {

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(gameRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toDouble()
        val h = height.toDouble()
        if (w > 0.0 && h > 0.0) {
            gameRenderer.touchBridge.onMotionEvent(
                event = event,
                viewportWidth = w,
                viewportHeight = h,
                layout = gameRenderer.world.layout,
                nowSeconds = gameRenderer.clock.currentSongTimeSeconds(),
            )
        }
        return true
    }

    fun releaseResources() {
        queueEvent {
            gameRenderer.releaseGl()
        }
    }
}
