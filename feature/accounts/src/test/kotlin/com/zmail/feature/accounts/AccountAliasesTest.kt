package com.zmail.feature.accounts

import org.junit.Assert.*
import org.junit.Test

class AccountAliasesTest {
    @Test fun trimsAndDeduplicatesPlusAliases() {
        assertEquals(listOf("one+work@example.invalid"),
            AccountAliases.normalize(" One+Work@example.invalid \r\n\none+work@example.invalid"))
    }
    @Test fun invalidLinePreservesBlankLineNumbering() {
        assertEquals(3, AccountAliases.invalidLine("a@test\n\nbad@@test"))
        assertEquals(1, AccountAliases.invalidLine("a@test,b@test"))
    }
    @Test(expected = IllegalArgumentException::class)
    fun neverSilentlyDropsInvalidRows() {
        AccountAliases.normalize("one@example.invalid\ninvalid")
    }
    @Test fun clearingAllIsAllowed() {
        assertTrue(AccountAliases.normalize(" \n ").isEmpty())
    }
}
