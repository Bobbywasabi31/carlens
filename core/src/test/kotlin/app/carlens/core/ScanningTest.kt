package app.carlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanningTest {
    private fun sig(vararg v: Int) = Signature(v.size, 1, v)

    @Test
    fun noEarlierSignatureCountsAsEverythingChanged() {
        assertEquals(1f, ChangeDetector.diff(null, sig(1, 2, 3)), 0f)
        assertEquals(1f, ChangeDetector.diff(sig(1, 2), sig(1, 2, 3)), 0f)
    }

    @Test
    fun identicalFramesHaveNoChange() {
        assertEquals(0f, ChangeDetector.diff(sig(10, 20, 30, 40), sig(10, 20, 30, 40)), 0f)
    }

    @Test
    fun smallBrightnessDriftIsIgnored() {
        assertEquals(0f, ChangeDetector.diff(sig(100, 100), sig(110, 90)), 0f)
    }

    @Test
    fun halfTheCellsChanging() {
        assertEquals(0.5f, ChangeDetector.diff(sig(0, 0, 0, 0), sig(200, 200, 0, 0)), 0.0001f)
    }

    @Test
    fun ignoredCellsDoNotCount() {
        val a = sig(0, 0, 0, 0)
        val b = sig(200, 200, 0, 0)
        assertEquals(0f, ChangeDetector.diff(a, b, booleanArrayOf(true, true, false, false)), 0f)
        assertEquals(0f, ChangeDetector.diff(a, b, booleanArrayOf(true, true, true, true)), 0f)
    }

    @Test
    fun maskCoversCellsInsideBoxes() {
        val m = Mask.fromBoxes(listOf(Box(0f, 0f, 0.5f, 0.5f)), 4, 4)
        // top-left 2x2 cells have centres 0.125 and 0.375, both inside the box
        assertTrue(m[0] && m[1] && m[4] && m[5])
        assertFalse(m[2] || m[3] || m[8] || m[15])
    }

    @Test
    fun lumaOfWhiteAndBlack() {
        assertEquals(255, Luma.of(255, 255, 255))
        assertEquals(0, Luma.of(0, 0, 0))
    }

    private val policy = ScanPolicy(minIntervalMs = 3_000, maxCalls = 10)

    private fun decide(
        now: Long = 10_000, last: Long? = 5_000, busy: Boolean = false,
        changed: Float = 0.5f, calls: Int = 1, backoff: Long = 0,
    ) = policy.decide(now, last, busy, changed, calls, backoff)

    @Test
    fun firstFrameScansImmediately() {
        assertEquals(Decision.SCAN, decide(last = null, changed = 1f, calls = 0))
    }

    @Test
    fun scansWhenChangedAndEnoughTimeHasPassed() {
        assertEquals(Decision.SCAN, decide())
    }

    @Test
    fun waitsWhenNothingChanged() {
        assertEquals(Decision.WAIT, decide(changed = 0.01f))
    }

    @Test
    fun waitsForTheMinimumGap() {
        assertEquals(Decision.WAIT, decide(now = 7_000, last = 5_000))
    }

    @Test
    fun waitsWhileACallIsInFlight() {
        assertEquals(Decision.WAIT, decide(busy = true))
    }

    @Test
    fun waitsDuringBackoff() {
        assertEquals(Decision.WAIT, decide(now = 10_000, backoff = 12_000))
        assertEquals(Decision.SCAN, decide(now = 12_000, backoff = 12_000))
    }

    @Test
    fun stopsAtTheCap() {
        assertEquals(Decision.CAP_REACHED, decide(calls = 10))
        assertEquals(Decision.CAP_REACHED, decide(calls = 10, busy = true))
    }

    @Test
    fun tagsGoStaleWhenTheSceneMovesALot() {
        assertFalse(policy.tagsStale(0.1f))
        assertTrue(policy.tagsStale(0.5f))
    }

    @Test
    fun backoffGrowsThenLevelsOff() {
        assertEquals(0L, ScanPolicy.backoffMs(0))
        assertEquals(4_000L, ScanPolicy.backoffMs(1))
        assertEquals(8_000L, ScanPolicy.backoffMs(2))
        assertEquals(16_000L, ScanPolicy.backoffMs(3))
        assertEquals(30_000L, ScanPolicy.backoffMs(4))
        assertEquals(30_000L, ScanPolicy.backoffMs(40))
    }
}
