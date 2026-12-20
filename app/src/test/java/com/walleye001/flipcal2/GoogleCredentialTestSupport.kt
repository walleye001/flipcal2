package com.walleye001.flipcal2

import org.junit.After
import org.junit.Before

open class GoogleCredentialTestSupport {
    private lateinit var previousFactory: () -> CredentialCipher

    @Before
    fun prepareGoogleCredentialCipher() {
        previousFactory = GoogleCredentialStore.cipherFactory
        val cipher = ICloudCredentialStoreTest.TestCipher()
        GoogleCredentialStore.cipherFactory = { cipher }
    }

    @After
    fun restoreGoogleCredentialCipher() {
        GoogleCredentialStore.cipherFactory = previousFactory
    }
}
