package com.sahayak.app

import kotlinx.coroutines.delay

/**
 * Knows when the screen has reacted to an action and gone quiet, from accessibility events, so the agent
 * neither looks too early nor sleeps for a fixed time after every tap.
 */
class ScreenWatch(private val now: () -> Long) {
    @Volatile private var markedAt = 0L
    @Volatile private var lastEvent = -1L

    /** Call just before acting. */
    fun mark() { markedAt = now(); lastEvent = -1L }

    fun onEvent() { lastEvent = now() }

    /** Waits for the reaction to finish. False when nothing on the screen moved at all. */
    suspend fun awaitSettled(): Boolean {
        val giveUp = now() + CAP_MS
        while (now() < giveUp) {
            val last = lastEvent
            if (last < 0) { if (now() - markedAt >= REACT_MS) return false }
            else if (now() - last >= QUIET_MS) return true
            delay(POLL_MS)
        }
        return lastEvent >= 0
    }

    private companion object {
        const val REACT_MS = 1200L // no reaction by then: the tap probably missed
        const val QUIET_MS = 300L
        const val CAP_MS = 2500L   // videos and spinners never go quiet
        const val POLL_MS = 40L
    }
}
