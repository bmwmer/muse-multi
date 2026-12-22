package com.museai.container

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateManagerTest {

    @Test
    fun newerPatchIsUpdate() {
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.4.7", "1.4.6"))
    }

    @Test
    fun equalVersionIsNotUpdate() {
        assertFalse(GitHubUpdateManager.isNewerVersion("v1.4.6", "1.4.6"))
    }

    @Test
    fun olderVersionIsNotUpdate() {
        assertFalse(GitHubUpdateManager.isNewerVersion("v1.4.5", "1.4.6"))
    }

    @Test
    fun minorBumpBeatsPatch() {
        assertTrue(GitHubUpdateManager.isNewerVersion("1.5", "1.4.9"))
    }

    @Test
    fun missingComponentsCountAsZero() {
        assertFalse(GitHubUpdateManager.isNewerVersion("1.4", "1.4.0"))
        assertTrue(GitHubUpdateManager.isNewerVersion("1.4.1", "1.4"))
    }

    @Test
    fun tagPrefixAndSuffixAreIgnored() {
        assertTrue(GitHubUpdateManager.isNewerVersion("release-2.0.1", "1.9.9"))
    }
}
