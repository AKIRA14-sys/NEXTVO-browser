package com.nextvo.browser.extraction

import android.net.Uri
import com.nextvo.browser.data.ProductEntity
import com.nextvo.browser.browser.NavigationDecision
import com.nextvo.browser.browser.NavigationPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

/** Extracts only data exposed by the page in the user's current WebView session. */
data class ExtractedProduct(
    val name: String,
    val description: String = "",
    val image: String = "",
    val images: List<String> = emptyList(),
    val videos: List<String> = emptyList(),
    val price: String = "",
    val originalPrice: String = "",
    val currency: String = "",
    val brand: String = "",
    val sku: String = "",
    val category: String = "",
    val availability: String = "",
    val seller: String = "",
    val rating: String = "",
    val reviewCount: String = "",
    val features: List<String> = emptyList(),
    val specifications: Map<String, String> = emptyMap(),
    val variants: List<JSONObject> = emptyList(),
    val method: String = "Page metadata",
    val confidence: Int = 35,
    val warnings: List<String> = emptyList()
)

object ProductExtractor {
    fun decodeEvaluationResult(raw: String): String? = runCatching { when(val value=JSONTokener(raw).nextValue()){is String->value;is JSONObject->value.toString();else->null} }.getOrNull()
    fun validHttpUrl(raw: String): Boolean = NavigationPolicy.classify(raw) is NavigationDecision.Web

