package dev.metricpad.app.core.storage.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VaultSlotEntity::class,
        VaultFolderEntity::class,
        VaultItemEntity::class,
        VaultNoteEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class MetricPadDatabase : RoomDatabase() {
    abstract fun vaultSlotDao(): VaultSlotDao
    abstract fun vaultFolderDao(): VaultFolderDao
    abstract fun vaultItemDao(): VaultItemDao
    abstract fun vaultNoteDao(): VaultNoteDao

    companion object {
        const val DATABASE_NAME = "metricpad_store.db"

        /**
         * Preserves all Stage 2 `vault_slots`, `vault_folders`, and `vault_items` rows while
         * adding the opaque encrypted `vault_notes` table with cascading slot deletion.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vault_notes` (
                        `id` TEXT NOT NULL,
                        `slot_id` TEXT NOT NULL,
                        `encrypted_meta` BLOB NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`slot_id`) REFERENCES `vault_slots`(`slot_id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vault_notes_slot_id` ON `vault_notes` (`slot_id`)"
                )
            }
        }

        fun create(context: Context): MetricPadDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                MetricPadDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
