package com.nextvo.browser.admin

import com.nextvo.browser.data.ProductEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.net.URI
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

const val ADMIN_HANDOFF_SCHEMA = "com.nextvo.product-draft.v1"
const val ADMIN_HANDOFF_TTL_MILLIS = 10 * 60 * 1000L
const val ADMIN_HANDOFF_MAX_BYTES = 64 * 1024

data class HandoffVariation(val name: String, val values: List<String>)
data class HandoffPreorder(val is_preorder: Boolean = false, val min_days: Int? = null, val max_days: Int? = null, val message: String? = null, val supplier_cost: Double? = null, val shipping_cost: Double? = null)
data class HandoffSource(
    val url: String,
    val supplier_host: String,
    val captured_at: String,
    val history_id: String? = null,
    val title: String? = null,
    val brand: String? = null,
    val price: String? = null,
    val currency: String? = null,
    val original_price: String? = null,
    val description: String? = null,
    val images: List<String> = emptyList(),
    val features: List<String> = emptyList(),
    val specifications: Map<String, String> = emptyMap(),
    val variations: List<HandoffVariation> = emptyList(),
    val sku: String? = null,
    val availability: String? = null,
    val category: String? = null,
    val seller: String? = null
)
data class HandoffProduct(
    val title: String? = null,
    val brand: String? = null,
    val description: String? = null,
    val supplier_reference_price: String? = null,
    val supplier_reference_currency: String? = null,
    val sku: String? = null,
    val images: List<String> = emptyList(),
    val image_sources: Map<String, String> = emptyMap(),
    val features: List<String> = emptyList(),
    val specifications: Map<String, String> = emptyMap(),
    val variations: List<HandoffVariation> = emptyList(),
    val preorder: HandoffPreorder? = null
)
data class ProductHandoff(
    val schema: String,
    val draft_id: String,
    val created_at: String,
    val expires_at: String,
    val sources: List<HandoffSource>,
    val product: HandoffProduct
)
data class HandoffBuildResult(val json: String?, val error: String? = null, val warnings: List<String> = emptyList()) { val isValid get() = json != null && error == null }

/** Matches NEXTVO Admin's product-handoff.ts v1 validator and 10-minute transient handoff TTL. */
object HandoffDraftBuilder {
    private val adapter = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(ProductHandoff::class.java).serializeNulls()

    fun build(product: ProductEntity, nowMillis: Long = System.currentTimeMillis()): HandoffBuildResult {
        val sourceUri = parsePublicSource(product.sourceUrl) ?: return HandoffBuildResult(null, "The supplier URL is not an allowed public HTTP(S) address.")
        val timestamp = runCatching { Instant.ofEpochMilli(nowMillis).toString() }.getOrNull()
            ?: return HandoffBuildResult(null, "Could not create a valid draft timestamp.")
        val images = (listOf(product.imageUrl) + readStrings(product.galleryImagesJson)).filter { safeImage(it) }.distinct().take(16)
        val features = readStrings(product.featuresJson).take(40)
        val specs = readStringMap(product.specificationsJson)
        val variations = readVariations(product.variantsJson)
        val source = HandoffSource(
            url = product.sourceUrl,
            supplier_host = sourceUri.host.lowercase(),
            captured_at = timestamp,
            title = clean(product.name, 300),
            brand = clean(product.brand, 150),
            price = clean(product.price, 100),
            currency = clean(product.currency, 12)?.uppercase(),
            original_price = clean(product.originalPrice, 100),
            description = clean(product.description, 4000),
            images = images.take(8),
            features = features,
            specifications = specs,
            variations = variations,
            sku = clean(product.sku, 150),
            availability = clean(product.availability, 100),
            category = clean(product.category, 150),
            seller = clean(product.seller, 150)
        )
        val handoff = ProductHandoff(
            schema = ADMIN_HANDOFF_SCHEMA,
            draft_id = UUID.randomUUID().toString(),
            created_at = timestamp,
            expires_at = Instant.ofEpochMilli(nowMillis + ADMIN_HANDOFF_TTL_MILLIS).toString(),
            sources = listOf(source),
            product = HandoffProduct(
                title = clean(product.name, 300),
                brand = clean(product.brand, 150),
                description = clean(product.description, 4000),
                supplier_reference_price = clean(product.price, 100),
                supplier_reference_currency = clean(product.currency, 12)?.uppercase(),
                sku = clean(product.sku, 150),
                images = images,
                features = features,
                specifications = specs,
                variations = variations
            )
        )
        val result=validateSerialized(runCatching { adapter.toJson(handoff) }.getOrNull(), nowMillis)
        val videoWarning=if(readStrings(product.videosJson).isNotEmpty())listOf("Admin's current v1 handoff schema has no video field; video URLs remain local and are not included in the handoff.")else emptyList()
        return result.copy(warnings=videoWarning)
    }

