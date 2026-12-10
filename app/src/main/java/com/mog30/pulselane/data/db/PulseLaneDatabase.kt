package com.mog30.pulselane.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.mog30.pulselane.data.db.dao.BackgroundPackDao
import com.mog30.pulselane.data.db.dao.EffectPackDao
import com.mog30.pulselane.data.db.dao.LevelDao
import com.mog30.pulselane.data.db.dao.ParticlePackDao
import com.mog30.pulselane.data.db.dao.PlayRecordDao
import com.mog30.pulselane.data.db.dao.SettingsDao
import com.mog30.pulselane.data.db.dao.SkinPackDao
import com.mog30.pulselane.data.db.entity.BackgroundPackEntity
import com.mog30.pulselane.data.db.entity.EffectPackEntity
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.ParticlePackEntity
import com.mog30.pulselane.data.db.entity.PlayRecordEntity
import com.mog30.pulselane.data.db.entity.SettingsEntity
import com.mog30.pulselane.data.db.entity.SkinPackEntity

@Database(
    entities = [
        LevelEntity::class,
        SkinPackEntity::class,
        EffectPackEntity::class,
        ParticlePackEntity::class,
        BackgroundPackEntity::class,
        PlayRecordEntity::class,
        SettingsEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(PulseLaneConverters::class)
abstract class PulseLaneDatabase : RoomDatabase() {

    abstract fun levelDao(): LevelDao
    abstract fun skinPackDao(): SkinPackDao
    abstract fun effectPackDao(): EffectPackDao
    abstract fun particlePackDao(): ParticlePackDao
    abstract fun backgroundPackDao(): BackgroundPackDao
    abstract fun playRecordDao(): PlayRecordDao
    abstract fun settingsDao(): SettingsDao

    companion object {
        const val DATABASE_NAME = "pulselane.db"

        fun create(context: Context): PulseLaneDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                PulseLaneDatabase::class.java,
                DATABASE_NAME,
            ).build()
    }
}
