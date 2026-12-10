package com.mog30.pulselane.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Interleaved 16-bit signed PCM audio buffer ready for zero-allocation low-latency streaming.
 */
class DecodedPcmAudio(
    val samples: ShortArray,
    val sampleRate: Int,
    val channelCount: Int,
) {
    val frameCount: Int = if (channelCount > 0) samples.size / channelCount else 0
    val durationSeconds: Double = if (sampleRate > 0) frameCount.toDouble() / sampleRate.toDouble() else 0.0
}

/**
 * Native audio decoder producing interleaved 16-bit PCM ([DecodedPcmAudio]).
 *
 * Uses a fast zero-codec pure-JVM RIFF/WAV parser for uncompressed 16-bit PCM WAV files,
 * and falls back to Android [MediaExtractor] + [MediaCodec] for OGG Vorbis, MP3, AAC/M4A, and FLAC.
 */
object PcmAudioDecoder {

    private const val DECODE_TIMEOUT_US = 10_000L

    fun decodeFile(file: File): DecodedPcmAudio {
        require(file.isFile) { "Audio file not found: ${file.absolutePath}" }
        val header = ByteArray(12)
        val read = file.inputStream().use { it.read(header) }
        if (read == 12 && isRiffWave(header)) {
            runCatching { return decodeWavBytes(file.readBytes()) }
        }
        return decodeViaMediaCodec(file)
    }

    /**
     * Pure-JVM 16-bit PCM RIFF/WAV parser (supports canonical and extended chunks).
     */
    fun decodeWavBytes(bytes: ByteArray): DecodedPcmAudio {
        require(bytes.size >= 44 && isRiffWave(bytes)) { "Not a valid RIFF/WAVE file" }

        var offset = 12
        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = readIntLE(bytes, offset + 4)
            val chunkDataStart = offset + 8
            if (chunkSize < 0 || chunkDataStart + chunkSize > bytes.size) break

            when (chunkId) {
                "fmt " -> {
                    require(chunkSize >= 16) { "Invalid WAV fmt chunk size: $chunkSize" }
                    audioFormat = readUShortLE(bytes, chunkDataStart)
                    channels = readUShortLE(bytes, chunkDataStart + 2)
                    sampleRate = readIntLE(bytes, chunkDataStart + 4)
                    bitsPerSample = readUShortLE(bytes, chunkDataStart + 14)
                }
                "data" -> {
                    dataOffset = chunkDataStart
                    dataSize = chunkSize
                    break
                }
            }
            // Chunks are word-aligned (padded to even byte boundary)
            offset = chunkDataStart + chunkSize + (chunkSize and 1)
        }

        require(audioFormat == 1) { "Unsupported WAV audio format=$audioFormat (only PCM=1 supported in fast path)" }
        require(bitsPerSample == 16) { "Unsupported WAV bitsPerSample=$bitsPerSample (expected 16)" }
        require(channels in 1..2 && sampleRate > 0 && dataOffset >= 0) { "Malformed WAV header" }

        val sampleCount = dataSize / 2
        val samples = ShortArray(sampleCount)
        var bytePos = dataOffset
        for (i in 0 until sampleCount) {
            val lo = bytes[bytePos].toInt() and 0xFF
            val hi = bytes[bytePos + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort()
            bytePos += 2
        }
        return DecodedPcmAudio(samples = samples, sampleRate = sampleRate, channelCount = channels)
    }

    private fun decodeViaMediaCodec(file: File): DecodedPcmAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            require(trackIndex >= 0 && inputFormat != null) { "No audio track in ${file.name}" }

            extractor.selectTrack(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var outSamples = ShortArray(sampleRate * channelCount * 4)
            var outCount = 0
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val readSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (readSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, readSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, DECODE_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val fmt = codec.outputFormat
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val chunkLen = shortBuf.remaining()
                            if (outCount + chunkLen > outSamples.size) {
                                val newCap = maxOf(outSamples.size * 2, outCount + chunkLen)
                                outSamples = outSamples.copyOf(newCap)
                            }
                            shortBuf.get(outSamples, outCount, chunkLen)
                            outCount += chunkLen
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val trimmed = if (outCount == outSamples.size) outSamples else outSamples.copyOf(outCount)
            return DecodedPcmAudio(samples = trimmed, sampleRate = sampleRate, channelCount = channelCount)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun isRiffWave(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()

    private fun readUShortLE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readIntLE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
}
