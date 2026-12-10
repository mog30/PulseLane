package com.mog30.pulselane.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mog30.pulselane.data.db.entity.PlayRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlayRecordDao {
    @Query("SELECT * FROM play_records WHERE levelId = :levelId ORDER BY playedAtMillis DESC")
    fun observeRecordsForLevel(levelId: String): Flow<List<PlayRecordEntity>>

    @Query("SELECT * FROM play_records WHERE levelId = :levelId ORDER BY score DESC, accuracy DESC LIMIT 1")
    fun observeBestRecordForLevel(levelId: String): Flow<PlayRecordEntity?>

    @Query("SELECT * FROM play_records WHERE levelId = :levelId ORDER BY score DESC, accuracy DESC LIMIT 1")
    suspend fun getBestRecordForLevel(levelId: String): PlayRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: PlayRecordEntity): Long

    @Query("DELETE FROM play_records WHERE levelId = :levelId")
    suspend fun deleteForLevel(levelId: String)
}
