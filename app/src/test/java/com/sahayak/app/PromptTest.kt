package com.sahayak.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTest {
    @Test fun `Hindi is written in Hindi script so the voice reads it in Hindi`() {
        val p = systemPrompt("Hindi", "")
        assertTrue(p.contains("Devanagari"))
        assertTrue(p.contains("English words in English letters"))
    }

    @Test fun `English speakers get no script rule`() = assertFalse(systemPrompt("English", "").contains("Devanagari"))
}
