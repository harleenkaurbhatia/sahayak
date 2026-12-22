package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneHealthTest {
    @Test fun `one reading the phone refuses does not lose the others`() = assertEquals(
        "Battery: 80%\nNetwork: unknown (SecurityException)\nSound: 5/7",
        PhoneHealth.report("Battery" to { "80%" }, "Network" to { throw SecurityException("no") }, "Sound" to { "5/7" }))

    @Test fun `app names match exactly before loosely`() {
        val apps = listOf("Google Pay", "Pay", "PhonePe")
        assertEquals("Pay", PhoneHealth.bestMatch("pay", apps) { it })
        assertEquals("PhonePe", PhoneHealth.bestMatch("phone", apps) { it })
        assertNull(PhoneHealth.bestMatch("", apps) { it })
    }
}
