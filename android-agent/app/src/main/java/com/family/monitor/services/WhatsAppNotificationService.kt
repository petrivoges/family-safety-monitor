package com.family.monitor.services

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.family.monitor.data.MonitorDatabase
import com.family.monitor.sync.SyncScheduler
import com.family.monitor.util.EventDeduplicator
import com.family.monitor.util.EventFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WhatsAppNotificationService : NotificationListenerService() {
    private val deduplicator = EventDeduplicator(10_000L)
    private val allowedPackages = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null || sbn.packageName !in allowedPackages) return
        val notification = sbn.notification
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        ) return

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() || text.isBlank()) return

        val key = "${sbn.packageName}|$title|$text"
        if (deduplicator.isDuplicate(key)) return

        val isGroup = notification.category == Notification.CATEGORY_MESSAGE &&
            (extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.contains("group", true) == true)
        val event = EventFactory.create(
            source = "whatsapp_notification",
            packageName = sbn.packageName,
            title = title,
            content = text,
            metadataJson = """{"is_group":$isGroup}""",
        )
        scope.launch {
            val dao = MonitorDatabase.get(applicationContext).eventDao()
            dao.insert(event)
            if (dao.unsyncedCount() >= 20) {
                SyncScheduler.requestImmediate(applicationContext)
            }
        }
    }
}
