package com.mog30.pulselane.data.db

import androidx.room.TypeConverter
import com.mog30.pulselane.data.db.entity.LevelSourceFormat
import com.mog30.pulselane.data.db.entity.UiEffectQuality

class PulseLaneConverters {

    @TypeConverter
    fun fromLevelSourceFormat(value: LevelSourceFormat): String = value.name

    @TypeConverter
    fun toLevelSourceFormat(value: String): LevelSourceFormat =
        LevelSourceFormat.entries.firstOrNull { it.name == value } ?: LevelSourceFormat.SCP

    @TypeConverter
    fun fromUiEffectQuality(value: UiEffectQuality): String = value.name

    @TypeConverter
    fun toUiEffectQuality(value: String): UiEffectQuality =
        UiEffectQuality.entries.firstOrNull { it.name == value } ?: UiEffectQuality.ULTRA
}
