package com.family.monitor.services

import android.accessibilityservice.AccessibilityService
import android.net.Uri
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.family.monitor.data.MonitorDatabase
import com.family.monitor.sync.SyncScheduler
import com.family.monitor.util.EventDeduplicator
import com.family.monitor.util.EventFactory
import com.family.monitor.util.UrlQueryParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BrowserAccessibilityService : AccessibilityService() {
    private val debounceMillis = 1_500L
    private val packageLastEvent = mutableMapOf<String, Long>()
    private val deduplicator = EventDeduplicator(10_000L)
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName !in ALLOWED_PACKAGES) return

        val now = System.currentTimeMillis()
        val previous = packageLastEvent[packageName] ?: 0L
        if (now - previous < debounceMillis) return
        packageLastEvent[packageName] = now

        val root = rootInActiveWindow ?: return
        try {
            when (packageName) {
                CHROME -> captureChrome(root)
                GOOGLE_SEARCH -> captureGoogleSearch(root)
                YOUTUBE -> captureYouTube(root)
            }
        } finally {
            root.recycle()
        }
    }

    override fun onInterrupt() = Unit

    private fun captureChrome(root: AccessibilityNodeInfo) {
        val addressCandidate = findNodeText(
            root,
            resourceNames = setOf(
                "com.android.chrome:id/url_bar",
                "org.chromium.chrome:id/url_bar",
                "com.android.chrome:id/search_box_text",
            ),
        )
        val candidate = addressCandidate ?: findNodeText(
            root,
            classHints = setOf("android.widget.EditText"),
        )
        val text = candidate?.trim().orEmpty()
        if (text.isBlank()) return

        val query = UrlQueryParser.extractGoogleSearchQuery(text)
        val source = if (query != null) "search_query" else "browser_url"
        val content = if (query != null) query else text
        val title = if (query != null) "Google Search" else "Chrome page"
        if (deduplicator.isDuplicate("$CHROME|$source|$content")) return

        val uriHost = runCatching { Uri.parse(text).host }.getOrNull()
        val metadata = if (uriHost != null) """{"host":"${escapeJson(uriHost)}"}""" else "{}"
        save(source, CHROME, title, content, metadata)
    }

    private fun captureGoogleSearch(root: AccessibilityNodeInfo) {
        val candidate = findNodeText(
            root,
            resourceNames = setOf(
                "com.google.android.googlequicksearchbox:id/search_src_text",
                "com.google.android.googlequicksearchbox:id/text_container",
            ),
        ) ?: findNodeText(root, classHints = setOf("android.widget.EditText"))
        val query = candidate?.trim().orEmpty()
        if (query.isBlank() || deduplicator.isDuplicate("$GOOGLE_SEARCH|$query")) return
        save("search_query", GOOGLE_SEARCH, "Google Search", query)
    }

    private fun captureYouTube(root: AccessibilityNodeInfo) {
        val texts = mutableListOf<String>()
        collectText(root, texts)
        val candidate = texts
            .map { it.trim() }
            .filter { it.isNotBlank() && it.length in 3..300 }
            .distinct()
            .firstOrNull()
            ?: return
        if (deduplicator.isDuplicate("$YOUTUBE|$candidate")) return
        save("youtube_video", YOUTUBE, "YouTube", candidate)
    }

    private fun findNodeText(
        root: AccessibilityNodeInfo,
        resourceNames: Set<String> = emptySet(),
        classHints: Set<String> = emptySet(),
    ): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val resourceName = node.viewIdResourceName
            val matchesResource = resourceName != null && resourceName in resourceNames
            val matchesClass = node.className?.toString() in classHints
            if (matchesResource || matchesClass) {
                val text = node.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) return text
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::add)
            }
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo, output: MutableList<String>) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(output::add)
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { collectText(it, output) }
        }
    }

    private fun save(source: String, packageName: String, title: String, content: String, metadata: String = "{}") {
        val event = EventFactory.create(source, packageName, title, content, metadata)
        scope.launch {
            val dao = MonitorDatabase.get(applicationContext).eventDao()
            dao.insert(event)
            if (dao.unsyncedCount() >= 20) {
                SyncScheduler.requestImmediate(applicationContext)
            }
        }
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private companion object {
        const val CHROME = "com.android.chrome"
        const val GOOGLE_SEARCH = "com.google.android.googlequicksearchbox"
        const val YOUTUBE = "com.google.android.youtube"
        val ALLOWED_PACKAGES = setOf(CHROME, GOOGLE_SEARCH, YOUTUBE)
    }
}
