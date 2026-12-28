package com.zmail.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdatePolicyTest {
    @Test fun fallbackOnlyForRateLimits() {
        assertEquals(true, UpdatePolicy.isRateLimited(403, "0", null))
        assertEquals(true, UpdatePolicy.isRateLimited(429, null, null))
        assertEquals(false, UpdatePolicy.isRateLimited(403, "12", null))
        assertEquals(false, UpdatePolicy.isRateLimited(401, "0", null))
    }

    @Test fun fallbackPinsRepositoryTagAndCompanion() {
        val path = "/zzz281-cn/Mailtavi-lite/releases/tag/"
        val item = UpdatePolicy.fromLatestPage(path + "v0.5.3")
        assertEquals("0.5.3", item.name)
        assertEquals("https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.3/Mailtavi-lite-0.5.3.apk", item.url)
        assertEquals(item.url + ".sha256", item.sha256Url)
        for (url in listOf("https://example.invalid" + path + "v0.5.3", path + "v0.5.3-rc1", path + "v0.5.3?x=1", null)) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.fromLatestPage(url) }
        }
    }

    @Test fun missingOrMalformedDigestStopsOnlineUpdate() {
        for (hash in listOf(null, "", "1234", "z".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.requiredDigest(hash) }
        }
        assertEquals("a".repeat(64), UpdatePolicy.requiredDigest("a".repeat(64)))
    }

    @Test fun releaseSkipsDebugAndUnsignedPackages() {
        val raw = """{"tag_name":"v1.2.0","assets":[
            {"name":"Mailtavi-lite-debug.apk","browser_download_url":"https://example.invalid/debug.apk"},
            {"name":"app-unsigned.apk","browser_download_url":"https://example.invalid/unsigned.apk"},
            {"name":"app-release.apk","browser_download_url":"https://example.invalid/release.apk","size":1234}
        ]}"""
        val item = UpdatePolicy.parseGitHubRelease(raw)
        assertEquals("https://example.invalid/release.apk", item.url)
        assertEquals(1234L, item.size)
        assertEquals(true, UpdatePolicy.isNewer(item, 1, "1.2.0-rc.1"))
        assertThrows(IllegalArgumentException::class.java) {
            UpdatePolicy.isNewer(item.copy(name = "latest"), 1, "1.2.0")
        }
    }

    @Test fun progressPreservesBytesWithOrWithoutContentLength() = kotlinx.coroutines.runBlocking {
        val bytes = ByteArray(600001) { it.toByte() }
        for (size in listOf(null, bytes.size.toLong())) {
            val output = java.io.ByteArrayOutputStream()
            val seen = mutableListOf<Long>()
            copyBounded(bytes.inputStream(), output, bytes.size, size) { seen.add(it) }
            assertEquals(listOf(0L, 262144L, 524288L, 600001L), seen)
            org.junit.Assert.assertArrayEquals(bytes, output.toByteArray())
        }
    }

    @Test fun truncatedAndOversizedFilesFail() {
        for (size in listOf(3L, 5L, null)) {
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking {
                    copyBounded(ByteArray(4).inputStream(), java.io.ByteArrayOutputStream(), if (size == null) 3 else 8, size)
                }
            }
        }
    }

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
