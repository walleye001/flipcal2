package com.walleye001.flipcal2

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun betaCannotDowngradeStableAndNumberedBetasSortNumerically() {
        fun version(value: String) = requireNotNull(ReleaseVersion.parse(value))
        assertTrue(version("v1.7-beta") < version("v1.7"))
        assertTrue(version("v1.8-beta") > version("v1.7"))
        assertTrue(version("v1.8-beta.10") > version("v1.8-beta.2"))
        assertTrue(version("v1.8") > version("v1.8-rc.1"))
        assertTrue(version("v1.9.2-beta.1") > version("v1.9.1"))
        assertTrue(version("v1.9.2-beta.2") > version("v1.9.2-beta.1"))
        assertTrue(version("v2.0.0") > version("v2.0-beta.13"))
        assertTrue(version(BuildConfig.FORK_RELEASE_TAG) > version("v2.1.0-beta.4"))
        assertNull(ReleaseVersion.parse("nightly"))
    }
}
