package com.erikraft.beam.data
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val direction: String, val peerName: String, val mode: String, val transport: String,
    val fileNames: String, val totalBytes: Long, val success: Boolean,
    val detail: String, val timestamp: Long = System.currentTimeMillis()
)
@Dao interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY timestamp DESC LIMIT 200") fun observe(): Flow<List<HistoryEntry>>
    @Insert suspend fun insert(entry: HistoryEntry)
    @Query("DELETE FROM history") suspend fun clear()
}
@Database(entities = [HistoryEntry::class], version = 1, exportSchema = false)
abstract class BeamDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
    companion object {
        @Volatile private var instance: BeamDatabase? = null
        fun get(context: Context): BeamDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BeamDatabase::class.java, "beam.db")
                .fallbackToDestructiveMigration().build().also { instance = it }
        }
    }
}
