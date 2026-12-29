package com.reiniertutoriales.vireoexplorertv

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportScreenTest {
    @Test fun comparesReleaseComponentsNumerically() {
        assertFalse(newerRelease("0.1.2", "0.1.2"))
        assertFalse(newerRelease("1.0.0", "0.99.99"))
        assertTrue(newerRelease("0.1.2", "v0.1.10"))
        assertTrue(newerRelease("0.9.9", "0.10.0"))
    }

    @Test fun rejectsUnexpectedReleaseTags() {
        for (tag in listOf("", "latest", "1.2", "1.2.3-beta", "1.2.-1", "1.2.999999999999")) {
            assertTrue(runCatching { newerRelease("0.1.2", tag) }.isFailure)
        }
    }
}

class InstallFailureMessageTest {
    @Test fun explainsWhatTheUserCanFix() {
        assertEquals(R.string.support_install_no_space, installFailureMessage(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertEquals(R.string.support_install_conflict, installFailureMessage(PackageInstaller.STATUS_FAILURE_CONFLICT))
        assertEquals(R.string.support_install_conflict, installFailureMessage(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE))
        assertEquals(R.string.support_install_failed, installFailureMessage(PackageInstaller.STATUS_FAILURE_BLOCKED))
        assertEquals(R.string.support_install_failed, installFailureMessage(PackageInstaller.STATUS_FAILURE))
    }
}

class ReleaseApkTest {
    private val digest = "sha256:" + "b3f620118f7b29c5e3db26bea412f2c482950d1c333c0c22b432a142e0416e39"
    private val base = "https://github.com/ReinierTutoriales/VireoExplorerTV/releases/download/0.1.7/"
    private fun apk(name: String = "VireoExplorerTV-0.1.7.apk", url: String = base + name,
                    size: Long = 4_590_130, digest: String? = this.digest) = ReleaseAsset(name, url, size, digest)

    @Test fun picksTheSignedApkOfTheTag() {
        val selected = releaseApk("0.1.7", listOf(ReleaseAsset("SHA256SUMS", base + "SHA256SUMS", 92, digest), apk()))
        assertEquals(ReleaseApk("VireoExplorerTV-0.1.7.apk", base + "VireoExplorerTV-0.1.7.apk", 4_590_130,
            digest.removePrefix("sha256:")), selected)
    }

    @Test fun readsTheTagOnlyFromThisRepository() {
        val page = "https://github.com/ReinierTutoriales/VireoExplorerTV/releases/tag/"
        assertEquals("0.1.10", releaseTagFromRedirect(page + "0.1.10"))
        for (location in listOf(null, "", page, page + "../../x", "https://github.com/login", page + "latest",
            "https://example.com/ReinierTutoriales/VireoExplorerTV/releases/tag/0.1.10",
            "https://github.com/other/VireoExplorerTV/releases/tag/0.1.10")) {
            assertNull(releaseTagFromRedirect(location))
        }
    }

    @Test fun readsTheApkDigestFromTheChecksumFile() {
        val sha256 = digest.removePrefix("sha256:")
        val expected = ReleaseApk("VireoExplorerTV-0.1.7.apk", base + "VireoExplorerTV-0.1.7.apk", null, sha256)
        assertEquals(expected, releaseApkFromChecksums("0.1.7", "$sha256  VireoExplorerTV-0.1.7.apk\n"))
        assertEquals(expected, releaseApkFromChecksums("0.1.7", "$sha256 *VireoExplorerTV-0.1.7.apk"))
        assertNull(releaseApkFromChecksums("0.1.8", "$sha256  VireoExplorerTV-0.1.7.apk\n"))
        assertNull(releaseApkFromChecksums("0.1.7", "abc  VireoExplorerTV-0.1.7.apk\n"))
        assertNull(releaseApkFromChecksums("0.1.7", "<html>"))
    }

    @Test fun rejectsAssetsThatCannotBeVerified() {
        assertNull(releaseApk("0.1.7", listOf(apk(name = "VireoExplorerTV-0.1.6.apk"))))
        assertNull(releaseApk("0.1.7", listOf(apk(url = "https://example.com/VireoExplorerTV-0.1.7.apk"))))
        assertNull(releaseApk("0.1.7", listOf(apk(digest = null))))
        assertNull(releaseApk("0.1.7", listOf(apk(digest = "sha256:abc"))))
        assertNull(releaseApk("0.1.7", listOf(apk(size = 0))))
        assertNull(releaseApk("0.1.7", listOf(apk(size = 65L * 1024 * 1024))))
    }
}
