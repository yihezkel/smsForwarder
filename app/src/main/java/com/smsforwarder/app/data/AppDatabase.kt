package com.smsforwarder.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import android.content.Context
import kotlinx.coroutines.flow.Flow

@Dao
interface ForwardLogDao {
    @Insert suspend fun insert(e: ForwardLogEntry): Long
    @Query("SELECT * FROM forward_log ORDER BY ts DESC LIMIT :limit")
    fun recent(limit: Int = 500): Flow<List<ForwardLogEntry>>
    @Query("SELECT * FROM forward_log ORDER BY ts DESC")
    suspend fun all(): List<ForwardLogEntry>
    @Query("SELECT COUNT(*) FROM forward_log WHERE ts >= :since AND status IN ('SENT','DELIVERED')")
    suspend fun countSentSince(since: Long): Int
    @Query("SELECT COUNT(*) FROM forward_log WHERE ts >= :since AND status = 'FAILED'")
    suspend fun countFailedSince(since: Long): Int
    @Query("UPDATE forward_log SET status = :status, error = :error WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, error: String?)
    @Query("UPDATE forward_log SET status = 'DELIVERED' WHERE id = :id AND status = 'SENT'")
    suspend fun promoteSentToDelivered(id: Long)
    @Query("DELETE FROM forward_log WHERE ts < :before")
    suspend fun pruneBefore(before: Long)
}

@Dao
interface RetryDao {
    @Insert suspend fun insert(item: RetryItem): Long
    @Query("SELECT * FROM retry_queue WHERE nextAttemptAt <= :now ORDER BY nextAttemptAt ASC")
    suspend fun due(now: Long): List<RetryItem>
    @Query("DELETE FROM retry_queue WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE retry_queue SET attempts = :attempts, nextAttemptAt = :next WHERE id = :id")
    suspend fun reschedule(id: Long, attempts: Int, next: Long)
}

@Dao
interface HealthDao {
    @Insert suspend fun insert(e: HealthEvent): Long
    @Query("SELECT * FROM health_event ORDER BY timestamp DESC LIMIT 1")
    suspend fun latest(): HealthEvent?
    @Query("DELETE FROM health_event WHERE timestamp < :before") suspend fun prune(before: Long)
}

@Database(
    entities = [ForwardLogEntry::class, RetryItem::class, HealthEvent::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun forwardLog(): ForwardLogDao
    abstract fun retry(): RetryDao
    abstract fun health(): HealthDao

    companion object {
        @Volatile private var inst: AppDatabase? = null
        fun get(ctx: Context): AppDatabase = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(
                ctx.applicationContext, AppDatabase::class.java, "smsforwarder.db"
            ).fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}
