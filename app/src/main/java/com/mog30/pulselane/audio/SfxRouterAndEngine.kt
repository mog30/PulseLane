package com.mog30.pulselane.audio

import android.media.AudioAttributes
import android.media.SoundPool
import com.mog30.pulselane.core.model.sonolus.EffectDataJson
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.world.GameEventBuffer
import com.mog30.pulselane.engine.world.GameEventType
import com.mog30.pulselane.renderer.gl.GameAudioEventSink
import java.io.File

/**
 * All 15 Next SEKAI sound effects from `Sources/sonolus-next-sekai-engine/sekai/lib/effect.py`.
 */
enum class SekaiSfxKind(val sonolusName: String) {
    STAGE("#STAGE"),
    NORMAL_PERFECT("#PERFECT"),
    NORMAL_GREAT("#GREAT"),
    NORMAL_GOOD("#GOOD"),
    FLICK_PERFECT("#PERFECT_ALTERNATIVE"),
    FLICK_GREAT("#GREAT_ALTERNATIVE"),
    FLICK_GOOD("#GOOD_ALTERNATIVE"),
    NORMAL_HOLD("#HOLD"),
    NORMAL_TICK("Sekai Tick"),
    CRITICAL_TAP("Sekai Critical Tap"),
    CRITICAL_FLICK("Sekai Critical Flick"),
    CRITICAL_HOLD("Sekai Critical Hold"),
    CRITICAL_TICK("Sekai Critical Tick"),
    NORMAL_TRACE("Sekai Trace"),
    CRITICAL_TRACE("Sekai Critical Trace");

    companion object {
        private val BY_NAME: Map<String, SekaiSfxKind> = entries.associateBy { it.sonolusName }

        fun fromSonolusName(name: String): SekaiSfxKind? = BY_NAME[name]
    }
}

/**
 * Minimal Zero-GC playback backend consumed by [SfxEventRouter] (implemented by [SoundPoolSfxBackend]
 * on Android and by fake recorders in JVM unit tests).
 */
interface SfxBackend {
    fun hasClip(kind: SekaiSfxKind): Boolean
    fun playOneShot(kind: SekaiSfxKind, volume: Float)
    fun startLoop(kind: SekaiSfxKind, volume: Float)
    fun stopLoop(kind: SekaiSfxKind)
    fun stopAllLoops()
}

/**
 * Pure-JVM Zero-GC SFX router converting [GameEventBuffer] gameplay events into
 * debounced one-shot hits and reference-counted looped slide-hold audio.
 *
 * Enforces Next SEKAI's `SFX_DISTANCE = 0.02s` debounce per sound kind so simultaneous
 * chords never double-trigger or distort the audio mixer.
 */
