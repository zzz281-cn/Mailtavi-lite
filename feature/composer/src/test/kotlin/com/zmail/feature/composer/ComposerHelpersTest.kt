package com.zmail.feature.composer

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerHelpersTest {
    private val recents = listOf(
        "alice@example.com",
        "bob@company.org",
        "ALICE@example.com",
        "charlie@test.net",
        "dev@zmail.local"
    )

    @Test
    fun filterDeduplicatesAndMatchesActiveToken() {
        val matches = RecipientSuggestionHelper.filterSuggestions(recents, "al")
        assertEquals(listOf("alice@example.com", "dev@zmail.local"), matches)
    }

    @Test
    fun filterExcludesAlreadyEnteredAddresses() {
        val matches = RecipientSuggestionHelper.filterSuggestions(recents, "alice@example.com, b")
        assertEquals(listOf("bob@company.org"), matches)
    }

    @Test
    fun completedAddressDoesNotSuggestItselfAboveSubject() {
        assertEquals(emptyList<String>(),
            RecipientSuggestionHelper.filterSuggestions(recents, "bob@company.org， ALICE@example.com "))
    }

    @Test
    fun filterHandlesChineseCommaDelimiter() {
        val matches = RecipientSuggestionHelper.filterSuggestions(recents, "alice@example.com，ch")
        assertEquals(listOf("charlie@test.net"), matches)
    }

    @Test
    fun applySuggestionReplacesActiveTokenCleanly() {
        assertEquals(
            "alice@example.com, ",
            RecipientSuggestionHelper.applySuggestion("ali", "alice@example.com")
        )
        assertEquals(
            "alice@example.com, bob@company.org, ",
            RecipientSuggestionHelper.applySuggestion("alice@example.com, b", "bob@company.org")
        )
    }
}
