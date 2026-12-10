package com.mog30.pulselane.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "play_records",
    foreignKeys = [
        ForeignKey(
            entity = LevelEntity::class,
            parentColumns = ["id"],
            childColumns = ["levelId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["levelId"]),
        Index(value = ["playedAtMillis"]),
    ],
)
data class PlayRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val levelId: String,
    val score: Int,
    val accuracy: Float,
    val maxCombo: Int,
    val perfectCount: Int,
    val greatCount: Int,
    val goodCount: Int,
    val badCount: Int,
    val missCount: Int,
    val earlyCount: Int = 0,
    val lateCount: Int = 0,
    val isFullCombo: Boolean,
    val isAllPerfect: Boolean,
    val noteSpeed: Float,
    val mirrorEnabled: Boolean,
    val playedAtMillis: Long,
)
