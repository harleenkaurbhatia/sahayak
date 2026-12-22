package com.sahayak.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenWatchTest {
    private fun TestScope.watch() = ScreenWatch { currentTime }

    @Test fun `quick change settles well before the old fixed 1200 ms`() = runTest {
        val w = watch(); w.mark()
        launch { delay(80); w.onEvent() }
        assertTrue(w.awaitSettled())
        assertTrue("took $currentTime", currentTime in 300..600)
    }

    @Test fun `waits while the screen keeps moving`() = runTest {
        val w = watch(); w.mark()
        launch { repeat(6) { delay(200); w.onEvent() } }
        assertTrue(w.awaitSettled())
        assertTrue("took $currentTime", currentTime >= 1500)
    }

    @Test fun `an endless animation does not hang us`() = runTest {
        val w = watch(); w.mark()
        val noise = launch { while (true) { delay(100); w.onEvent() } }
        assertTrue(w.awaitSettled()); noise.cancel()
        assertTrue("took $currentTime", currentTime <= 3000)
    }

    @Test fun `reports when nothing reacted`() = runTest {
        val w = watch(); w.onEvent(); delay(50); w.mark()
        assertFalse(w.awaitSettled())
        assertTrue("took $currentTime", currentTime <= 1300)
    }

    @Test fun `a change that came before we started waiting still counts`() = runTest {
        val w = watch(); w.mark(); delay(10); w.onEvent(); delay(5000)
        val start = currentTime
        assertTrue(w.awaitSettled())
        assertTrue(currentTime - start < 100)
    }
}
