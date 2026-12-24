package com.nextvo.browser

import com.nextvo.browser.extraction.ProductExtractor
import org.junit.Assert.*
import org.junit.Test

class ProductExtractorTest {
    @Test fun rejectsNonHttpAndInvalidUrls() {
        assertFalse(ProductExtractor.validHttpUrl("javascript:alert(1)"))
        assertFalse(ProductExtractor.validHttpUrl("not-a-url"))
    }

    @Test fun acceptsPublicHttpUrlsAndRejectsPrivateOnes() {
        assertTrue(ProductExtractor.validHttpUrl("https://shop.example.com/item"))
        assertTrue(ProductExtractor.validHttpUrl("http://shop.example.com/item"))
        assertFalse(ProductExtractor.validHttpUrl("http://localhost/item"))
        assertFalse(ProductExtractor.validHttpUrl("https://192.168.0.1/item"))
    }

    @Test fun extractsAvailableStructuredFieldsAndKeepsUnicode() {
        val raw = """{"productCandidate":true,"jsonLd":true,"name":"Café \"Orbit\" 🎧","description":"first line\nsecond\\line","price":"1200","originalPrice":"1500","currency":"NGN","image":"https://shop.example.com/i.jpg","images":["https://shop.example.com/i.jpg","https://shop.example.com/alt.jpg"],"videos":["https://shop.example.com/demo.mp4"],"brand":"Acme","sku":"SKU-4","category":"Audio","availability":"InStock","seller":"Seller","rating":"4.7","reviewCount":"25","features":["ANC"],"specifications":{"Color":"blue"},"variants":[{"name":"Color","values":["Blue","Black"]}]}"""
        val p = ProductExtractor.extract("https://shop.example.com/p", "fallback", raw)!!

        assertEquals("Café \"Orbit\" 🎧", p.name)
        assertEquals("first line\nsecond\\line", p.description)
        assertEquals("1500", p.originalPrice)
        assertEquals("NGN", p.currency)
        assertEquals(2, p.images.size)
        assertEquals(1, p.videos.size)
        assertEquals("SKU-4", p.sku)
        assertEquals("4.7", p.rating)
        assertEquals("25", p.reviewCount)
        assertEquals("blue", p.specifications["Color"])
        assertEquals("Color", p.variants.single().optString("name"))
        assertTrue(p.confidence >= 70)
    }

    @Test fun acceptsPartialProductWhenNameOrPriceOrImagesExist() {
        // Only name present
        val onlyName = ProductExtractor.extract(
            "https://shop.example.com/p",
            "Real Product Title",
            """{"name":"Real Product Title"}"""
        )
        assertNotNull(onlyName)
        assertEquals("Real Product Title", onlyName!!.name)
        assertTrue(onlyName.warnings.any { it.contains("Price", ignoreCase = true) })

        // Only price present
        val onlyPrice = ProductExtractor.extract(
            "https://shop.example.com/p",
            "",
            """{"price":"4999","currency":"NGN"}"""
        )
        assertNotNull(onlyPrice)
        assertEquals("Untitled product", onlyPrice!!.name)
        assertEquals("4999", onlyPrice.price)

        // Only images present
        val onlyImages = ProductExtractor.extract(
            "https://shop.example.com/p",
            "",
            """{"images":["https://cdn.example.com/a.jpg"]}"""
        )
        assertNotNull(onlyImages)
        assertEquals(1, onlyImages!!.images.size)
    }

    @Test fun stillRejectsCompletelyEmptyNonProductPages() {
        assertNull(ProductExtractor.extract("https://shop.example.com/", "Generic landing page", "{}"))
        assertNull(ProductExtractor.extract("https://shop.example.com/search", "Search results", """{"title":""}"""))
    }

    @Test fun missingValuesStayUnknownAndWarningsAreAdded() {
        val p = ProductExtractor.extract(
            "https://shop.example.com/p",
            "Real title",
            """{"productCandidate":true,"name":"Real title"}"""
        )!!
        assertEquals("Real title", p.name)
        assertEquals("", p.price)
        assertEquals("", p.image)
        assertTrue(p.warnings.any { it.contains("Price", ignoreCase = true) })
        assertTrue(p.warnings.any { it.contains("image", ignoreCase = true) })
    }

    @Test fun decodesWebViewEvaluationJsonStringWithoutLosingUnicodeOrEscapes() {
        val raw = "\"{\\\"productCandidate\\\":true,\\\"name\\\":\\\"Caf\\\\u00e9 \\uD83C\\uDFA7\\\",\\\"description\\\":\\\"line1\\\\nline2\\\\\\\\tail\\\"}\""
        val decoded = ProductExtractor.decodeEvaluationResult(raw)!!
        val product = ProductExtractor.extract("https://shop.example.com/p", "", decoded)!!
        assertEquals("Café 🎧", product.name)
        assertEquals("line1\nline2\\tail", product.description)
    }

    @Test fun invalidMediaUrlsAreRemovedAndDuplicatesCollapsed() {
        val p = ProductExtractor.extract(
            "https://shop.example.com/p",
            "Item",
            """{"productCandidate":true,"name":"Item","images":["javascript:alert(1)","https://cdn.example.com/a.jpg","https://cdn.example.com/a.jpg#gallery"],"videos":["file:///private/movie.mp4","javascript:alert(1)","https://cdn.example.com/demo.mp4"]}"""
        )!!
        assertEquals(listOf("https://cdn.example.com/a.jpg"), p.images)
        assertEquals(listOf("https://cdn.example.com/demo.mp4"), p.videos)
    }
}
