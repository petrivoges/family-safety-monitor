package com.family.monitor.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventDeduplicatorTest {
    @Test
    fun duplicate_is_rejected_inside_ttl() {
        val deduplicator = EventDeduplicator(10_000L)

        assertFalse(deduplicator.isDuplicate("same-event", 1_000L))
        assertTrue(deduplicator.isDuplicate("same-event", 10_999L))
    }

    @Test
    fun duplicate_is_allowed_after_ttl() {
        val deduplicator = EventDeduplicator(10_000L)

        assertFalse(deduplicator.isDuplicate("same-event", 1_000L))
        assertFalse(deduplicator.isDuplicate("same-event", 11_001L))
    }

    @Test
    fun different_keys_are_not_duplicates() {
        val deduplicator = EventDeduplicator(10_000L)

        assertFalse(deduplicator.isDuplicate("event-a", 1_000L))
        assertFalse(deduplicator.isDuplicate("event-b", 1_001L))
    }
}
