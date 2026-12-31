package com.family.monitor.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey val eventId: String,
    val timestamp: String,
    val source: String,
    val packageName: String,
    val title: String,
    val content: String,
    val metadataJson: String,
    val synced: Boolean = false,
)
