package com.mog30.pulselane.ui.state

import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.LevelSourceFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryFilterLogicTest {

    private fun makeLevel(
        id: String,
        title: String,
        artists: String = "",
        author: String = "",
        authorRating: Int? = null,
        calculatedRating: Float? = null,
        useAutoRating: Boolean = false,
        importedAt: Long = 0L,
    ): LevelEntity = LevelEntity(
        id = id,
        name = id,
        title = title,
        artists = artists,
        author = author,
        authorRating = authorRating,
        calculatedRating = calculatedRating,
        useAutoRating = useAutoRating,
        sourceFormat = LevelSourceFormat.SCP,
        dataPath = "/tmp/$id.json",
        bgmPath = "/tmp/$id.ogg",
        contentHash = "hash_$id",
        importedAtMillis = importedAt,
    )

    @Test
    fun filterAndSortMatchesQueryAndRespectsEffectiveDifficulty() {
        val levels = listOf(
            makeLevel("a", "Tell Your World", artists = "kz", authorRating = 22, calculatedRating = 21.5f, useAutoRating = false, importedAt = 100L),
            makeLevel("b", "The Intense Voice", artists = "cosMo", authorRating = 33, calculatedRating = 35.2f, useAutoRating = true, importedAt = 300L),
            makeLevel("c", "Bug", artists = "Kairiki Bear", author = "Mikhail", authorRating = 30, calculatedRating = 29.0f, useAutoRating = false, importedAt = 200L),
        )

        // Default RECENT sort: b (300), c (200), a (100)
        assertEquals(
            listOf("b", "c", "a"),
            LibraryFilterLogic.filterAndSort(levels, "", LevelSortOrder.RECENT).map { it.id },
        )

        // TITLE sort: Bug, Tell Your World, The Intense Voice
        assertEquals(
            listOf("c", "a", "b"),
            LibraryFilterLogic.filterAndSort(levels, "", LevelSortOrder.TITLE).map { it.id },
        )

        // DIFFICULTY_DESC: b (35.2 auto), c (30), a (22)
        assertEquals(
            listOf("b", "c", "a"),
            LibraryFilterLogic.filterAndSort(levels, "", LevelSortOrder.DIFFICULTY_DESC).map { it.id },
        )

        // DIFFICULTY_ASC: a (22), c (30), b (35.2)
        assertEquals(
            listOf("a", "c", "b"),
            LibraryFilterLogic.filterAndSort(levels, "", LevelSortOrder.DIFFICULTY_ASC).map { it.id },
        )

        // Search by charter/author
        assertEquals(
            listOf("c"),
            LibraryFilterLogic.filterAndSort(levels, "mikhail", LevelSortOrder.RECENT).map { it.id },
        )
    }
}
