package com.zmail.feature.composer

import org.junit.Assert.*
import org.junit.Test

class RecipientCheckTest {
    @Test fun typoStopsWholeMessage() {
        val check = RecipientCheck.parse("ok@example.org,broken", "other@example.org")
        assertTrue(check.error!!.contains("收件人 第 2"))
        assertTrue(check.to.isEmpty() && check.cc.isEmpty())
    }

    @Test fun invalidCopyStopsSend() {
        for (invalid in listOf("a@@example.org", "@example.org", "a@", "a b@test", "a..b@test", "a@-host", "x@a..b")) {
            assertTrue(RecipientCheck.parse("a@test", invalid).error!!.startsWith("抄送"))
        }
    }

    @Test fun handlesMixedSeparatorsAndDuplicates() {
        val check = RecipientCheck.parse("a+b@test，b@test；a+b@TEST", "b@test; c@test\r\nd@test,")
        assertNull(check.error)
        assertEquals(listOf("a+b@test", "b@test"), check.to)
        assertEquals(listOf("c@test", "d@test"), check.cc)
    }

    @Test fun allowsCopyOnly() {
        assertEquals(listOf("a@test"), RecipientCheck.parse("", "a@test").cc)
    }

    @Test fun emptySeparatorsAreNotRecipients() {
        assertNotNull(RecipientCheck.parse("，; ", ",").error)
    }
}
