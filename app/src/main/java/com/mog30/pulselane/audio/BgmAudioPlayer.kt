package com.mog30.pulselane.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Low-latency native Android [AudioTrack] BGM streamer driven on a dedicated urgent-audio thread.
 *
 * Streams pre-decoded 16-bit PCM ([DecodedPcmAudio]) with zero per-chunk allocations and feeds
 * hardware [AudioTimestamp] anchors directly into [AudioTimestampClock] for sub-millisecond A/V sync.
 */
class BgmAudioPlayer(
    private val pcm: DecodedPcmAudio,
    val clock: AudioTimestampClock,
) {
    private var audioTrack: AudioTrack? = null
    private var writerThread: Thread? = null

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(true)
    private val seekTargetSample = AtomicInteger(-1)

    @Volatile
    private var volume: Float = 1.0f

    @Volatile
    private var released: Boolean = false

    fun prepare() {
        if (audioTrack != null || released) return
        val channelMask = if (pcm.channelCount == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val minBufBytes = AudioTrack.getMinBufferSize(
            pcm.sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(pcm.sampleRate)
            .setChannelMask(channelMask)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBufBytes * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        track.setVolume(volume)
        audioTrack = track
    }

    fun start(leadInSeconds: Double = AudioTimestampClock.DEFAULT_LEAD_IN_SECONDS) {
        if (released) return
        if (audioTrack == null) prepare()

        clock.start(startSongTimeSeconds = -leadInSeconds)
        if (running.get()) {
            // Restart on an already-running audio thread: rewind BGM to the very beginning.
            seekTargetSample.set(0)
        }
        paused.set(false)
        if (running.compareAndSet(false, true)) {
            val thread = Thread({ runAudioLoop() }, "PulseLane-BGM-Audio")
            writerThread = thread
            thread.start()
        }
    }

    fun pause() {
        paused.set(true)
        clock.pause()
        runCatching { audioTrack?.pause() }
    }

    fun resume() {
        if (released) return
        paused.set(false)
        clock.resume()
        if (clock.currentBgmTrackPositionSeconds() >= 0.0) {
            runCatching { audioTrack?.play() }
        }
    }

    fun seekTo(songTimeSeconds: Double) {
        clock.seekTo(songTimeSeconds)
        val bgmSec = (songTimeSeconds + clock.bgmOffsetSeconds + clock.audioOffsetSeconds).coerceAtLeast(0.0)
        val frameIndex = (bgmSec * pcm.sampleRate).toInt().coerceIn(0, pcm.frameCount)
        seekTargetSample.set(frameIndex * pcm.channelCount)
    }

    fun setVolume(gain: Float) {
        volume = gain.coerceIn(0f, 1f)
        audioTrack?.setVolume(volume)
    }

    fun stop() {
        running.set(false)
        paused.set(true)
        clock.pause()
        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
        writerThread?.join(250L)
        writerThread = null
    }

    fun release() {
        if (released) return
        released = true
        stop()
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun runAudioLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val track = audioTrack ?: return
        val timestamp = AudioTimestamp()
        val samples = pcm.samples
        val totalSamples = samples.size
        val channels = pcm.channelCount.coerceAtLeast(1)
        val sampleRate = pcm.sampleRate.toDouble()

        var sampleCursor = 0
        var startedTrack = false
        var baseFrameOffset = 0L
        var trackFramesWrittenBase = 0L
        var pollCounter = 0

        while (running.get()) {
            if (paused.get()) {
                Thread.sleep(5L)
                continue
            }

            // Handle pending seek
            val seekSample = seekTargetSample.getAndSet(-1)
            if (seekSample >= 0) {
                sampleCursor = seekSample.coerceIn(0, totalSamples)
                if (startedTrack) {
                    track.pause()
                    track.flush()
                    startedTrack = false
                }
            }

            // Wait cleanly through lead-in until BGM track time reaches 0.0
            val trackPos = clock.currentBgmTrackPositionSeconds()
            if (!startedTrack && trackPos < 0.0) {
                val waitMs = ((-trackPos) * 1000.0).toLong().coerceIn(1L, 8L)
                Thread.sleep(waitMs)
                continue
            }

            if (!startedTrack) {
                if (trackPos > 0.0 && sampleCursor == 0) {
                    val startFrame = (trackPos * sampleRate).toInt().coerceIn(0, pcm.frameCount)
                    sampleCursor = startFrame * channels
                }
                baseFrameOffset = (sampleCursor / channels).toLong()
                trackFramesWrittenBase = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                track.play()
                startedTrack = true
            }

            if (sampleCursor >= totalSamples) {
                // Keep polling hardware timestamp while remaining buffered tail plays out
                if (track.getTimestamp(timestamp)) {
                    val playedFrames = (timestamp.framePosition - trackFramesWrittenBase) + baseFrameOffset
                    if (playedFrames >= 0L) {
                        clock.updateHardwareTimestamp(playedFrames.toDouble() / sampleRate, timestamp.nanoTime)
                    }
                }
                Thread.sleep(8L)
                continue
            }

            val toWrite = min(WRITE_CHUNK_SAMPLES, totalSamples - sampleCursor)
            val written = track.write(samples, sampleCursor, toWrite, AudioTrack.WRITE_BLOCKING)
            if (written > 0) {
                sampleCursor += written
            } else {
                Thread.sleep(4L)
            }

            // Poll hardware AudioTimestamp periodically to discipline PLL clock
            if ((++pollCounter and 3) == 0 && track.getTimestamp(timestamp)) {
                val playedFrames = (timestamp.framePosition - trackFramesWrittenBase) + baseFrameOffset
                if (playedFrames >= 0L) {
                    clock.updateHardwareTimestamp(playedFrames.toDouble() / sampleRate, timestamp.nanoTime)
                }
            }
        }
    }

    companion object {
        private const val WRITE_CHUNK_SAMPLES = 2048
    }
}
