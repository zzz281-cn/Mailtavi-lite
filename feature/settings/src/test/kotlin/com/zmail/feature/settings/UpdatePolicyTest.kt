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

    @Test fun parsesGitHubReleaseWithDigestAndSha256Asset() {
        val hex = "9aea493cf59536a13cf6a655840bc28c498a58ac6b4c0f4dcaa663227312fc5e"
        val ghJson = """
            {
              "tag_name": "v0.5.1",
              "draft": false,
              "prerelease": false,
              "body": "发布说明内容",
              "assets": [
                {
                  "name": "Mailtavi-lite-0.5.1.apk",
                  "browser_download_url": "https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.1/Mailtavi-lite-0.5.1.apk",
                  "digest": "sha256:$hex"
                },
                {
                  "name": "Mailtavi-lite-0.5.1.apk.sha256",
                  "browser_download_url": "https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.1/Mailtavi-lite-0.5.1.apk.sha256"
                }
              ]
            }
        """.trimIndent()
        val item = UpdatePolicy.parse(ghJson, "com.zmail.app")
        assertEquals(null, item.code)
        assertEquals("0.5.1", item.name)
        assertEquals(hex, item.digest)
        assertEquals("发布说明内容", item.notes)
        assertEquals("https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.1/Mailtavi-lite-0.5.1.apk", item.url)
        assertEquals("https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.1/Mailtavi-lite-0.5.1.apk.sha256", item.sha256Url)
        assertEquals(true, UpdatePolicy.isNewer(item, 5, "0.5.0"))
        assertEquals(false, UpdatePolicy.isNewer(item, 6, "0.5.1"))
        assertEquals(false, UpdatePolicy.isNewer(item, 7, "0.6.0"))
    }

    @Test fun validatesRedirectsAndBlocksHttpDowngrade() {
        assertEquals(
            "https://objects.githubusercontent.com/pkg/app.apk",
            UpdatePolicy.resolveRedirect(
                "https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.1/app.apk",
                "https://objects.githubusercontent.com/pkg/app.apk"
            )
        )
        assertEquals(
            "https://github.com/next/app.apk",
            UpdatePolicy.resolveRedirect("https://github.com/start/app.apk", "/next/app.apk")
        )
        assertThrows(IllegalArgumentException::class.java) {
            UpdatePolicy.resolveRedirect("https://github.com/start", "http://insecure.example/app.apk")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdatePolicy.resolveRedirect("https://github.com/start", "https://u:p@example.com/app.apk")
        }
    }

    @Test fun parsesSha256CompanionFile() {
        val hex = "9aea493cf59536a13cf6a655840bc28c498a58ac6b4c0f4dcaa663227312fc5e"
        assertEquals(hex, UpdatePolicy.parseSha256Text("$hex  Mailtavi-lite-0.5.1.apk\n"))
        assertEquals(null, UpdatePolicy.parseSha256Text("not-a-hash"))
    }
}
