package com.nextvo.browser.extraction

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.nextvo.browser.browser.NavigationPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.InetAddress
import java.net.URL

/** Fetches only explicitly supplied public HTTPS image URLs; never uses WebView cookies or credentials. */
data class PublicImageResult(val bitmap: Bitmap?, val error: String?)

object PublicImageProbe {
    private const val MAX_BYTES = 6 * 1024 * 1024
    private const val MAX_REDIRECTS = 4
    private val networkSlots = Semaphore(4)

    suspend fun load(rawUrl: String): PublicImageResult = withContext(Dispatchers.IO) {
        networkSlots.withPermit { fetch(rawUrl) }
    }

    internal fun classifyResponse(status: Int, contentType: String?, contentLength: Long): String? = when {
        status !in 200..299 -> "Server returned HTTP $status"
        contentType?.substringBefore(';')?.trim()?.startsWith("image/", ignoreCase = true) != true -> "URL did not return an image"
        contentLength > MAX_BYTES -> "Image exceeds the 6 MB preview limit"
        else -> null
    }

    private fun resolvesOnlyToPublicAddresses(url: String): Boolean = runCatching {
        val host = URI(url).host ?: return false
        val addresses = InetAddress.getAllByName(host)
        addresses.isNotEmpty() && addresses.all { address ->
            val bytes = address.address.map { it.toInt() and 0xff }
            val first = bytes.firstOrNull() ?: return@all false
            val second = bytes.getOrNull(1) ?: -1
            val third = bytes.getOrNull(2) ?: -1
            val reservedV4 = bytes.size == 4 && (
                first == 0 || first == 10 || first == 127 || first >= 224 ||
                    (first == 169 && second == 254) || (first == 172 && second in 16..31) ||
                    (first == 192 && second == 168) || (first == 100 && second in 64..127) ||
                    (first == 192 && second == 0 && (third == 0 || third == 2)) ||
                    (first == 198 && second in 18..19) || (first == 198 && second == 51 && third == 100) ||
                    (first == 203 && second == 0 && third == 113)
                )
            val reservedV6 = bytes.size == 16 && (first in 0xfc..0xfd || first == 0xff ||
                (first == 0x20 && second == 0x01 && bytes.getOrNull(2) == 0x0d && bytes.getOrNull(3) == 0xb8))
            !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                !address.isSiteLocalAddress && !address.isMulticastAddress && !reservedV4 && !reservedV6
        }
    }.getOrDefault(false)

    private fun fetch(rawUrl: String): PublicImageResult {
        var current = NavigationPolicy.safeHttpsFallback(rawUrl)
            ?: return PublicImageResult(null, "Not a safe public HTTPS image URL")
        repeat(MAX_REDIRECTS + 1) { hop ->
            var connection: HttpURLConnection? = null
            try {
                if (!resolvesOnlyToPublicAddresses(current)) return PublicImageResult(null, "Image host does not resolve to a public address")
                connection = URL(current).openConnection() as? HttpURLConnection
                    ?: return PublicImageResult(null, "Unsupported image connection")
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 4_000
                connection.readTimeout = 4_000
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "image/avif,image/webp,image/png,image/jpeg,image/gif,*/*;q=0.1")
                connection.setRequestProperty("User-Agent", "NEXTVO-Browser-ImagePreview/1.0")
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    if (hop >= MAX_REDIRECTS) return PublicImageResult(null, "Too many image redirects")
                    val location = connection.getHeaderField("Location")
                        ?: return PublicImageResult(null, "Image redirect did not include a destination")
                    current = NavigationPolicy.safeHttpsFallback(URI(current).resolve(location).toString())
                        ?: return PublicImageResult(null, "Image redirected to an unsafe or non-HTTPS address")
                    return@repeat
                }
                val problem = classifyResponse(status, connection.contentType, connection.contentLengthLong)
                if (problem != null) return PublicImageResult(null, problem)
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BYTES) return PublicImageResult(null, "Image exceeds the 6 MB preview limit")
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                if (!connection.contentType.orEmpty().startsWith("image/", true)) return PublicImageResult(null, "URL did not return an image")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return PublicImageResult(null, "Image data is empty or unsupported")
                var sample = 1
                while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return PublicImageResult(null, "Image data could not be decoded")
                return PublicImageResult(bitmap, null)
            } catch (error: Exception) {
                return PublicImageResult(null, error.message?.take(120)?.let { "Could not load image: $it" } ?: "Could not load image")
            } finally {
                connection?.disconnect()
            }
        }
        return PublicImageResult(null, "Image redirect could not be resolved")
    }
}
