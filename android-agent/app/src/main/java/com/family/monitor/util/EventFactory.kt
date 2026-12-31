package com.family.monitor.util

import com.family.monitor.data.EventEntity
import java.time.Instant
import java.util.UUID

object EventFactory {
    fun create(
        source: String,
        packageName: String,
        title: String,
        content: String,
        metadataJson: String = "{}",
    ): EventEntity = EventEntity(
        eventId = UUID.randomUUID().toString(),
        timestamp = Instant.now().toString(),
        source = source,
        packageName = packageName,
        title = title,
        content = content,
        metadataJson = metadataJson,
    )
}
