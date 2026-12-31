package com.family.monitor.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: EventEntity): Long

    @Query("SELECT * FROM events WHERE synced = 0 ORDER BY timestamp ASC LIMIT :limit")
    suspend fun unsynced(limit: Int = 100): List<EventEntity>

    @Query("UPDATE events SET synced = 1 WHERE eventId IN (:eventIds)")
    suspend fun markSynced(eventIds: List<String>)

    @Query("DELETE FROM events WHERE synced = 1 AND timestamp < :cutoff")
    suspend fun deleteSyncedBefore(cutoff: String)

    @Query("SELECT COUNT(*) FROM events WHERE synced = 0")
    suspend fun unsyncedCount(): Int
}
