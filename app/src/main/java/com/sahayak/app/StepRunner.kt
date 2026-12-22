package com.sahayak.app

import org.json.JSONObject

/** What an element is, apart from its number, so it can be found again after the screen changes. */
data class Sig(val kind: String, val viewId: String, val text: String)

interface ScreenView {
    /** Read the screen again; ids are renumbered. */
    fun refresh()
    fun signatures(): Map<Int, Sig>
}

/**
 * Runs the actions of one model reply in order. The model chose them all from one look at the screen, so after
 * each action that may have changed it, the next target is found again; if that isn't certain, the rest of the
 * reply is skipped and the model gets a fresh look instead.
 */
class StepRunner(private val view: ScreenView, private val watch: ScreenWatch, private val run: suspend (String, JSONObject) -> String) {

    private var planned: Map<Int, Sig> = emptyMap()
    private var moved = false   // something ran since the last look at the screen
    private var pressed = false // the last action should have had a visible effect
    private var stopped = false
    private var blocked = false // stopped by a locked button: asking the parent is exactly what should come next

    /** Call right after the screen was read for the model. */
    fun begin() { planned = view.signatures(); moved = false; pressed = false; stopped = false; blocked = false }

    suspend fun act(name: String, input: JSONObject): String {
        if (stopped && !(blocked && name == "ask_user")) return SKIPPED
        var args = input
        if (moved && name !in SPOKEN) {
            watch.awaitSettled()
            if (input.has("element_id") || name == "tap_at") view.refresh()
            if (input.has("element_id")) {
                val id = findAgain(input.getInt("element_id")) ?: return stop()
                args = JSONObject(input.toString()).put("element_id", id)
            } else if (name == "tap_at" && view.signatures() != planned) return stop()
        }
        val acts = name in ACTS
        if (acts) watch.mark()
        val result = run(name, args)
        if (acts) { moved = true; pressed = pressed || name in PRESSES }
        if (name in ENDS_REPLY || FAILED.any(result::startsWith)) stopped = true
        blocked = result.startsWith("Blocked")
        return result
    }

    /** Null when "finish" may be believed: nothing was pressed or refused since the model last saw the screen. */
    fun refuseFinish(): String? {
        if (!stopped && !pressed) return null
        stopped = true
        return "Not finished yet: look at the new screen and make sure it really worked, then finish."
    }

    /** Waits for the screen after the reply. Returns a hint for the model when the last press changed nothing. */
    suspend fun end(): String? {
        if (!moved) return null
        val reacted = watch.awaitSettled()
        return if (reacted || !pressed) null
            else "Nothing on the screen changed after your last action. It may have missed: check the target or try another way."
    }

    private fun stop(): String { stopped = true; return SKIPPED }

    private fun findAgain(id: Int): Int? {
        val now = view.signatures()
        if (now == planned) return id
        val wanted = planned[id] ?: return null
        val unique = planned.values.count { it == wanted } == 1
        return if (unique) now.entries.singleOrNull { it.value == wanted }?.key else null // twins on a changed list: never guess
    }

    private companion object {
        const val SKIPPED = "Skipped: the screen changed or an earlier action needs your attention. Decide again from the new screen."
        val SPOKEN = setOf("say", "phone_status", "wait")
        val PRESSES = setOf("tap", "tap_at", "long_press", "scroll", "press", "open_app", "open_settings", "app_info")
        val ACTS = PRESSES + "type_text"
        val ENDS_REPLY = setOf("ask_user", "phone_status")
        val FAILED = listOf("Error", "Blocked", "Refused", "No app", "Tap failed", "Typing failed", "Could not")
    }
}
