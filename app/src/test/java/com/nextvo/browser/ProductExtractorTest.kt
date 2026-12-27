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

    @Test fun extractsAliExpressLikeProductFixture() {
        val fixture = """{"productCandidate":true,"method":"AliExpress page signals","name":"Wireless Earbuds","description":"Bluetooth earbuds with charging case","price":"12.50","currency":"USD","images":["https://ae01.alicdn.com/kf/earbuds-front.jpg","https://ae01.alicdn.com/kf/earbuds-side.jpg"],"variants":[{"name":"Color","values":["Black","White"]},{"name":"Size","values":["Standard"]}]}"""
        val product = ProductExtractor.extract("https://www.aliexpress.com/item/1005001234567890.html", "", fixture)!!

        assertEquals("Wireless Earbuds", product.name)
        assertEquals("12.50", product.price)
        assertEquals("USD", product.currency)
        assertEquals(2, product.images.size)
        assertEquals("Bluetooth earbuds with charging case", product.description)
        assertEquals(listOf("Black", "White"), product.variants[0].getJSONArray("values").let { array -> (0 until array.length()).map { array.getString(it) } })
        assertEquals("Size", product.variants[1].optString("name"))
    }

    @Test fun extractsAlibabaLikeProductFixture() {
        val fixture = """{"productCandidate":true,"method":"Alibaba detailData","name":"Cotton T-Shirt","price":"4.20","originalPrice":"6.00","currency":"USD","images":["https://sc04.alicdn.com/kf/shirt-front.jpg"],"description":"Cotton crew-neck shirt","specifications":{"Material":"Cotton","Sleeve":"Short sleeve"},"variants":[{"name":"Size","values":["S","M","L"]}]}"""
        val product = ProductExtractor.extract("https://www.alibaba.com/product-detail/cotton-shirt_123456.html", "", fixture)!!

        assertEquals("Cotton T-Shirt", product.name)
        assertEquals("4.20", product.price)
        assertEquals("USD", product.currency)
        assertEquals(listOf("https://sc04.alicdn.com/kf/shirt-front.jpg"), product.images)
        assertEquals("Cotton", product.specifications["Material"])
        assertEquals("Short sleeve", product.specifications["Sleeve"])
        assertEquals("Size", product.variants.single().optString("name"))
    }

    @Test fun nullAndUndefinedImagePathSegmentsAreDropped() {
        val product = ProductExtractor.extract(
            "https://shop.example.com/item/123",
            "Product",
            """{"name":"Product","images":["https://example.com/null","https://example.com/undefined","https://example.com/images/real.jpg"]}"""
        )!!
        assertEquals(listOf("https://example.com/images/real.jpg"), product.images)
    }

    @Test fun rejectsEmptyProductData() {
        assertNull(ProductExtractor.extract("https://shop.example.com/item/123", "", "{}"))
    }
}
