package com.nextvo.browser

import com.nextvo.browser.extraction.PublicImageProbe
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class PublicImageProbeTest {
    @Test fun rejectsBrokenAndNonImageResponses() {
        assertEquals("Server returned HTTP 404", PublicImageProbe.classifyResponse(404, "image/jpeg", 12))
        assertEquals("URL did not return an image", PublicImageProbe.classifyResponse(200, "text/html", 12))
        assertNull(PublicImageProbe.classifyResponse(200, "image/webp", 1024))
    }
    @Test fun rejectsOversizedImageResponses() {
        assertEquals("Image exceeds the 6 MB preview limit", PublicImageProbe.classifyResponse(200, "image/jpeg", 7L * 1024 * 1024))
    }
    @Test fun neverFetchesNonHttpsOrPrivateImageUrls() = runBlocking {
        assertNotNull(PublicImageProbe.load("http://127.0.0.1/private.jpg").error)
        assertNotNull(PublicImageProbe.load("file:///data/local/tmp/image.jpg").error)
    }
}
