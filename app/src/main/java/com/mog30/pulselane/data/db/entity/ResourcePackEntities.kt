package com.mog30.pulselane.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "skin_packs",
    indices = [
        Index(value = ["contentHash"]),
        Index(value = ["name"]),
    ],
)
data class SkinPackEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val description: String = "",
    val dataPath: String,
    val texturePath: String,
    val thumbnailPath: String? = null,
    val contentHash: String,
    val importedAtMillis: Long,
)

@Entity(
    tableName = "effect_packs",
    indices = [
        Index(value = ["contentHash"]),
        Index(value = ["name"]),
    ],
)
data class EffectPackEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val description: String = "",
    val dataPath: String,
    val audioDirPath: String,
    val thumbnailPath: String? = null,
    val contentHash: String,
    val importedAtMillis: Long,
)

@Entity(
    tableName = "particle_packs",
    indices = [
        Index(value = ["contentHash"]),
        Index(value = ["name"]),
    ],
)
data class ParticlePackEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val description: String = "",
    val dataPath: String,
    val texturePath: String,
    val thumbnailPath: String? = null,
    val contentHash: String,
    val importedAtMillis: Long,
)

@Entity(
    tableName = "background_packs",
    indices = [
        Index(value = ["contentHash"]),
        Index(value = ["name"]),
    ],
)
data class BackgroundPackEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val description: String = "",
    val dataPath: String,
    val imagePath: String,
    val configurationPath: String? = null,
    val thumbnailPath: String? = null,
    val contentHash: String,
    val importedAtMillis: Long,
)
