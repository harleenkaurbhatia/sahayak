package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstantCommandsTest {
    private fun hit(tool: String, arg: Pair<String, String>, vararg said: String) =
        said.forEach { assertEquals(it, Instant(tool, mapOf(arg)), matchInstant(it)) }

    @Test fun scroll() {
        hit("scroll", "direction" to "down", "neeche karo", "Thoda neeche karo beta", "scroll down please", "नीचे करो", "ਹੇਠਾਂ ਕਰੋ")
        hit("scroll", "direction" to "up", "upar karo", "ऊपर करो", "scroll up")
    }
    @Test fun navigation() {
        hit("press", "key" to "back", "go back", "peeche jao", "वापस जाओ")
        hit("press", "key" to "home", "home screen pe jao", "go home")
    }
    @Test fun `volume and torch`() {
        hit("volume", "change" to "up", "awaaz badhao", "Volume tez karo", "आवाज़ बढ़ाओ")
        hit("volume", "change" to "down", "awaaz kam karo", "आवाज कम कर दो")
        hit("torch", "state" to "on", "torch jalao", "टॉर्च चालू करो")
        hit("torch", "state" to "off", "torch band karo")
    }
    @Test fun `open an app`() {
        hit("open_app", "name" to "WhatsApp", "व्हाट्सएप खोलो")
        hit("open_app", "name" to "whatsapp", "WhatsApp kholo", "open WhatsApp", "zara whatsapp khol do")
        hit("open_app", "name" to "google pay", "Google Pay kholo")
    }
    @Test fun `anything more goes to the model`() {
        for (s in listOf("", "WhatsApp kholo aur beti ko message karo", "beti ka message kholo", "PDF nahi khul raha", "YouTube pe bhajan lagao",
            "open the door", "wapas paise bhejo", "awaaz nahi aa rahi", "neeche wala button dabao", "ghar jana hai", "phone band karo", "ye kholo", "camera nahi khul raha"))
            assertNull(s, matchInstant(s))
    }
}
