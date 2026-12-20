package com.nextvo.browser

import com.nextvo.browser.extraction.ProductExtractor
import org.junit.Assert.*
import org.junit.Test

class ProductExtractorTest {
    @Test fun rejectsNonHttpAndInvalidUrls() { assertFalse(ProductExtractor.validHttpUrl("javascript:alert(1)")); assertFalse(ProductExtractor.validHttpUrl("not-a-url")) }
    @Test fun acceptsHttpUrls() { assertTrue(ProductExtractor.validHttpUrl("https://shop.example/item")); assertTrue(ProductExtractor.validHttpUrl("http://localhost/item")) }
    @Test fun extractsAvailableStructuredFieldsAndKeepsUnicode() {
        val raw="""{"productCandidate":true,"jsonLd":true,"name":"Café \"Orbit\" 🎧","description":"first line\nsecond\\line","price":"1200","originalPrice":"1500","currency":"NGN","image":"https://shop.example/i.jpg","images":["https://shop.example/i.jpg","https://shop.example/alt.jpg"],"videos":["https://shop.example/demo.mp4"],"brand":"Acme","sku":"SKU-4","category":"Audio","availability":"InStock","seller":"Seller","rating":"4.7","reviewCount":"25","features":["ANC"],"specifications":{"Color":"blue"},"variants":[{"name":"Color","values":["Blue","Black"]}]}"""
        val p=ProductExtractor.extract("https://shop.example/p","fallback",raw)!!
        assertEquals("Café \"Orbit\" 🎧",p.name);assertEquals("first line\nsecond\\line",p.description);assertEquals("1500",p.originalPrice);assertEquals("NGN",p.currency)
        assertEquals(2,p.images.size);assertEquals(1,p.videos.size);assertEquals("SKU-4",p.sku);assertEquals("4.7",p.rating);assertEquals("25",p.reviewCount);assertEquals("blue",p.specifications["Color"]);assertEquals("Color",p.variants.single().optString("name"))
    }
    @Test fun missingValuesStayUnknownAndNonProductPagesAreNotMisidentified() {
        val p=ProductExtractor.extract("https://shop.example/p","Real title","""{"productCandidate":true}""")!!
        assertEquals("Real title",p.name);assertEquals("",p.price);assertEquals("",p.image);assertTrue("price" in p.warnings)
        assertNull(ProductExtractor.extract("https://shop.example/","Generic landing page","{}"))
    }
    @Test fun decodesWebViewEvaluationJsonStringWithoutLosingUnicodeOrEscapes() { val raw="\"{\\\"productCandidate\\\":true,\\\"name\\\":\\\"Caf\\\\u00e9 \\uD83C\\uDFA7\\\",\\\"description\\\":\\\"line1\\\\nline2\\\\\\\\tail\\\"}\"";val decoded=ProductExtractor.decodeEvaluationResult(raw)!!;val product=ProductExtractor.extract("https://shop.example/p","",decoded)!!;assertEquals("Café 🎧",product.name);assertEquals("line1\nline2\\tail",product.description) }
    @Test fun invalidMediaUrlsAreRemovedAndDuplicatesCollapsed() { val p=ProductExtractor.extract("https://shop.example/p","Item","""{"productCandidate":true,"name":"Item","images":["javascript:alert(1)","https://cdn.example/a.jpg","https://cdn.example/a.jpg#gallery"],"videos":["file:///private/movie.mp4","javascript:alert(1)","https://cdn.example/demo.mp4"]}""")!!;assertEquals(listOf("https://cdn.example/a.jpg"),p.images);assertEquals(listOf("https://cdn.example/demo.mp4"),p.videos) }
}
