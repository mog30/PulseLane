package com.mog30.pulselane.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class LevelSourceFormat {
    SCP,
    USC,
    SUS,
    EDITOR_PROJECT,
}

@Entity(
    tableName = "levels",
    indices = [
        Index(value = ["contentHash"]),
        Index(value = ["name"]),
    ],
)
data class LevelEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val title: String,
    val artists: String = "",
    val author: String = "",
    val description: String = "",
    val tagsJson: String = "[]",
    val authorRating: Int? = null,
    val calculatedRating: Float? = null,
    val useAutoRating: Boolean = false,
    val bgmOffsetMs: Double = 0.0,
    val sourceFormat: LevelSourceFormat = LevelSourceFormat.SCP,
    val dataPath: String,
    val bgmPath: String,
    val coverPath: String? = null,
    val previewPath: String? = null,
    val defaultSkinName: String? = null,
    val defaultEffectName: String? = null,
    val defaultParticleName: String? = null,
    val defaultBackgroundName: String? = null,
    val contentHash: String,
    val importedAtMillis: Long,
    val updatedAtMillis: Long = importedAtMillis,
) {
    /**
     * Resolves the difficulty rating shown in UI:
     * - If the author explicitly chose auto rating, prefer [calculatedRating] with fallback to [authorRating].
     * - Otherwise prefer [authorRating] (e.g. from .scp item.json or editor) with fallback to [calculatedRating].
     */
    fun effectiveRating(): Float? = if (useAutoRating) {
        calculatedRating ?: authorRating?.toFloat()
    } else {
        authorRating?.toFloat() ?: calculatedRating
    }
}
