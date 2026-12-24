package com.nextvo.browser

import com.nextvo.browser.extraction.ProductExtractor
import org.junit.Assert.*
import org.junit.Test

class ProductExtractorTest {
    @Test fun rejectsNonHttpAndInvalidUrls() { assertFalse(ProductExtractor.validHttpUrl("javascript:alert(1)")); assertFalse(ProductExtractor.validHttpUrl("not-a-url")) }
    @Test fun acceptsPublicHttpUrlsAndRejectsPrivateOnes() { assertTrue(ProductExtractor.validHttpUrl("https://shop.example.com/item")); assertTrue(ProductExtractor.validHttpUrl("http://shop.example.com/item"));assertFalse(ProductExtractor.validHttpUrl("http://localhost/item"));assertFalse(ProductExtractor.validHttpUrl("https://192.168.0.1/item")) }
    @Test fun extractsAvailableStructuredFieldsAndKeepsUnicode() {
        val raw="""{"productCandidate":true,"jsonLd":true,"name":"Café \"Orbit\" 🎧","description":"first line\nsecond\\line","price":"1200","originalPrice":"1500","currency":"NGN","image":"https://shop.example.com/i.jpg","images":["https://shop.example.com/i.jpg","https://shop.example.com/alt.jpg"],"videos":["https://shop.example.com/demo.mp4"],"brand":"Acme","sku":"SKU-4","category":"Audio","availability":"InStock","seller":"Seller","rating":"4.7","reviewCount":"25","features":["ANC"],"specifications":{"Color":"blue"},"variants":[{"name":"Color","values":["Blue","Black"]}]}"""
        val p=ProductExtractor.extract("https://shop.example.com/p","fallback",raw)!!
        assertEquals("Café \"Orbit\" 🎧",p.name);assertEquals("first line\nsecond\\line",p.description);assertEquals("1500",p.originalPrice);assertEquals("NGN",p.currency)
        assertEquals(2,p.images.size);assertEquals(1,p.videos.size);assertEquals("SKU-4",p.sku);assertEquals("4.7",p.rating);assertEquals("25",p.reviewCount);assertEquals("blue",p.specifications["Color"]);assertEquals("Color",p.variants.single().optString("name"))
    }
    @Test fun missingValuesStayUnknownAndNonProductPagesAreNotMisidentified() {
        val p=ProductExtractor.extract("https://shop.example.com/p","Real title","""{"productCandidate":true}""")!!
        assertEquals("Real title",p.name);assertEquals("",p.price);assertEquals("",p.image);assertTrue(p.warnings.any { it.startsWith("Price", ignoreCase = true) })
        assertNull(ProductExtractor.extract("https://shop.example.com/","Generic landing page","{}"))
    }
    @Test fun decodesWebViewEvaluationJsonStringWithoutLosingUnicodeOrEscapes() { val raw="\"{\\\"productCandidate\\\":true,\\\"name\\\":\\\"Caf\\\\u00e9 \\uD83C\\uDFA7\\\",\\\"description\\\":\\\"line1\\\\nline2\\\\\\\\tail\\\"}\"";val decoded=ProductExtractor.decodeEvaluationResult(raw)!!;val product=ProductExtractor.extract("https://shop.example.com/p","",decoded)!!;assertEquals("Café 🎧",product.name);assertEquals("line1\nline2\\tail",product.description) }
    @Test fun invalidMediaUrlsAreRemovedAndDuplicatesCollapsed() { val p=ProductExtractor.extract("https://shop.example.com/p","Item","""{"productCandidate":true,"name":"Item","images":["javascript:alert(1)","https://cdn.example.com/a.jpg","https://cdn.example.com/a.jpg#gallery"],"videos":["file:///private/movie.mp4","javascript:alert(1)","https://cdn.example.com/demo.mp4"]}""")!!;assertEquals(listOf("https://cdn.example.com/a.jpg"),p.images);assertEquals(listOf("https://cdn.example.com/demo.mp4"),p.videos) }

    @Test fun extractsPartialProductFromTitleWithoutCandidateFlag() {
        val product = ProductExtractor.extract("https://shop.example.com/item/123", "Ceramic travel mug", """{"productCandidate":false}""")!!
        assertEquals("Ceramic travel mug", product.name)
        assertEquals("", product.price)
        assertEquals("", product.availability)
        assertTrue(product.warnings.contains("Price not found"))
        assertTrue(product.warnings.contains("No images found"))
    }

    @Test fun extractsPartialProductFromPriceOrValidImageWithoutCandidateFlag() {
        val priceOnly = ProductExtractor.extract("https://shop.example.com/item/123", "", """{"price":"18.50"}""")!!
        assertEquals("18.50", priceOnly.price)
        assertEquals("", priceOnly.name)
        assertTrue(priceOnly.warnings.contains("Product name not found"))

        val imageOnly = ProductExtractor.extract("https://shop.example.com/item/123", "", """{"image":"https://cdn.example.com/item.jpg"}""")!!
        assertEquals("https://cdn.example.com/item.jpg", imageOnly.image)
        assertTrue(imageOnly.warnings.contains("Price not found"))
    }

    @Test fun rejectsHomepageSearchAndCategoryPagesEvenWhenTheyHaveTitles() {
        assertNull(ProductExtractor.extract("https://shop.example.com/", "Store home", """{"name":"Store home"}"""))
        assertNull(ProductExtractor.extract("https://shop.example.com/search?q=mug", "Search results for mug", """{"name":"Search results for mug"}"""))
        assertNull(ProductExtractor.extract("https://shop.example.com/category/mugs", "Mugs", """{"name":"Mugs"}"""))
    }

    @Test fun jsonLdProductCanSucceedWithIncompleteFields() {
        val product = ProductExtractor.extract("https://shop.example.com/item/123", "", """{"jsonLd":true}""")!!
        assertEquals("", product.name)
        assertTrue(product.warnings.contains("Product name not found"))
        assertTrue(product.warnings.contains("Price not found"))
    }
}
