package com.zmail.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdatePolicyTest {
    private val manifest = """
        {"packageName":"com.zmail.app","versionName":"0.2.0","versionCode":2,
         "apkUrl":"https://updates.example.invalid/app.apk","sha256":"${"A".repeat(64)}","notes":"更新说明"}
    """.trimIndent()

    @Test fun parsesReleaseAndNormalizesDigest() {
        val item = UpdatePolicy.parse(manifest, "com.zmail.app")
        assertEquals(2L, item.code)
        assertEquals("0.2.0", item.name)
        assertEquals("更新说明", item.notes)
        assertEquals("a".repeat(64), item.digest)
    }

    @Test fun rejectsPlaintextCredentialsAndLocalFiles() {
        for (url in listOf("http://example.invalid/v", "https://user:password@example.invalid/",
            "file:///download/app.apk", "https://example.invalid/#local", "bad")) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.https(url) }
        }
    }

    @Test fun rejectsWrongPackageBadDigestAndInsecureDownload() {
        for (bad in listOf(manifest.replace("com.zmail.app", "org.example"),
            manifest.replace("AAAA", "!"), manifest.replace("https:", "http:"),
            manifest.replace(":2,", ":0,"))) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.parse(bad, "com.zmail.app") }
        }
    }

    @Test fun rejectsSameOrLowerBuild() {
        for (version in listOf(1L, 2L)) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(2, version, true, true, null) }
        }
    }

    @Test fun requiresMatchingPackageSignerAndAnnouncedBuild() {
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(1, 2, false, true, 2) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(1, 2, true, false, 2) }
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.validate(1, 2, true, true, 3) }
        UpdatePolicy.validate(1, 2, true, true, 2)
        UpdatePolicy.validate(1, 2, true, true, null)
    }
}
