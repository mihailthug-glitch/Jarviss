package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test

class UpdaterBuildNumberTest {
    @Test fun extractsReleaseNumberFromVersionName() {
        assertEquals(454, Updater.releaseBuildNumber("build-454", 1454))
        assertEquals(455, Updater.releaseBuildNumber("build-455", 1455))
    }

    @Test fun fallsBackToVersionCodeForSemanticReleaseVersions() {
        assertEquals(1705, Updater.releaseBuildNumber("1.0", 1705))
        assertEquals(1706, Updater.releaseBuildNumber("1.0", 1706))
    }

    @Test fun fallsBackToVersionCodeForDevelopmentBuilds() {
        assertEquals(1001, Updater.releaseBuildNumber("dev", 1001))
        assertEquals(1002, Updater.releaseBuildNumber(null, 1002))
    }
    @Test fun picksCompatibleSplitInDevicePreferenceOrder() {
        val arm64 = "https://example.test/arm64.apk" to "arm64-digest"
        val armv7 = "https://example.test/armv7.apk" to "armv7-digest"
        val universal = "https://example.test/universal.apk" to "universal-digest"
        val assets = mapOf("Jarviss-armeabi-v7a.apk" to armv7,
            "Jarviss-arm64-v8a.apk" to arm64, "Jarviss.apk" to universal)
        assertEquals(arm64, Updater.selectCompatibleApk(listOf("arm64-v8a", "armeabi-v7a"), assets))
        assertEquals(armv7, Updater.selectCompatibleApk(listOf("armeabi-v7a"), assets))
        assertEquals(universal, Updater.selectCompatibleApk(listOf("x86_64"), assets))
        assertNull(Updater.selectCompatibleApk(listOf("x86_64"), assets - "Jarviss.apk"))
        assertNull(Updater.selectCompatibleApk(emptyList(), mapOf("other.apk" to arm64)))
    }

    @Test fun acceptsOnlyRecentSuccessfulChecksAndRejectsFutureTimestamps() {
        val now = 20_000_000L
        assertTrue(Updater.isFreshSuccessfulCheck(now, now))
        assertTrue(Updater.isFreshSuccessfulCheck(now, now - 3 * 3600_000L + 1))
        assertFalse(Updater.isFreshSuccessfulCheck(now, now - 3 * 3600_000L))
        assertFalse(Updater.isFreshSuccessfulCheck(now, 0L))
        assertFalse(Updater.isFreshSuccessfulCheck(now, now + 1))
    }
}
