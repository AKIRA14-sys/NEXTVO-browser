package com.nextvo.browser

import com.nextvo.browser.admin.*
import com.nextvo.browser.data.ProductEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.UUID

class HandoffDraftTest {
    private fun product(url: String = "https://www.jumia.com.ng/catalog/item?id=33&ref=a%2Fb", name: String = "Café \"Orbit\" 🎧") = ProductEntity(
        id="p-1", name=name, description="First line\nSecond\\line — 日本語", imageUrl="https://cdn.jumia.com.ng/pic.jpg",
        sourceUrl=url, supplier="Jumia seller", price="15999.00", currency="NGN", extractionMethod="JSON-LD", confidence=75
    )
    private val adapter = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(ProductHandoff::class.java)

    @Test fun createsAdminSchemaUuidAndTenMinuteTimestamps() {
        val now=1_800_000_000_000L; val result=HandoffDraftBuilder.build(product(),now); assertTrue(result.error.orEmpty(),result.isValid)
        val d=adapter.fromJson(result.json!!)!!; assertEquals(ADMIN_HANDOFF_SCHEMA,d.schema); assertTrue(runCatching{UUID.fromString(d.draft_id)}.isSuccess)
        assertEquals(now,Instant.parse(d.created_at).toEpochMilli()); assertEquals(ADMIN_HANDOFF_TTL_MILLIS,Instant.parse(d.expires_at).toEpochMilli()-now)
        assertEquals("https://www.jumia.com.ng/catalog/item?id=33&ref=a%2Fb",d.sources.single().url); assertEquals("www.jumia.com.ng",d.sources.single().supplier_host)
    }
    @Test fun carriesUnicodeEscapesAndOptionalFieldsWithoutInventingValues() {
        val json=HandoffDraftBuilder.build(product(),1_800_000_000_000L).json!!; val d=adapter.fromJson(json)!!
        assertEquals("Café \"Orbit\" 🎧",d.product.title); assertEquals("First line\nSecond\\line — 日本語",d.product.description)
        assertEquals("15999.00",d.sources.single().price); assertEquals("NGN",d.sources.single().currency)
        assertNull(d.product.brand); assertNull(d.product.sku); assertTrue(json.contains("\"product\"")); assertTrue(json.contains("\"sources\""))
    }
    @Test fun rejectsMalformedAndPrivateSupplierAddressesAndRequiresValidEnvelope() {
        assertFalse(HandoffDraftBuilder.build(product("javascript:alert(1)"),1_800_000_000_000L).isValid)
        assertFalse(HandoffDraftBuilder.build(product("http://127.0.0.1/x"),1_800_000_000_000L).isValid)
        val good=HandoffDraftBuilder.build(product(),1_800_000_000_000L).json!!
        assertFalse(HandoffDraftBuilder.validateSerialized(good.replace(ADMIN_HANDOFF_SCHEMA,"unknown.schema"),1_800_000_000_000L).isValid)
        assertFalse(HandoffDraftBuilder.validateSerialized("not json",1_800_000_000_000L).isValid)
    }
    @Test fun draftIdsAreUniqueAndImagesAreFilteredSafely() {
        val now=1_800_000_000_000L; val a=HandoffDraftBuilder.build(product(),now).json!!; val b=HandoffDraftBuilder.build(product(),now).json!!
        assertNotEquals(adapter.fromJson(a)!!.draft_id,adapter.fromJson(b)!!.draft_id)
        val noImage=HandoffDraftBuilder.build(product().copy(imageUrl="http://cdn.example/image.jpg"),now).json!!
        assertTrue(adapter.fromJson(noImage)!!.product.images.isEmpty())
    }
    @Test fun invalidSourceDoesNotCreateAnExport() { assertFalse(HandoffDraftBuilder.build(product().copy(sourceUrl="not a URL")).isValid) }
    @Test fun shareContractUsesPlainTextAndCarriesTheEntireJsonDocument() { val draft=HandoffDraftBuilder.build(product(),1_800_000_000_000L);val share=AndroidShareContract.fromValidatedDraft(draft,"A title")!!;assertEquals("text/plain",share.mimeType);assertEquals(draft.json,share.text);assertEquals("A title",share.subject);assertNull(AndroidShareContract.fromValidatedDraft(HandoffBuildResult(null,"invalid"),"A")) }
    @Test fun rejectNonCanonicalLoopbackIPv4() { assertFalse(HandoffDraftBuilder.build(product("http://127.1/item"),1_800_000_000_000L).isValid) }
}
