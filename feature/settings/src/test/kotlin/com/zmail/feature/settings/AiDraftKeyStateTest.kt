package com.zmail.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDraftKeyStateTest {

    @Test
    fun draftKeyClearsOnHostPortPathOrValidityChange() {
        val initial = AiDraftKeyState().onKeyChanged("sk-draft-1234", "https://a.example.invalid/v1")
        assertEquals("sk-draft-1234", initial.value)
        assertEquals("https://a.example.invalid/v1/chat/completions", initial.boundEndpoint)
        assertNotNull(initial.matchedFor("https://a.example.invalid/v1"))

        // Equivalent normalized URL (uppercase host, trailing slash) keeps draft intact.
        val sameNorm = initial.onBaseUrlChanged("https://A.Example.Invalid/v1/")
        assertEquals("sk-draft-1234", sameNorm.value)
        assertFalse(sameNorm.clearedForEndpointChange)
        assertEquals("sk-draft-1234", sameNorm.matchedFor("https://A.Example.Invalid/v1/")?.first)

        // Changing host clears draft immediately.
        val diffHost = initial.onBaseUrlChanged("https://b.example.invalid/v1")
        assertEquals("", diffHost.value)
        assertEquals("", diffHost.boundEndpoint)
        assertTrue(diffHost.clearedForEndpointChange)
        assertNull(diffHost.matchedFor("https://b.example.invalid/v1"))

        // Subsequent URL edits (e.g. backspacing and retyping host) must preserve the cleared notice.
        val whileTyping = diffHost.onBaseUrlChanged("https://")
        assertTrue(whileTyping.clearedForEndpointChange)
        assertEquals("", whileTyping.value)
        val afterRetype = whileTyping.onBaseUrlChanged("https://new.example.invalid/v1")
        assertTrue(afterRetype.clearedForEndpointChange)
        val reentered = afterRetype.onKeyChanged("sk-new-7777", "https://new.example.invalid/v1")
        assertFalse(reentered.clearedForEndpointChange)
        assertEquals("sk-new-7777", reentered.value)
        assertEquals("https://new.example.invalid/v1/chat/completions", reentered.boundEndpoint)

        // Changing port clears draft immediately.
        val diffPort = initial.onBaseUrlChanged("https://a.example.invalid:8443/v1")
        assertEquals("", diffPort.value)
        assertTrue(diffPort.clearedForEndpointChange)
        assertNull(diffPort.matchedFor("https://a.example.invalid:8443/v1"))

        // Changing path clears draft immediately.
        val diffPath = initial.onBaseUrlChanged("https://a.example.invalid/v2")
        assertEquals("", diffPath.value)
        assertTrue(diffPath.clearedForEndpointChange)
        assertNull(diffPath.matchedFor("https://a.example.invalid/v2"))

        // Invalid/HTTP URL clears draft immediately.
        val http = initial.onBaseUrlChanged("http://a.example.invalid/v1")
        assertEquals("", http.value)
        assertTrue(http.clearedForEndpointChange)

        // Direct matchedFor check against another endpoint without calling onBaseUrlChanged also refuses.
        assertNull(initial.matchedFor("https://evil.example.invalid/v1"))
        assertNull(initial.matchedFor("https://a.example.invalid:9443/v1"))
        assertNull(initial.matchedFor("https://a.example.invalid/other"))
    }

    @Test
    fun draftKeyEnteredBeforeValidUrlCannotBeReusedAfterFillingEndpoint() {
        val typedOnInvalid = AiDraftKeyState().onKeyChanged("sk-temp-9999", "not-a-url")
        assertEquals("", typedOnInvalid.boundEndpoint)
        assertNull(typedOnInvalid.matchedFor("https://real.example.invalid/v1"))
        val afterFill = typedOnInvalid.onBaseUrlChanged("https://real.example.invalid/v1")
        assertEquals("", afterFill.value)
        assertTrue(afterFill.clearedForEndpointChange)
    }

    @Test
    fun sameEndpointNormalUsageWorksSmoothly() {
        val draft = AiDraftKeyState().onKeyChanged("  sk-ok-5555  ", "https://api.example.invalid/v1")
        val matched = draft.matchedFor("https://api.example.invalid/v1")
        assertNotNull(matched)
        assertEquals("sk-ok-5555", matched!!.first)
        assertEquals("https://api.example.invalid/v1/chat/completions", matched.second)
        val afterSave = draft.cleared()
        assertEquals("", afterSave.value)
        assertFalse(afterSave.clearedForEndpointChange)
    }
}
