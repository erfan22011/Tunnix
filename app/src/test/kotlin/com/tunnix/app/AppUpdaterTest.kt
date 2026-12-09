package com.tunnix.app

import com.tunnix.app.updater.AppUpdater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `test allowed download URLs restrict github_com to erfan22011 Tunnix releases`() {
        assertTrue(
            AppUpdater.isAllowedDownloadUrl(
                "https://github.com/erfan22011/Tunnix/releases/download/v1.1.7/Tunnix.apk"
            )
        )
        assertTrue(
            AppUpdater.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/123/app.apk"
            )
        )
        assertTrue(
            AppUpdater.isAllowedDownloadUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/123/app.apk"
            )
        )

        // Reject other GitHub repositories & non-HTTPS
        assertFalse(
            AppUpdater.isAllowedDownloadUrl(
                "https://github.com/attacker/malicious/releases/download/v1.0/app.apk"
            )
        )
        assertFalse(
            AppUpdater.isAllowedDownloadUrl(
                "http://github.com/erfan22011/Tunnix/releases/download/v1.1.7/Tunnix.apk"
            )
        )
        assertFalse(
            AppUpdater.isAllowedDownloadUrl(
                "https://evil.example.com/Tunnix.apk"
            )
        )
    }
}
