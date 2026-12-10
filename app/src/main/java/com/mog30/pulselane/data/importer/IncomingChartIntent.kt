package com.mog30.pulselane.data.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns

enum class ImportFileType {
    SCP,
    USC,
    SUS,
    UNKNOWN,
}

data class IncomingImportRequest(
    val uri: Uri,
    val displayName: String?,
    val fileType: ImportFileType,
)

object ImportFileTypeDetector {
    fun detectFromFileName(fileName: String?): ImportFileType {
        val normalized = fileName?.trim()?.lowercase() ?: return ImportFileType.UNKNOWN
        return when {
            normalized.endsWith(".scp") -> ImportFileType.SCP
            normalized.endsWith(".usc") -> ImportFileType.USC
            normalized.endsWith(".sus") -> ImportFileType.SUS
            else -> ImportFileType.UNKNOWN
        }
    }

    fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0) {
                            return cursor.getString(nameIndex)
                        }
                    }
                }
            }
        }
        return uri.lastPathSegment
    }

    fun buildRequest(contentResolver: ContentResolver, uri: Uri): IncomingImportRequest {
        val displayName = resolveDisplayName(contentResolver, uri)
        val detectedType = detectFromFileName(displayName).takeIf { it != ImportFileType.UNKNOWN }
            ?: detectFromFileName(uri.lastPathSegment)
        return IncomingImportRequest(
            uri = uri,
            displayName = displayName,
            fileType = detectedType,
        )
    }
}
