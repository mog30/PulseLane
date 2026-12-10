package com.mog30.pulselane.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class UiEffectQuality {
    ULTRA,
    BALANCED,
    BATTERY_SAVER,
}

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val noteSpeed: Float = 6.0f,
    val audioOffsetMs: Int = 0,
    val visualOffsetMs: Int = 0,
    val mirrorEnabled: Boolean = false,
    val sfxEnabled: Boolean = true,
    val sfxVolume: Float = 1.0f,
    val bgmVolume: Float = 1.0f,
    val simLineEnabled: Boolean = true,
    val laneEffectEnabled: Boolean = true,
    val noteEffectEnabled: Boolean = true,
    val slotEffectEnabled: Boolean = true,
    val uiEffectQuality: UiEffectQuality = UiEffectQuality.ULTRA,
    val activeSkinId: String? = null,
    val activeEffectId: String? = null,
    val activeParticleId: String? = null,
    val activeBackgroundId: String? = null,
) {
    companion object {
        const val SINGLETON_ID = 0
    }
}
