package com.ojo.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ojo.app.data.db.dao.BlockRuleDao
import com.ojo.app.data.db.dao.FeedGroupDao
import com.ojo.app.data.db.dao.MessageReadStateDao
import com.ojo.app.data.db.dao.PostDao
import com.ojo.app.data.db.dao.ReadingAnchorDao
import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.MessageReadStateEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.entity.ReadingAnchorEntity

@Database(
    entities = [
        PostEntity::class,
        FeedGroupEntity::class,
        ReadingAnchorEntity::class,
        BlockRuleEntity::class,
        MessageReadStateEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class OjoDatabase : RoomDatabase() {
    abstract fun postDao(): PostDao
    abstract fun feedGroupDao(): FeedGroupDao
    abstract fun readingAnchorDao(): ReadingAnchorDao
    abstract fun blockRuleDao(): BlockRuleDao
    abstract fun messageReadStateDao(): MessageReadStateDao

    companion object {
        const val DATABASE_NAME = "ojo_timeline.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN isVisible INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE feed_groups ADD COLUMN userCustomized INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `message_read_state` (
                        `category` TEXT NOT NULL,
                        `lastReadItemId` TEXT NOT NULL,
                        `lastReadTimestamp` INTEGER NOT NULL,
                        `unreadCount` INTEGER NOT NULL,
                        PRIMARY KEY(`category`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE posts ADD COLUMN regionName TEXT NOT NULL DEFAULT ''")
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
