package com.nextvo.browser

import com.nextvo.browser.extraction.ProductExtractor
import org.junit.Assert.*
import org.junit.Test

class ProductExtractorTest {
    @Test fun rejectsNonHttpAndInvalidUrls() { assertFalse(ProductExtractor.validHttpUrl("javascript:alert(1)")); assertFalse(ProductExtractor.validHttpUrl("not-a-url")) }
    @Test fun acceptsHttpUrls() { assertTrue(ProductExtractor.validHttpUrl("https://shop.example/item")); assertTrue(ProductExtractor.validHttpUrl("http://localhost/item")) }
    @Test fun extractsOnlyKnownValuesAndTracksMethod() { val p=ProductExtractor.fromPage("https://shop.example/p", "Wireless buds", """{"price":"1200","currency":"NGN","image":"https://shop.example/i.jpg"}""")!!; assertEquals("Wireless buds",p.name); assertEquals("1200",p.price); assertEquals("NGN",p.currency); assertEquals(75,p.confidence); assertEquals("Page metadata",p.extractionMethod) }
    @Test fun missingInformationStaysMissing() { val p=ProductExtractor.fromPage("https://shop.example/p", "An item", "{}")!!; assertEquals("",p.price); assertEquals("",p.imageUrl); assertTrue(p.confidence<75) }
}