class SfxEventRouter(
    private val backend: SfxBackend,
) : GameAudioEventSink {

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var volume: Float = 1.0f

    private val lastPlayedTime = DoubleArray(SekaiSfxKind.entries.size) { Double.NEGATIVE_INFINITY }
    private var normalHoldRefCount: Int = 0
    private var criticalHoldRefCount: Int = 0

    fun reset() {
        for (i in lastPlayedTime.indices) {
            lastPlayedTime[i] = Double.NEGATIVE_INFINITY
        }
        normalHoldRefCount = 0
        criticalHoldRefCount = 0
        backend.stopAllLoops()
    }

    override fun onFrameEvents(events: GameEventBuffer) {
        if (!enabled || volume <= 0.001f) {
            if (normalHoldRefCount > 0 || criticalHoldRefCount > 0) {
                normalHoldRefCount = 0
                criticalHoldRefCount = 0
                backend.stopAllLoops()
            }
            return
        }

        val vol = volume.coerceIn(0f, 1f)
        for (i in 0 until events.count) {
            val ev = events.get(i)
            when (ev.type) {
                GameEventType.NOTE_JUDGED -> {
                    if (ev.judgment == Judgment.MISS || ev.judgment == Judgment.NONE) continue
                    if (ev.kind.isDamage) continue
                    val resolved = resolveNoteSfx(ev.kind, ev.judgment)
                    if (resolved != null) {
                        triggerDebounced(resolved, ev.eventTime, vol)
                    }
                }
                GameEventType.EMPTY_LANE_HIT -> {
                    if (backend.hasClip(SekaiSfxKind.STAGE)) {
                        triggerDebounced(SekaiSfxKind.STAGE, ev.eventTime, vol)
                    }
                }
                GameEventType.SLIDE_HOLD_START -> {
                    if (ev.isCritical) {
                        criticalHoldRefCount++
                        if (criticalHoldRefCount == 1) {
                            val loopKind = firstAvailable(SekaiSfxKind.CRITICAL_HOLD, SekaiSfxKind.NORMAL_HOLD)
                            if (loopKind != null) backend.startLoop(loopKind, vol)
                        }
                    } else {
                        normalHoldRefCount++
                        if (normalHoldRefCount == 1) {
                            if (backend.hasClip(SekaiSfxKind.NORMAL_HOLD)) {
                                backend.startLoop(SekaiSfxKind.NORMAL_HOLD, vol)
                            }
                        }
                    }
                }
                GameEventType.SLIDE_HOLD_END -> {
                    if (ev.isCritical) {
                        if (criticalHoldRefCount > 0) criticalHoldRefCount--
                        if (criticalHoldRefCount == 0) {
                            backend.stopLoop(SekaiSfxKind.CRITICAL_HOLD)
                            if (normalHoldRefCount == 0) backend.stopLoop(SekaiSfxKind.NORMAL_HOLD)
                        }
                    } else {
                        if (normalHoldRefCount > 0) normalHoldRefCount--
                        if (normalHoldRefCount == 0) {
                            backend.stopLoop(SekaiSfxKind.NORMAL_HOLD)
                        }
                    }
                }
                GameEventType.LEVEL_COMPLETE -> {
                    normalHoldRefCount = 0
                    criticalHoldRefCount = 0
                    backend.stopAllLoops()
                }
                GameEventType.NONE -> Unit
            }
        }
    }

    private fun triggerDebounced(kind: SekaiSfxKind, eventTime: Double, vol: Float) {
        val ordinal = kind.ordinal
        if (eventTime - lastPlayedTime[ordinal] < SFX_DISTANCE_SECONDS) return
        lastPlayedTime[ordinal] = eventTime
        backend.playOneShot(kind, vol)
    }

    private fun resolveNoteSfx(kind: NoteKind, judgment: Judgment): SekaiSfxKind? {
        val isFlick = kind.hasFlickInput || kind.hasTraceFlickInput
        val isTrace = kind.hasTraceInput
        val isCrit = kind.isCritical

        if (kind.isTick) {
            return if (isCrit) {
                firstAvailable(SekaiSfxKind.CRITICAL_TICK, SekaiSfxKind.NORMAL_TICK, SekaiSfxKind.NORMAL_PERFECT)
            } else {
                firstAvailable(SekaiSfxKind.NORMAL_TICK, SekaiSfxKind.NORMAL_PERFECT)
            }
        }

        if (isFlick) {
            return when (judgment) {
                Judgment.PERFECT -> if (isCrit) {
                    firstAvailable(SekaiSfxKind.CRITICAL_FLICK, SekaiSfxKind.FLICK_PERFECT, SekaiSfxKind.NORMAL_PERFECT)
                } else {
                    firstAvailable(SekaiSfxKind.FLICK_PERFECT, SekaiSfxKind.NORMAL_PERFECT)
                }
                Judgment.GREAT -> firstAvailable(SekaiSfxKind.FLICK_GREAT, SekaiSfxKind.NORMAL_GREAT)
                Judgment.GOOD -> firstAvailable(SekaiSfxKind.FLICK_GOOD, SekaiSfxKind.NORMAL_GOOD)
                else -> null
            }
        }

        if (isTrace) {
            return if (isCrit) {
                firstAvailable(SekaiSfxKind.CRITICAL_TRACE, SekaiSfxKind.NORMAL_TRACE, SekaiSfxKind.CRITICAL_TICK, SekaiSfxKind.NORMAL_PERFECT)
            } else {
                firstAvailable(SekaiSfxKind.NORMAL_TRACE, SekaiSfxKind.NORMAL_TICK, SekaiSfxKind.NORMAL_PERFECT)
            }
        }

        return when (judgment) {
            Judgment.PERFECT -> if (isCrit) {
                firstAvailable(SekaiSfxKind.CRITICAL_TAP, SekaiSfxKind.NORMAL_PERFECT)
            } else {
                firstAvailable(SekaiSfxKind.NORMAL_PERFECT)
            }
            Judgment.GREAT -> firstAvailable(SekaiSfxKind.NORMAL_GREAT, SekaiSfxKind.NORMAL_PERFECT)
            Judgment.GOOD -> firstAvailable(SekaiSfxKind.NORMAL_GOOD, SekaiSfxKind.NORMAL_GREAT)
            else -> null
        }
    }

    private fun firstAvailable(a: SekaiSfxKind): SekaiSfxKind? =
        if (backend.hasClip(a)) a else null

    private fun firstAvailable(a: SekaiSfxKind, b: SekaiSfxKind): SekaiSfxKind? = when {
        backend.hasClip(a) -> a
        backend.hasClip(b) -> b
        else -> null
    }

    private fun firstAvailable(a: SekaiSfxKind, b: SekaiSfxKind, c: SekaiSfxKind): SekaiSfxKind? = when {
        backend.hasClip(a) -> a
        backend.hasClip(b) -> b
        backend.hasClip(c) -> c
        else -> null
    }

    private fun firstAvailable(a: SekaiSfxKind, b: SekaiSfxKind, c: SekaiSfxKind, d: SekaiSfxKind): SekaiSfxKind? = when {
        backend.hasClip(a) -> a
        backend.hasClip(b) -> b
        backend.hasClip(c) -> c
        backend.hasClip(d) -> d
        else -> null
    }

    companion object {
        const val SFX_DISTANCE_SECONDS: Double = 0.02
    }
}

