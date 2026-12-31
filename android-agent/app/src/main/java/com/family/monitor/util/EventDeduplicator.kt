package com.family.monitor.util

import kotlin.math.abs

class EventDeduplicator(private val ttlMillis: Long) {
    private val seen = mutableMapOf<String, Long>()

    @Synchronized
    fun isDuplicate(key: String, nowMillis: Long = System.currentTimeMillis(), ttlOverrideMillis: Long = ttlMillis): Boolean {
        val previous = seen[key]
        if (previous != null && abs(nowMillis - previous) < ttlOverrideMillis) {
            return true
        }
        seen[key] = nowMillis
        seen.entries.removeAll { abs(nowMillis - it.value) >= ttlOverrideMillis }
        return false
    }
}