    /** `pageData` is decoded JSON text returned by JSONTokener from evaluateJavascript. */
    fun extract(url: String, pageTitle: String, pageData: String): ExtractedProduct? {
        if (!validHttpUrl(url)) return null
        val root = runCatching { JSONObject(pageData) }.getOrNull() ?: return null
        val name = first(root, "name", "title").ifBlank { pageTitle.trim() }
        val price = first(root, "price")
        val images = strings(root.opt("images")) + listOf(first(root, "image")).filter(String::isNotBlank)
        val validImages = images.mapNotNull(::safeMediaUrl).distinctBy(::mediaIdentity).take(16)
        val hasJsonLdProduct = root.optBoolean("jsonLd")

        // Keep generic home/search/category pages out, even when their page title is non-empty.
        if (isClearlyNonProductPage(url, pageTitle, root) && !hasJsonLdProduct) return null

        // A partial extraction is useful when any real product field was exposed. A layout
        // candidate flag alone is not sufficient evidence, but JSON-LD Product is.
        if (!hasJsonLdProduct && name.isBlank() && price.isBlank() && validImages.isEmpty()) return null

        val videos = strings(root.opt("videos")).mapNotNull(::safeMediaUrl).distinctBy(::mediaIdentity).take(8)
        val specs = root.optJSONObject("specifications")?.let { obj -> obj.keys().asSequence().mapNotNull { key -> obj.optString(key).takeIf(String::isNotBlank)?.let { key to it } }.toMap() }.orEmpty()
        val features = strings(root.opt("features")).distinct()
        val variants = root.optJSONArray("variants")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } }.orEmpty()
        val sourceMethod = first(root, "method").ifBlank { if (hasJsonLdProduct) "JSON-LD Product" else "Open Graph / accessible page metadata" }
        val currency = first(root, "currency").uppercase()
        val warnings = buildList {
            if (name.isBlank()) add("Product name not found")
            if (price.isBlank()) add("Price not found")
            if (validImages.isEmpty()) add("No images found")
            if (first(root, "description").isBlank()) add("Description not found")
            if (first(root, "sku").isBlank()) add("SKU not found")
        }
        val quality = 35 + (if (hasJsonLdProduct) 30 else 0) + (if (price.isNotBlank()) 10 else 0) + (if (validImages.isNotEmpty()) 10 else 0) + (if (first(root,"description").isNotBlank()) 10 else 0)
        return ExtractedProduct(name=name.take(300), description=first(root,"description").take(4000), image=validImages.firstOrNull().orEmpty(), images=validImages.take(16), videos=videos.take(8), price=price.take(100), originalPrice=first(root,"originalPrice").take(100), currency=currency.take(12), brand=first(root,"brand").take(150), sku=first(root,"sku").take(150), category=first(root,"category").take(150), availability=first(root,"availability").take(100), seller=first(root,"seller").take(150), rating=first(root,"rating").take(40), reviewCount=first(root,"reviewCount").take(40), features=features.take(40), specifications=specs, variants=variants.take(40), method=sourceMethod, confidence=quality.coerceAtMost(95), warnings=warnings)
    }

    fun toEntity(url: String, product: ExtractedProduct): ProductEntity = ProductEntity(
        id=UUID.randomUUID().toString(), name=product.name, description=product.description, imageUrl=product.image,
        sourceUrl=url, supplier=product.seller.ifBlank { Uri.parse(url).host.orEmpty() }, price=product.price, currency=product.currency,
        extractionMethod=product.method, confidence=product.confidence, originalPrice=product.originalPrice, sku=product.sku,
        brand=product.brand, availability=product.availability, seller=product.seller, category=product.category,
        galleryImagesJson=JSONArray(product.images).toString(), videosJson=JSONArray(product.videos).toString(),
        rating=product.rating, reviewCount=product.reviewCount, featuresJson=JSONArray(product.features).toString(), specificationsJson=JSONObject(product.specifications).toString(),
        variantsJson=JSONArray(product.variants).toString()
    )

    /** Compatibility convenience for simple callers; malformed or title-less pages fail visibly. */
    fun fromPage(url: String, title: String, metadata: String): ProductEntity? = extract(url,title,metadata)?.let { toEntity(url,it) }

    /** Reject routes and page labels that strongly indicate a browse/search landing page. */
    private fun isClearlyNonProductPage(url: String, pageTitle: String, root: JSONObject): Boolean {
        if (root.optBoolean("isHomepage") || root.optBoolean("isSearchResults") || root.optBoolean("isCategoryListing")) return true
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val path = uri.path.orEmpty().trimEnd('/').lowercase()
        val isHomepage = path.isBlank()
        val listingSegment = path.split('/').any { segment ->
            segment in setOf("search", "category", "categories", "collection", "collections", "catalog", "catalogue", "listing", "listings")
        }
        val query = uri.rawQuery.orEmpty().lowercase()
        val isSearchQuery = Regex("(?:^|&)(q|query|search|keyword|keywords)=").containsMatchIn(query)
        val label = "$pageTitle ${first(root, "name", "title")}".lowercase()
        val landingTitle = Regex("^(search results?|category listing|categories|shop all|all products|product listing)(?:\\b|\\s)").containsMatchIn(label.trim())
        return isHomepage || listingSegment || isSearchQuery || landingTitle
    }

    private fun first(obj: JSONObject, vararg names: String): String = names.firstNotNullOfOrNull { key ->
        val raw=obj.opt(key)
        when(raw){ is String -> raw.trim().takeIf(String::isNotEmpty); is Number -> raw.toString(); is JSONObject -> raw.optString("name").takeIf(String::isNotBlank); is JSONArray -> raw.opt(0)?.toString()?.takeIf(String::isNotBlank); else -> null }
    }.orEmpty()
    private fun strings(value: Any?): List<String> = when(value){ is JSONArray -> (0 until value.length()).mapNotNull { i -> when(val v=value.opt(i)){ is String->v.trim().takeIf(String::isNotEmpty); is JSONObject->v.optString("contentUrl").ifBlank{v.optString("url")}.takeIf(String::isNotBlank); else->null } }; is String->listOf(value.trim()).filter(String::isNotEmpty); else->emptyList() }
    private fun safeMediaUrl(raw:String):String? {
        val value = raw.trim()
        if (!validHttpUrl(value) || value.length > 2048 || value.any { it.isWhitespace() || it.code < 0x20 }) return null
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        val host = uri.host.lowercase().trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return null
        return runCatching { uri.normalize().toASCIIString() }.getOrNull()
    }
    private fun mediaIdentity(value: String): String = runCatching {
        val uri=java.net.URI(value)
        "${uri.scheme.orEmpty().lowercase()}://${uri.rawAuthority.orEmpty().lowercase()}${uri.rawPath.orEmpty()}${uri.rawQuery?.let { "?$it" }.orEmpty()}"
    }.getOrDefault(value)
}
