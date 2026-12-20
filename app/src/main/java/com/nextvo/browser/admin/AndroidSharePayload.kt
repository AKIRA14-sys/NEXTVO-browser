package com.nextvo.browser.admin

/** Chrome's installed Web Share Target expects a urlencoded POST whose `text` parameter is this whole document. */
data class AndroidSharePayload(val mimeType: String, val text: String, val subject: String)
object AndroidShareContract {
    fun fromValidatedDraft(result: HandoffBuildResult, subject: String): AndroidSharePayload? =
        result.json?.takeIf { result.isValid }?.let { AndroidSharePayload("text/plain", it, subject) }
}
