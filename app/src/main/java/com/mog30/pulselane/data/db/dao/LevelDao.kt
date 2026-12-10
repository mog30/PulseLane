package com.mog30.pulselane.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mog30.pulselane.data.db.entity.LevelEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LevelDao {
    @Query("SELECT * FROM levels ORDER BY importedAtMillis DESC")
    fun observeAllLevels(): Flow<List<LevelEntity>>

    @Query("SELECT * FROM levels WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<LevelEntity?>

    @Query("SELECT * FROM levels WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LevelEntity?

    @Query("SELECT * FROM levels WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): LevelEntity?

    @Query("SELECT * FROM levels WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): LevelEntity?

    @Upsert
    suspend fun upsert(level: LevelEntity)

    @Upsert
    suspend fun upsertAll(levels: List<LevelEntity>)

    @Query(
        """
        UPDATE levels
        SET authorRating = :authorRating,
            calculatedRating = :calculatedRating,
            useAutoRating = :useAutoRating,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :id
        """,
    )
    suspend fun updateRatings(
        id: String,
        authorRating: Int?,
        calculatedRating: Float?,
        useAutoRating: Boolean,
        updatedAtMillis: Long,
    )

    @Query("DELETE FROM levels WHERE id = :id")
    suspend fun deleteById(id: String)
}
