package com.family.monitor.util

import android.net.Uri

object UrlQueryParser {
    fun extractGoogleSearchQuery(url: String): String? {
        val uri = Uri.parse(url)
        if (!uri.host.orEmpty().contains("google.", ignoreCase = true)) return null
        return uri.getQueryParameter("q")?.trim()?.takeIf { it.isNotEmpty() }
    }
}
