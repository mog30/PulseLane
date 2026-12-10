package com.mog30.pulselane.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mog30.pulselane.data.db.entity.BackgroundPackEntity
import com.mog30.pulselane.data.db.entity.EffectPackEntity
import com.mog30.pulselane.data.db.entity.ParticlePackEntity
import com.mog30.pulselane.data.db.entity.SkinPackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SkinPackDao {
    @Query("SELECT * FROM skin_packs ORDER BY importedAtMillis DESC")
    fun observeAll(): Flow<List<SkinPackEntity>>

    @Query("SELECT * FROM skin_packs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SkinPackEntity?

    @Query("SELECT * FROM skin_packs WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): SkinPackEntity?

    @Query("SELECT * FROM skin_packs WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): SkinPackEntity?

    @Upsert
    suspend fun upsert(pack: SkinPackEntity)

    @Query("DELETE FROM skin_packs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface EffectPackDao {
    @Query("SELECT * FROM effect_packs ORDER BY importedAtMillis DESC")
    fun observeAll(): Flow<List<EffectPackEntity>>

    @Query("SELECT * FROM effect_packs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EffectPackEntity?

    @Query("SELECT * FROM effect_packs WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): EffectPackEntity?

    @Query("SELECT * FROM effect_packs WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): EffectPackEntity?

    @Upsert
    suspend fun upsert(pack: EffectPackEntity)

    @Query("DELETE FROM effect_packs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ParticlePackDao {
    @Query("SELECT * FROM particle_packs ORDER BY importedAtMillis DESC")
    fun observeAll(): Flow<List<ParticlePackEntity>>

    @Query("SELECT * FROM particle_packs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ParticlePackEntity?

    @Query("SELECT * FROM particle_packs WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): ParticlePackEntity?

    @Query("SELECT * FROM particle_packs WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): ParticlePackEntity?

    @Upsert
    suspend fun upsert(pack: ParticlePackEntity)

    @Query("DELETE FROM particle_packs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BackgroundPackDao {
    @Query("SELECT * FROM background_packs ORDER BY importedAtMillis DESC")
    fun observeAll(): Flow<List<BackgroundPackEntity>>

    @Query("SELECT * FROM background_packs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BackgroundPackEntity?

    @Query("SELECT * FROM background_packs WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): BackgroundPackEntity?

    @Query("SELECT * FROM background_packs WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): BackgroundPackEntity?

    @Upsert
    suspend fun upsert(pack: BackgroundPackEntity)

    @Query("DELETE FROM background_packs WHERE id = :id")
    suspend fun deleteById(id: String)
}