    fun validateSerialized(json: String?, nowMillis: Long = System.currentTimeMillis()): HandoffBuildResult {
        if (json.isNullOrBlank()) return HandoffBuildResult(null, "The product draft could not be serialized.")
        if (json.toByteArray(Charsets.UTF_8).size > ADMIN_HANDOFF_MAX_BYTES) return HandoffBuildResult(null, "The product draft is larger than Admin's 64 KB limit.")
        val parsed = runCatching { adapter.fromJson(json) }.getOrNull() ?: return HandoffBuildResult(null, "The product draft is not valid JSON.")
        val created = runCatching { Instant.parse(parsed.created_at).toEpochMilli() }.getOrNull()
        val expires = runCatching { Instant.parse(parsed.expires_at).toEpochMilli() }.getOrNull()
        val idOk = parsed.draft_id.matches(Regex("^[0-9a-f-]{16,80}$", RegexOption.IGNORE_CASE))
        if (parsed.schema != ADMIN_HANDOFF_SCHEMA || !idOk || created == null || expires == null ||
            created > nowMillis + 30_000 || expires <= nowMillis || expires <= created || expires > created + ADMIN_HANDOFF_TTL_MILLIS + 5_000 ||
            parsed.sources.isEmpty() || parsed.sources.size > 8 || (parsed.product.title?.length ?: 0) > 300) {
            return HandoffBuildResult(null, "The product draft failed NEXTVO Admin's required schema, timestamp, or source validation.")
        }
        if (parsed.sources.any { source -> parsePublicSource(source.url) == null || source.captured_at.isBlank() || source.supplier_host.isBlank() }) {
            return HandoffBuildResult(null, "A source URL or supplier hostname is invalid.")
        }
        return HandoffBuildResult(json)
    }

    private fun readStrings(raw: String): List<String> = runCatching { val a=JSONArray(raw); (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.getOrDefault(emptyList())
    private fun readStringMap(raw: String): Map<String,String> = runCatching { val o=JSONObject(raw);o.keys().asSequence().take(100).mapNotNull{k->o.optString(k).takeIf(String::isNotBlank)?.let{k to it.take(500)}}.toMap() }.getOrDefault(emptyMap())
    private fun readVariations(raw: String): List<HandoffVariation> = runCatching { val a=JSONArray(raw);(0 until minOf(a.length(),40)).mapNotNull{i->a.optJSONObject(i)?.let{o->val n=o.optString("name").take(80);val values=readStrings(o.optJSONArray("values")?.toString().orEmpty()).take(50);if(n.isNotBlank()&&values.isNotEmpty())HandoffVariation(n,values)else null}} }.getOrDefault(emptyList())
    private fun clean(value: String?, max: Int): String? = value?.replace("\u0000", "")?.trim()?.take(max)?.takeIf { it.isNotEmpty() }

    private fun parsePublicSource(raw: String): URI? = runCatching {
        val uri = URI(raw)
        val host = uri.host?.lowercase()?.trimEnd('.')?.removePrefix("[")?.removeSuffix("]") ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null || host.length > 253 ||
            host == "localhost" || listOf(".localhost", ".local", ".internal", ".lan", ".home", ".corp", ".test", ".invalid", ".example").any(host::endsWith) ||
            isNonPublicIp(host)) return null
        uri
    }.getOrNull()

    private fun safeImage(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null && !isNonPublicIp(uri.host.lowercase()) &&
            !listOf(".localhost", ".local", ".internal", ".lan", ".home", ".corp", ".test", ".invalid", ".example").any(uri.host.lowercase()::endsWith)
    }.getOrDefault(false)

    private fun isNonPublicIp(host: String): Boolean {
        if (host.contains(':')) return runCatching {
            val address = java.net.InetAddress.getByName(host)
            val bytes = address.address.map { it.toInt() and 0xff }
            val uniqueLocal = bytes.size == 16 && (bytes[0] in 0xfc..0xfd)
            val multicast = bytes.firstOrNull() == 0xff
            val documentation = bytes.size == 16 && bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8
            address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress || uniqueLocal || multicast || documentation
        }.getOrDefault(true)
        if (!host.all { it.isDigit() || it == '.' }) return false
        val octets = host.split('.')
        if (octets.size != 4 || octets.any { part ->
                val value = part.toIntOrNull()
                part.isEmpty() || value == null || value !in 0..255
            }) return true
        val a = octets[0].toInt()
        val b = octets[1].toInt()
        val c = octets[2].toInt()
        return a == 0 || a == 10 || a == 127 || (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127) ||
            (a == 192 && b == 0 && c == 0) || (a == 192 && b == 0 && c == 2) ||
            (a == 198 && b in 18..19) || (a == 198 && b == 51 && c == 100) ||
            (a == 203 && b == 0 && c == 113) || a >= 224
    }
}
