package com.mog30.pulselane.data.db

import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.LevelSourceFormat
import com.mog30.pulselane.data.db.entity.UiEffectQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PulseLaneDatabaseModelTest {

    private val converters = PulseLaneConverters()

    @Test
    fun roundTripsEnumsAndFallsBackSafely() {
        for (format in LevelSourceFormat.entries) {
            val encoded = converters.fromLevelSourceFormat(format)
            assertEquals(format, converters.toLevelSourceFormat(encoded))
        }
        assertEquals(LevelSourceFormat.SCP, converters.toLevelSourceFormat("UNKNOWN_FORMAT"))

        for (quality in UiEffectQuality.entries) {
            val encoded = converters.fromUiEffectQuality(quality)
            assertEquals(quality, converters.toUiEffectQuality(encoded))
        }
        assertEquals(UiEffectQuality.ULTRA, converters.toUiEffectQuality("UNKNOWN_QUALITY"))
    }

    @Test
    fun resolvesEffectiveRatingAccordingToAuthorPreference() {
        val base = LevelEntity(
            id = "lvl-1",
            name = "test-level",
            title = "Test Song",
            dataPath = "packs/levels/lvl-1/data.json",
            bgmPath = "packs/levels/lvl-1/bgm.mp3",
            contentHash = "abc",
            importedAtMillis = 1_000L,
        )

        assertNull(base.effectiveRating())

        val authorOnly = base.copy(authorRating = 31, calculatedRating = null, useAutoRating = false)
        assertEquals(31.0f, authorOnly.effectiveRating())

        val autoFallback = base.copy(authorRating = null, calculatedRating = 28.4f, useAutoRating = false)
        assertEquals(28.4f, autoFallback.effectiveRating())

        val preferAuthor = base.copy(authorRating = 32, calculatedRating = 29.7f, useAutoRating = false)
        assertEquals(32.0f, preferAuthor.effectiveRating())

        val preferAuto = base.copy(authorRating = 32, calculatedRating = 29.7f, useAutoRating = true)
        assertEquals(29.7f, preferAuto.effectiveRating())

        val autoWithoutCalcFallsBackToAuthor = base.copy(authorRating = 30, calculatedRating = null, useAutoRating = true)
        assertEquals(30.0f, autoWithoutCalcFallsBackToAuthor.effectiveRating())
    }
}
