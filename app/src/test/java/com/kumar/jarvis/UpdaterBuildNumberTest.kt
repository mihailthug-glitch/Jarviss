package com.kumar.jarvis

import org.junit.Assert.assertEquals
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
}
