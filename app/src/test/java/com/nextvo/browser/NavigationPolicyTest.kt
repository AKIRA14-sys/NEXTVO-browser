package com.nextvo.browser

import com.nextvo.browser.browser.NavigationDecision
import com.nextvo.browser.browser.NavigationPolicy
import org.junit.Assert.*
import org.junit.Test

class NavigationPolicyTest {
    @Test fun onlyPublicHttpAndHttpsAreWebDestinations() {
        assertEquals("https://shop.example.com/item?id=4", (NavigationPolicy.classify("https://shop.example.com/item?id=4") as NavigationDecision.Web).url)
        assertTrue(NavigationPolicy.classify("http://127.0.0.1/") is NavigationDecision.Blocked)
        assertTrue(NavigationPolicy.classify("https://user:pass@shop.example.com/") is NavigationDecision.Blocked)
        assertTrue(NavigationPolicy.classify("https://[bad") is NavigationDecision.Blocked)
    }
    @Test fun appSchemesAreInterceptedAndNeverClassifiedAsWeb() {
        val result = NavigationPolicy.classify("aliexpress://product/detail?productId=123")
        assertTrue(result is NavigationDecision.AppLink)
        assertEquals("AliExpress", (result as NavigationDecision.AppLink).marketplace)
        assertTrue(NavigationPolicy.classify("intent://product/#Intent;scheme=https;end") is NavigationDecision.AppLink)
        assertTrue(NavigationPolicy.classify("market://details?id=foo") is NavigationDecision.AppLink)
        assertTrue(NavigationPolicy.classify("javascript:alert(1)") is NavigationDecision.AppLink)
    }
    @Test fun fallbackMustBePublicHttps() {
        assertEquals("https://shop.example.com/item", NavigationPolicy.safeHttpsFallback("https://shop.example.com/item"))
        listOf("http://shop.example.com", "https://localhost/item", "https://192.168.0.1/item", "javascript:alert(1)", "https://user@shop.example.com/").forEach {
            assertNull(NavigationPolicy.safeHttpsFallback(it))
        }
    }
    @Test fun explicitSchemeDetectionDoesNotMistakeSearchText() {
        assertTrue(NavigationPolicy.hasExplicitScheme("aliexpress://product/detail"))
        assertFalse(NavigationPolicy.hasExplicitScheme("coffee beans"))
    }
}
