package com.mog30.pulselane.data.parser.scp

import com.mog30.pulselane.core.model.sonolus.SonolusJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

object GzipOrPlainJsonReader {

    private const val GZIP_MAGIC_0: Byte = 0x1F
    private const val GZIP_MAGIC_1: Byte = 0x8B.toByte()

    fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == GZIP_MAGIC_0 && bytes[1] == GZIP_MAGIC_1

    fun readBytes(bytes: ByteArray): ByteArray =
        if (isGzip(bytes)) {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        } else {
            bytes
        }

    fun readBytes(input: InputStream): ByteArray {
        val pushback = PushbackInputStream(input, 2)
        val header = ByteArray(2)
        val read = pushback.read(header)
        if (read <= 0) return ByteArray(0)
        pushback.unread(header, 0, read)
        return if (read == 2 && header[0] == GZIP_MAGIC_0 && header[1] == GZIP_MAGIC_1) {
            GZIPInputStream(pushback).use { it.readBytes() }
        } else {
            pushback.readBytes()
        }
    }

    fun readText(bytes: ByteArray): String =
        String(readBytes(bytes), StandardCharsets.UTF_8)

    fun readText(input: InputStream): String =
        String(readBytes(input), StandardCharsets.UTF_8)

    fun <T> decode(
        bytes: ByteArray,
        serializer: KSerializer<T>,
        json: Json = SonolusJson.instance,
    ): T = json.decodeFromString(serializer, readText(bytes))

    fun <T> decode(
        input: InputStream,
        serializer: KSerializer<T>,
        json: Json = SonolusJson.instance,
    ): T = json.decodeFromString(serializer, readText(input))
}
