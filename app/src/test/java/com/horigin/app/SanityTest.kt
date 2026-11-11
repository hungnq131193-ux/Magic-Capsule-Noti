package com.horigin.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SanityTest {
    @Test
    fun applicationIdIsStable() {
        assertEquals("com.horigin.app", HOriginApp::class.java.packageName)
    }
}
