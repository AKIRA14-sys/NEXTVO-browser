package com.nextvo.browser.extraction

import android.net.Uri
import com.nextvo.browser.data.ProductEntity
import org.json.JSONObject
import java.util.UUID

/** Parses data exposed by the user's currently loaded page. Never fetches or circumvents protected content. */
object ProductExtractor {
    fun validHttpUrl(raw: String): Boolean = runCatching { val u = Uri.parse(raw); (u.scheme == "https" || u.scheme == "http") && !u.host.isNullOrBlank() }.getOrDefault(false)
    fun fromPage(url: String, title: String, metadata: String): ProductEntity? {
        if (!validHttpUrl(url)) return null
        val obj = runCatching { JSONObject(metadata) }.getOrNull() ?: JSONObject()
        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: title.trim()
        if (name.isBlank()) return null
        val price = obj.optString("price").takeIf { it.isNotBlank() } ?: ""
        val currency = obj.optString("currency").takeIf { it.isNotBlank() } ?: ""
        val image = obj.optString("image").takeIf { validHttpUrl(it) } ?: ""
        val description = obj.optString("description", "")
        val method = if (obj.optBoolean("jsonLd")) "JSON-LD / structured metadata" else "Page metadata"
        return ProductEntity(UUID.randomUUID().toString(), name, description, image, url, Uri.parse(url).host.orEmpty(), price, currency, method, if (price.isNotEmpty() && image.isNotEmpty()) 75 else 45)
    }
}
