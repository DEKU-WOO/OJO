package com.ojo.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ojo.app.data.db.dao.BlockRuleDao
import com.ojo.app.data.db.dao.FeedGroupDao
import com.ojo.app.data.db.dao.PostDao
import com.ojo.app.data.db.dao.ReadingAnchorDao
import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.entity.ReadingAnchorEntity

@Database(
    entities = [
        PostEntity::class,
        FeedGroupEntity::class,
        ReadingAnchorEntity::class,
        BlockRuleEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class OjoDatabase : RoomDatabase() {
    abstract fun postDao(): PostDao
    abstract fun feedGroupDao(): FeedGroupDao
    abstract fun readingAnchorDao(): ReadingAnchorDao
    abstract fun blockRuleDao(): BlockRuleDao

    companion object {
        const val DATABASE_NAME = "ojo_timeline.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN isVisible INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN userCustomized INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: OjoDatabase? = null

        fun getInstance(context: Context): OjoDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OjoDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
