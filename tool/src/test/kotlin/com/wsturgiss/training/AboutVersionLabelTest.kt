package com.wsturgiss.training

import kotlin.test.assertEquals
import kotlin.test.Test

class AboutVersionLabelTest {
    @Test
    fun showsVersionName() {
        assertEquals("Version 0.3.1", aboutVersionLabel("0.3.1"))
    }

    @Test
    fun missingVersionNameShowsUnknown() {
        assertEquals("Version unknown", aboutVersionLabel(null))
        assertEquals("Version unknown", aboutVersionLabel(" "))
    }
}
