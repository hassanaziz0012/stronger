package app.stronger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    private fun apk(v: String, url: String = "https://github.com/hassanaziz0012/stronger/releases/download/v$v/stronger-$v.apk") =
        GitHubAsset("stronger-$v.apk", url, 5_000_000)

    private fun release(v: String, vararg assets: GitHubAsset = arrayOf(apk(v)), draft: Boolean = false, pre: Boolean = false, body: String? = null) =
        GitHubRelease("v$v", "Stronger $v", body, draft, pre, "2026-12-12T09:52:42Z", assets.toList())

    @Test fun versionsCompareNumerically() {
        assertTrue(AppVersion.parse("1.0.10")!! > AppVersion.parse("1.0.9")!!)
        assertTrue(AppVersion.parse("v2.0.0")!! > AppVersion.parse("1.99.99")!!)
        assertEquals(0, AppVersion.parse("1.0")!!.compareTo(AppVersion.parse("1.0.0")!!))
        assertEquals("1.2.3", AppVersion.parse("v1.2.3-beta")!!.toString())
        assertNull(AppVersion.parse("latest"))
    }

    @Test fun picksTheNewestNewerRelease() {
        val releases = listOf(release("1.0.4"), release("1.0.6"), release("1.0.5"))
        assertEquals("v1.0.6", newerRelease(releases, "1.0.4")?.tag)
        assertNull(newerRelease(releases, "1.0.6"))
        assertNull(newerRelease(releases, "1.1.0"))
    }

    @Test fun skipsDraftsPrereleasesAndReleasesWithoutAnApk() {
        val releases = listOf(
            release("2.0.0", draft = true),
            release("1.9.0", pre = true),
            release("1.8.0", assets = arrayOf()),
            release("1.1.0"),
        )
        assertEquals("v1.1.0", newerRelease(releases, "1.0.4")?.tag)
    }

    @Test fun onlyTakesApksFromThisReposReleasesOverHttps() {
        val ok = apk("1.1.0")
        val elsewhere = listOf(
            apk("1.1.0", "http://github.com/hassanaziz0012/stronger/releases/download/v1.1.0/stronger-1.1.0.apk"),
            apk("1.1.0", "https://github.com/someone-else/stronger/releases/download/v1.1.0/stronger-1.1.0.apk"),
            apk("1.1.0", "https://evil.example/hassanaziz0012/stronger/releases/download/v1.1.0/stronger-1.1.0.apk"),
            apk("1.1.0", "https://github.com/hassanaziz0012/stronger/releases/download/../../../x/stronger.apk"),
            apk("1.1.0", "https://github.com/hassanaziz0012/stronger/releases/download//evil.example/stronger.apk"),
            GitHubAsset("notes.txt", "https://github.com/hassanaziz0012/stronger/releases/download/v1.1.0/notes.txt"),
        )
        for (a in elsewhere) assertNull(a.url, updateApk(release("1.1.0", a)))
        assertEquals(ok, updateApk(release("1.1.0", *elsewhere.toTypedArray(), ok)))
    }

    @Test fun releaseNotesDropTheInstallInstructions() {
        val body = "- Two-way cloud sync, so Claude can edit workout data (#3)\n- Fix a crash\n\n" +
            "Install `stronger-1.0.4.apk` on a phone running Android 13 or newer. The APK is not from the Play Store."
        assertEquals("• Two-way cloud sync, so Claude can edit workout data\n• Fix a crash", releaseNotes(body))
        assertEquals("• New thing", releaseNotes("- New thing\n$CHANGELOG_END\n\nAnything after the marker"))
        assertEquals(
            "First public release.",
            releaseNotes("First public release.\r\n\r\nInstall `stronger-1.0.0.apk` on a phone.\r\n\r\nFeatures are listed in the README and at https://stronger.hassandev.me."),
        )
        assertEquals("No notes for this version.", releaseNotes(null))
    }

    @Test fun changelogIsNewestFirstWithoutDrafts() {
        val log = changelog(listOf(release("1.0.2"), release("1.0.10"), release("1.0.3", draft = true)))
        assertEquals(listOf("1.0.10", "1.0.2"), log.map { it.version })
        assertTrue(log.all { it.date != null })
    }

    @Test fun thePromptListsEveryVersionSinceTheInstalledOne() {
        val releases = listOf(release("1.1.0"), release("1.0.9"), release("1.0.8"), release("1.0.7"), release("1.0.10", pre = true), release("1.2.0", draft = true))
        val newest = newerRelease(releases, "1.0.7")!!
        assertEquals(listOf("1.1.0", "1.0.9", "1.0.8"), changesSince(releases, "1.0.7", newest).map { it.version })
        assertEquals(listOf("1.1.0"), changesSince(releases, "1.0.9", newest).map { it.version })
    }

    @Test fun parsesTheGitHubApiShape() {
        val json = """[{"tag_name":"v1.0.4","name":"Stronger 1.0.4","draft":false,"prerelease":false,"published_at":"2026-12-12T09:52:42Z",
            "body":"- x","assets":[{"name":"stronger-1.0.4.apk","size":5522463,"browser_download_url":"https://github.com/hassanaziz0012/stronger/releases/download/v1.0.4/stronger-1.0.4.apk","extra":1}],"author":{}}]"""
        val r = AppJson.decodeFromString<List<GitHubRelease>>(json).single()
        assertEquals("v1.0.4", r.tag)
        assertEquals(5522463L, updateApk(r)?.size)
    }
}
