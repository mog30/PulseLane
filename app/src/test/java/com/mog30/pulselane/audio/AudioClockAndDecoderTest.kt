package com.mog30.pulselane.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class AudioClockAndDecoderTest {

    @Test
    fun audioTimestampClockHandlesLeadInPauseSeekAndHardwarePll() {
        var fakeNano = 1_000_000_000L
        val clock = AudioTimestampClock(
            nanoTimeProvider = { fakeNano },
            bgmOffsetSeconds = 0.05,
            audioOffsetSeconds = 0.02,
        )

        clock.start(startSongTimeSeconds = -1.5)
        assertFalse(clock.isPaused())
        assertEquals(-1.5, clock.currentSongTimeSeconds(), 1e-9)

        // Advance 2.0 seconds -> song time = +0.5s
        fakeNano += 2_000_000_000L
        assertEquals(0.5, clock.currentSongTimeSeconds(), 1e-9)
        assertEquals(0.57, clock.currentBgmTrackPositionSeconds(), 1e-9)

        // Hardware timestamp reports audio stream is 10ms ahead (measured songTime = 0.51s)
        clock.updateHardwareTimestamp(audioStreamSeconds = 0.58, timestampNano = fakeNano)
        assertEquals(0.51, clock.currentSongTimeSeconds(), 1e-9)

        // Second small drift (+10ms) gets smoothly PLL-filtered (0.12 * 10ms = +1.2ms)
        fakeNano += 100_000_000L // +0.1s -> predicted 0.61s
        clock.updateHardwareTimestamp(audioStreamSeconds = 0.69, timestampNano = fakeNano) // measured 0.62s
        assertEquals(0.6112, clock.currentSongTimeSeconds(), 1e-6)

        // Pause freezes clock
        clock.pause()
        assertTrue(clock.isPaused())
        val pausedVal = clock.currentSongTimeSeconds()
        fakeNano += 500_000_000L
        assertEquals(pausedVal, clock.currentSongTimeSeconds(), 1e-9)

        // Resume continues smoothly
        clock.resume()
        fakeNano += 250_000_000L
        assertEquals(pausedVal + 0.25, clock.currentSongTimeSeconds(), 1e-9)

        // Seek jumps cleanly
        clock.seekTo(12.34)
        assertEquals(12.34, clock.currentSongTimeSeconds(), 1e-9)
    }

    @Test
    fun offsetCalibratorComputesMeanOffsetAndFiltersOutliers() {
        val cal = OffsetCalibrator(beatIntervalSeconds = 0.5)
        // Player consistently taps ~+28ms late, with one wild +140ms outlier
        val taps = doubleArrayOf(0.526, 1.030, 1.528, 2.028, 2.640, 3.028)
        for (t in taps) {
            cal.recordTap(t)
        }
        val res = cal.computeResult()
        assertEquals(5, res.validSamples)
        assertEquals(28, res.recommendedOffsetMs)
        assertTrue("jitter should be very small (${res.jitterStdDevMs}ms)", res.jitterStdDevMs < 2.0)
    }

    @Test
    fun pcmAudioDecoderParses16BitStereoWavBytesAccurately() {
        val sampleRate = 48_000
        val channels = 2
        val expectedSamples = shortArrayOf(0, 1000, -1000, 32767, -32768, 42)
        val wavBytes = buildWav16(sampleRate, channels, expectedSamples)

        val decoded = PcmAudioDecoder.decodeWavBytes(wavBytes)
        assertEquals(sampleRate, decoded.sampleRate)
        assertEquals(channels, decoded.channelCount)
        assertEquals(3, decoded.frameCount)
        assertEquals(3.0 / 48_000.0, decoded.durationSeconds, 1e-9)
        for (i in expectedSamples.indices) {
            assertEquals("sample[$i]", expectedSamples[i], decoded.samples[i])
        }
    }

    private fun buildWav16(sampleRate: Int, channels: Int, samples: ShortArray): ByteArray {
        val dataSize = samples.size * 2
        val out = ByteArrayOutputStream()
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF)
            out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        writeAscii("RIFF")
        writeIntLE(36 + dataSize)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLE(16)
        writeShortLE(1) // PCM
        writeShortLE(channels)
        writeIntLE(sampleRate)
        writeIntLE(sampleRate * channels * 2)
        writeShortLE(channels * 2)
        writeShortLE(16)
        writeAscii("data")
        writeIntLE(dataSize)
        for (s in samples) {
            writeShortLE(s.toInt())
        }
        return out.toByteArray()
    }
}