/**
 * Low-latency Android [SoundPool] backend loading unpacked Sonolus [EffectDataJson] clips.
 */
class SoundPoolSfxBackend(
    maxStreams: Int = 16,
) : SfxBackend {

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(maxStreams)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val clipSoundIds = IntArray(SekaiSfxKind.entries.size) { 0 }
    private val activeLoopStreamIds = IntArray(SekaiSfxKind.entries.size) { 0 }

    @Volatile
    private var released: Boolean = false

    fun loadFromEffectPack(effectData: EffectDataJson, audioDir: File) {
        if (released || !audioDir.isDirectory) return
        for (clip in effectData.clips) {
            val kind = SekaiSfxKind.fromSonolusName(clip.name) ?: continue
            val clipFile = File(audioDir, clip.filename)
            if (!clipFile.isFile) continue
            val soundId = runCatching { soundPool.load(clipFile.absolutePath, 1) }.getOrDefault(0)
            if (soundId != 0) {
                clipSoundIds[kind.ordinal] = soundId
            }
        }
    }

    override fun hasClip(kind: SekaiSfxKind): Boolean =
        !released && clipSoundIds[kind.ordinal] != 0

    override fun playOneShot(kind: SekaiSfxKind, volume: Float) {
        if (released) return
        val soundId = clipSoundIds[kind.ordinal]
        if (soundId == 0) return
        soundPool.play(soundId, volume, volume, 1, 0, 1.0f)
    }

    override fun startLoop(kind: SekaiSfxKind, volume: Float) {
        if (released) return
        val idx = kind.ordinal
        val soundId = clipSoundIds[idx]
        if (soundId == 0) return
        if (activeLoopStreamIds[idx] != 0) return
        activeLoopStreamIds[idx] = soundPool.play(soundId, volume, volume, 2, -1, 1.0f)
    }

    override fun stopLoop(kind: SekaiSfxKind) {
        val idx = kind.ordinal
        val streamId = activeLoopStreamIds[idx]
        if (streamId != 0) {
            runCatching { soundPool.stop(streamId) }
            activeLoopStreamIds[idx] = 0
        }
    }

    override fun stopAllLoops() {
        for (i in activeLoopStreamIds.indices) {
            val streamId = activeLoopStreamIds[i]
            if (streamId != 0) {
                runCatching { soundPool.stop(streamId) }
                activeLoopStreamIds[i] = 0
            }
        }
    }

    fun pauseAll() {
        if (!released) runCatching { soundPool.autoPause() }
    }

    fun resumeAll() {
        if (!released) runCatching { soundPool.autoResume() }
    }

    fun release() {
        if (released) return
        released = true
        stopAllLoops()
        runCatching { soundPool.release() }
    }
}
