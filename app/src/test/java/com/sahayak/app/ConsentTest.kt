package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ConsentTest {
    private fun yes(vararg answers: String) = answers.forEach { assertEquals(it, true, isYes(it)) }
    private fun notYes(vararg answers: String?) = answers.forEach { assertEquals(it, false, isYes(it)) }

    @Test fun `plain yes in every language`() = yes(
        "haan", "Haan ji", "haanji", "ok", "theek hai", "haan kar do", "yes please", "kar do na", "bhej do",
        "हाँ", "हां जी", "ठीक है", "कर दो", "भेज दो", "कर दीजिए", "ਹਾਂ ਜੀ", "ਠੀਕ ਹੈ", "ਕਰ ਦਿਓ")

    @Test fun `any no beats yes words`() = notYes(
        "mat karo", "nahi, mat karo", "theek nahi hai", "not ok", "no", "don't send", "haan nahi nahi", "abhi rehne do, theek hai",
        "मत करो", "ठीक नहीं है", "नहीं", "ਨਹੀਂ", "ਨਾ ਕਰੋ", "ruko", "cancel karo")

    @Test fun `questions and conditions are not a yes`() = notYes(
        "theek hai kya?", "kitne ka hai", "haan lekin time badal do", "ok but change the name", "क्या ठीक है", "pehle batao")

    @Test fun `silence and look-alikes are not a yes`() = notYes(null, "", "   ", "Lokesh", "hanuman")

    @Test fun `commit needs a yes to a question about committing`() {
        val g = ConsentGate()
        assertNotNull(g.check("Send"))
        g.onAnswer("Kya main aage dekhun?", "haan")
        assertNotNull("yes to an unrelated question", g.check("Send"))
        g.onAnswer("Beti ko \"Theek hoon\" bhej doon?", "haan")
        assertNull(g.check("Send"))
        assertNotNull("a yes works once", g.check("Send"))
    }

    @Test fun `questions may be in Devanagari or Gurmukhi`() {
        for (q in listOf("फ़ॉर्म जमा कर दूँ?", "यह मैसेज भेज दूँ?", "मिनी कैब बुक कर दूँ?", "ਕੀ ਮੈਂ ਇਹ ਭੇਜ ਦਿਆਂ?")) {
            val g = ConsentGate(); g.onAnswer(q, "हाँ")
            assertNull(q, g.check("Submit"))
        }
    }

    @Test fun `amount on the button must have been read out`() {
        val g = ConsentGate()
        g.onAnswer("Mini cab ₹182 mein book kar doon?", "haan")
        assertNotNull("price changed after the question", g.check("Book Mini ₹210"))
        g.onAnswer("Bijli ka bill 1,820 rupaye pay kar doon?", "haan")
        assertNull(g.check("Pay ₹1820"))
        g.onAnswer("१८२ रुपये में बुक कर दूँ?", "हाँ")
        assertNull(g.check("Book Mini ₹182.00"))
    }

    @Test fun `prices on things you only look at are free to tap`() {
        val g = ConsentGate()
        assertNull(g.check("Mini ₹182"))
        assertNull(g.check("Amul Paneer 200 g ₹85"))
        assertNull(g.check("Facebook"))
        assertNotNull(g.check("₹500"))
        assertNotNull(g.check("Confirm"))
        assertNotNull(g.check("भेजें"))
        assertNotNull(g.check("ਭੇਜੋ"))
    }

    @Test fun `swipe to pay goes through the same gate`() {
        val g = ConsentGate()
        assertNull(g.checkSwipe(listOf("Photos", "Swipe to see more")))
        assertNotNull(g.checkSwipe(listOf("Total", "Slide to book ride")))
        g.onAnswer("Ride book kar doon?", "haan")
        assertNull(g.checkSwipe(listOf("Slide to book ride")))
    }

    @Test fun `a later unclear answer cancels an earlier yes`() {
        val g = ConsentGate()
        g.onAnswer("Bhej doon?", "haan")
        g.onAnswer("Sach mein bhej doon?", null)
        assertNotNull(g.check("Send"))
    }
}
