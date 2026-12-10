package com.mog30.pulselane.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.mog30.pulselane.core.model.sonolus.EffectDataJson
import com.mog30.pulselane.data.db.entity.SettingsEntity
import com.mog30.pulselane.engine.world.GameEventBuffer
import com.mog30.pulselane.renderer.gl.GameAudioEventSink
import java.io.File

/**
 * Unified native audio coordinator combining [BgmAudioPlayer], [AudioTimestampClock],
 * [SoundPoolSfxBackend] / [SfxEventRouter], and Android [AudioFocusRequest] lifecycle handling.
 *
 * Plugs directly into [com.mog30.pulselane.renderer.gl.PulseLaneGLRenderer] as both
 * `PlaybackClock` (`coordinator.clock`) and `GameAudioEventSink` (`coordinator`).
 */
class PulseLaneAudioCoordinator(
    context: Context,
    bgmOffsetSeconds: Double = 0.0,
    initialSettings: SettingsEntity = SettingsEntity(),
    private val onAudioFocusLost: (() -> Unit)? = null,
) : GameAudioEventSink {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    val clock: AudioTimestampClock = AudioTimestampClock(
        bgmOffsetSeconds = bgmOffsetSeconds,
        audioOffsetSeconds = initialSettings.audioOffsetMs / 1000.0,
    )

    private val sfxBackend = SoundPoolSfxBackend(maxStreams = 16)
    val sfxRouter: SfxEventRouter = SfxEventRouter(sfxBackend).apply {
        enabled = initialSettings.sfxEnabled
        volume = initialSettings.sfxVolume
    }

    private var bgmPlayer: BgmAudioPlayer? = null
    private var bgmVolume: Float = initialSettings.bgmVolume

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pause()
            onAudioFocusLost?.invoke()
        }
    }

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        .setOnAudioFocusChangeListener(focusListener)
        .build()

    fun loadBgm(bgmFile: File) {
        bgmPlayer?.release()
        val decoded = PcmAudioDecoder.decodeFile(bgmFile)
        bgmPlayer = BgmAudioPlayer(decoded, clock).apply {
            setVolume(bgmVolume)
            prepare()
        }
    }

    fun loadEffectPack(effectData: EffectDataJson, effectAudioDir: File) {
        sfxBackend.loadFromEffectPack(effectData, effectAudioDir)
    }

    fun applySettings(settings: SettingsEntity) {
        bgmVolume = settings.bgmVolume.coerceIn(0f, 1f)
        bgmPlayer?.setVolume(bgmVolume)
        sfxRouter.enabled = settings.sfxEnabled
        sfxRouter.volume = settings.sfxVolume.coerceIn(0f, 1f)
        clock.audioOffsetSeconds = settings.audioOffsetMs / 1000.0
    }

    fun start(leadInSeconds: Double = AudioTimestampClock.DEFAULT_LEAD_IN_SECONDS) {
        audioManager.requestAudioFocus(focusRequest)
        sfxRouter.reset()
        val player = bgmPlayer
        if (player != null) {
            player.start(leadInSeconds)
        } else {
            clock.start(startSongTimeSeconds = -leadInSeconds)
        }
    }

    fun pause() {
        bgmPlayer?.pause() ?: clock.pause()
        sfxBackend.pauseAll()
    }

    fun resume() {
        audioManager.requestAudioFocus(focusRequest)
        sfxBackend.resumeAll()
        bgmPlayer?.resume() ?: clock.resume()
    }

    fun seekTo(songTimeSeconds: Double) {
        sfxRouter.reset()
        bgmPlayer?.seekTo(songTimeSeconds) ?: clock.seekTo(songTimeSeconds)
    }

    override fun onFrameEvents(events: GameEventBuffer) {
        sfxRouter.onFrameEvents(events)
    }

    fun release() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
        bgmPlayer?.release()
        bgmPlayer = null
        sfxRouter.reset()
        sfxBackend.release()
    }
}
