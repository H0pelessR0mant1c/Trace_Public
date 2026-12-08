package app.trace.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Personal dictionary: how a word should be written, and optionally what it sounds like. */
@Entity(tableName = "dictionary")
data class DictEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val word: String,
    /** Comma-separated mis-hearings, e.g. "clod, cloud" for "Claude". */
    val soundsLike: String = "",
    /** Optional replacement text (defaults to [word]). */
    val replacement: String = "",
    /** Who added it: "you" (Dictionary screen), "fix" (learned from an edit), "panel" (Fix panel), "auto" (fixed twice). */
    @androidx.room.ColumnInfo(defaultValue = "you") val source: String = "you",
)

/** A note in Memory: context about you that helps with names, spelling and pronouns. Never sent anywhere. */
@Entity(tableName = "memory")
data class MemoryNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Opt-in training example (Settings → Privacy → "Collect training examples", off by default): what the speech model
 * heard, what Trace typed, and what the text said once you'd finished editing it. Capped at 1,000, encrypted with the
 * rest of the database, exported only by you.
 */
@Entity(tableName = "examples")
data class TrainingExample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val input: String,
    val trace: String,
    val target: String,
    val edited: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Voice shortcut: say [trigger], get [expansion]. */
@Entity(tableName = "snippets")
data class Snippet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trigger: String,
    val expansion: String,
)

/** Recent transcripts — capped at 50, clearable. The only text Trace stores. */
@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val timestamp: Long,
)

@Dao
interface TraceDao {
    @Query("SELECT * FROM dictionary ORDER BY word COLLATE NOCASE") fun dictionary(): Flow<List<DictEntry>>
    @Query("SELECT * FROM dictionary") suspend fun dictionaryNow(): List<DictEntry>
    @Query("SELECT * FROM dictionary WHERE word = :word COLLATE NOCASE LIMIT 1") suspend fun dictionaryWord(word: String): DictEntry?

    @Query("SELECT * FROM memory ORDER BY createdAt DESC") fun memory(): Flow<List<MemoryNote>>
    @Query("SELECT * FROM memory") suspend fun memoryNow(): List<MemoryNote>
    @Insert suspend fun insert(m: MemoryNote): Long
    @Update suspend fun update(m: MemoryNote)
    @Delete suspend fun delete(m: MemoryNote)
    @Query("DELETE FROM memory") suspend fun clearMemory()
    @Insert suspend fun insert(e: DictEntry): Long
    @Update suspend fun update(e: DictEntry)
    @Delete suspend fun delete(e: DictEntry)

    @Query("SELECT * FROM snippets ORDER BY `trigger` COLLATE NOCASE") fun snippets(): Flow<List<Snippet>>
    @Query("SELECT * FROM snippets") suspend fun snippetsNow(): List<Snippet>
    @Insert suspend fun insert(s: Snippet): Long
    @Update suspend fun update(s: Snippet)
    @Delete suspend fun delete(s: Snippet)

    @Query("SELECT * FROM history ORDER BY timestamp DESC LIMIT 50") fun history(): Flow<List<HistoryEntry>>
    @Insert suspend fun insert(h: HistoryEntry): Long
    @Query("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY timestamp DESC LIMIT 50)") suspend fun trimHistory()
    @Query("DELETE FROM history WHERE id = :id") suspend fun deleteHistory(id: Long)
    @Query("DELETE FROM history") suspend fun clearHistory()
    @Query("UPDATE history SET text = :newText WHERE id = (SELECT id FROM history WHERE text = :oldText ORDER BY timestamp DESC LIMIT 1)")
    suspend fun replaceLatest(oldText: String, newText: String)

    @Insert suspend fun insert(e: TrainingExample): Long
    @Query("DELETE FROM examples WHERE id NOT IN (SELECT id FROM examples ORDER BY createdAt DESC LIMIT 1000)") suspend fun trimExamples()
    @Query("SELECT * FROM examples ORDER BY createdAt") suspend fun examplesNow(): List<TrainingExample>
    @Query("SELECT COUNT(*) FROM examples") fun exampleCount(): Flow<Int>
    @Query("DELETE FROM examples") suspend fun clearExamples()
}

@Database(entities = [DictEntry::class, Snippet::class, HistoryEntry::class, MemoryNote::class, TrainingExample::class], version = 3, exportSchema = false)
abstract class TraceDb : RoomDatabase() {
    abstract fun dao(): TraceDao

    companion object {
        private const val NAME = "trace.db"

        /** 0.4: where each dictionary word came from, and the Memory table. Keeps all existing data. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE dictionary ADD COLUMN source TEXT NOT NULL DEFAULT 'you'")
                db.execSQL("CREATE TABLE IF NOT EXISTS memory (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, text TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            }
        }

        /** 0.6: opt-in training examples. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS examples (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, input TEXT NOT NULL, " +
                    "trace TEXT NOT NULL, target TEXT NOT NULL, edited INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
            }
        }

        /**
         * Opens the database encrypted with SQLCipher (AES-256 + HMAC-SHA512 per page).
         * An unencrypted database from Trace 0.1–0.2 is migrated first. If that ever fails,
         * the old file is opened as it is, so nothing is lost and the app keeps working; the
         * problem shows in Self-check and the migration is retried on the next start.
         */
        fun create(c: Context): TraceDb {
            System.loadLibrary("sqlcipher")
            val key = app.trace.security.DbKey.get(c)
            runCatching { app.trace.security.DbKey.migratePlaintext(c, NAME, key) }
            if (app.trace.security.DbKey.isPlaintext(c, NAME)) {
                return Room.databaseBuilder(c, TraceDb::class.java, NAME).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
            }
            return Room.databaseBuilder(c, TraceDb::class.java, NAME)
                .openHelperFactory(net.zetetic.database.sqlcipher.SupportOpenHelperFactory(key))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
        }
    }
}
