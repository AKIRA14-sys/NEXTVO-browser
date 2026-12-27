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
        val images = strings(root.opt("images")) + listOf(first(root, "image")).filter(String::isNotBlank)
        val validImages = images.mapNotNull(::safeMediaUrl).distinctBy(::mediaIdentity).take(16)
        val price = first(root, "price")
        val hasJsonLd = root.optBoolean("jsonLd")
        val hasCandidateFlag = root.optBoolean("productCandidate")

        // A recognizable landing/search/listing route is not a product detail page.
        if (isClearlyNonProductPage(url, pageTitle, root)) return null

        // Accept useful partial data while rejecting empty pages and candidate-only false positives.
        val hasStrongSignal = name.isNotBlank() || price.isNotBlank() || validImages.isNotEmpty() || hasJsonLd
        if (!hasStrongSignal && !hasCandidateFlag) return null
        if (name.isBlank() && validImages.isEmpty() && price.isBlank()) return null

        val videos = strings(root.opt("videos")).mapNotNull(::safeMediaUrl).distinctBy(::mediaIdentity).take(8)
        val specs = root.optJSONObject("specifications")?.let { obj ->
            obj.keys().asSequence().mapNotNull { key ->
                obj.optString(key).takeIf(String::isNotBlank)?.let { key to it }
            }.toMap()
        } ?: emptyMap()

        val features = strings(root.opt("features")).take(40)
        val variants = mutableListOf<JSONObject>()
        root.optJSONArray("variants")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { variants.add(it) }
            }
        }

        val warnings = mutableListOf<String>()
        if (price.isBlank()) warnings.add("Price not found on this page")
        if (validImages.isEmpty()) warnings.add("No usable product images found")
        if (first(root, "description").isBlank()) warnings.add("Description not found")
        if (variants.isEmpty()) warnings.add("Product variants not detected")

        val confidence = when {
            hasJsonLd && price.isNotBlank() && validImages.isNotEmpty() -> 85
            hasJsonLd || (price.isNotBlank() && validImages.isNotEmpty()) -> 70
            price.isNotBlank() || validImages.isNotEmpty() -> 55
            name.isNotBlank() -> 40
            else -> 25
        }

        val method = when {
            hasJsonLd -> "JSON-LD Product"
            hasCandidateFlag -> "Page product signals"
            else -> "Partial page metadata"
        }

        return ExtractedProduct(
            name = name.ifBlank { "Untitled product" },
            description = first(root, "description"),
            image = validImages.firstOrNull().orEmpty(),
            images = validImages,
            videos = videos,
            price = price,
            originalPrice = first(root, "originalPrice"),
            currency = first(root, "currency"),
            brand = first(root, "brand"),
            sku = first(root, "sku"),
            category = first(root, "category"),
            availability = first(root, "availability"),
            seller = first(root, "seller"),
            rating = first(root, "rating"),
            reviewCount = first(root, "reviewCount"),
            features = features,
            specifications = specs,
            variants = variants,
            method = method,
            confidence = confidence,
            warnings = warnings
        )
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
        if (uri.rawPath.orEmpty().split('/').any { it.equals("null", ignoreCase = true) || it.equals("undefined", ignoreCase = true) }) return null
        val host = uri.host.lowercase().trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return null
        return runCatching { uri.normalize().toASCIIString() }.getOrNull()
    }
    private fun mediaIdentity(value: String): String = runCatching {
        val uri=java.net.URI(value)
        "${uri.scheme.orEmpty().lowercase()}://${uri.rawAuthority.orEmpty().lowercase()}${uri.rawPath.orEmpty()}${uri.rawQuery?.let { "?$it" }.orEmpty()}"
    }.getOrDefault(value)
}
