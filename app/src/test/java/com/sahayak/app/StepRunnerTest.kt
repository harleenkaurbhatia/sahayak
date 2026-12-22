package com.sahayak.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StepRunnerTest {
    private val name = Sig("EditText", "n", "")
    private val city = Sig("EditText", "c", "")
    private val next = Sig("Button", "", "Next")

    /** A phone whose screen after each action is scripted: [screens] lists what a refresh shows next. */
    private inner class Phone(scope: TestScope, first: List<Sig>, vararg later: List<Sig>, var reacts: Boolean = true) : ScreenView {
        private val screens = ArrayDeque(later.toList())
        private var now = first
        val done = mutableListOf<String>()
        var reply = "ok"
        val watch = ScreenWatch { scope.currentTime }
        override fun refresh() { screens.removeFirstOrNull()?.let { now = it } }
        override fun signatures() = now.withIndex().associate { (i, s) -> i + 1 to s }
        val runner = StepRunner(this, watch) { tool, input ->
            val id = input.optInt("element_id")
            done += tool + (if (id > 0) ":" + now[id - 1].let { it.viewId.ifEmpty { it.text } } else "")
            if (reacts) watch.onEvent()
            reply
        }.also { it.begin() }
    }
    private fun el(id: Int) = JSONObject().put("element_id", id)

    @Test fun `fills several fields and taps next from one reply`() = runTest {
        val screen = listOf(name, city, next)
        val p = Phone(this, screen)
        p.runner.act("type_text", el(1)); p.runner.act("type_text", el(2)); p.runner.act("tap", el(3))
        assertEquals(listOf("type_text:n", "type_text:c", "tap:Next"), p.done)
    }

    @Test fun `follows an element that got a new number`() = runTest {
        val p = Phone(this, listOf(name, city), listOf(Sig("TextView", "", "Error"), name, city))
        p.runner.act("type_text", el(1)); p.runner.act("type_text", el(2))
        assertEquals(listOf("type_text:n", "type_text:c"), p.done)
    }

    @Test fun `skips the rest when the target is gone`() = runTest {
        val p = Phone(this, listOf(next, city), listOf(Sig("Button", "", "Delete account"), name))
        p.runner.act("tap", el(1))
        assertTrue(p.runner.act("tap", el(2)).startsWith("Skipped"))
        assertTrue(p.runner.act("press", JSONObject().put("key", "back")).startsWith("Skipped"))
        assertEquals(listOf("tap:Next"), p.done)
    }

    @Test fun `never guesses between identical buttons on a changed list`() = runTest {
        val del = Sig("Button", "", "Delete")
        val a = Sig("TextView", "", "Old photo"); val b = Sig("TextView", "", "Wedding photo")
        val p = Phone(this, listOf(next, a, del, b, del), listOf(next, b, del, a, del))
        p.runner.act("tap", el(1))
        assertTrue(p.runner.act("tap", el(3)).startsWith("Skipped"))
    }

    @Test fun `coordinate taps only run on the screen they were chosen for`() = runTest {
        val p = Phone(this, listOf(next, city), listOf(name))
        p.runner.act("tap", el(1))
        assertTrue(p.runner.act("tap_at", JSONObject().put("x", 5).put("y", 5)).startsWith("Skipped"))
    }

    @Test fun `stops after a question, a block or an error`() = runTest {
        for ((tool, reply) in listOf("ask_user" to "The person answered: \"haan\"", "tap" to "Blocked: x", "tap" to "Error: x", "type_text" to "Refused: x")) {
            val p = Phone(this, listOf(name, next)); p.reply = reply
            p.runner.act(tool, el(1))
            assertTrue("$tool $reply", p.runner.act("tap", el(2)).startsWith("Skipped"))
        }
    }

    @Test fun `tells the model when a tap did nothing`() = runTest {
        val p = Phone(this, listOf(next), reacts = false)
        p.runner.act("tap", el(1))
        assertNotNull(p.runner.end())
    }

    @Test fun `no hint when the screen reacted or nothing was pressed`() = runTest {
        val p = Phone(this, listOf(next)); p.runner.act("tap", el(1)); assertNull(p.runner.end())
        val q = Phone(this, listOf(next), reacts = false); q.runner.act("say", JSONObject()); assertNull(q.runner.end())
    }

    @Test fun `a new turn starts clean`() = runTest {
        val p = Phone(this, listOf(name, next)); p.reply = "Blocked: x"
        p.runner.act("tap", el(2)); p.reply = "ok"; p.runner.begin()
        assertEquals("ok", p.runner.act("tap", el(2)))
    }

    @Test fun `asking is still allowed after a blocked button`() = runTest {
        val p = Phone(this, listOf(next)); p.reply = "Blocked: ask first"
        p.runner.act("tap", el(1)); p.reply = "The person answered: \"haan\""
        assertTrue(p.runner.act("ask_user", JSONObject()).startsWith("The person"))
        assertTrue("the answer needs thinking about", p.runner.act("tap", el(1)).startsWith("Skipped"))
    }

    @Test fun `waiting does not throw away the rest of the reply`() = runTest {
        val p = Phone(this, listOf(next, name))
        p.runner.act("tap", el(1)); p.runner.act("wait", JSONObject()); p.runner.act("type_text", el(2))
        assertEquals(listOf("tap:Next", "wait", "type_text:n"), p.done)
    }

    @Test fun `cannot say done before looking at the result`() = runTest {
        val p = Phone(this, listOf(next, name))
        assertNull("nothing pressed", p.runner.refuseFinish())
        p.runner.act("tap", el(1))
        assertNotNull(p.runner.refuseFinish())
        p.runner.begin(); assertNull("looked again", p.runner.refuseFinish())
        p.reply = "Blocked: x"; p.runner.act("tap", el(1))
        assertNotNull(p.runner.refuseFinish())
    }
}
