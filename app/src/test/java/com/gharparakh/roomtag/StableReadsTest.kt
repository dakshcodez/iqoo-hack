package com.gharparakh.roomtag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StableReadsTest {
    private val a = "gharparakh:v1:b1204:BR2"
    private val b = "gharparakh:v1:b1204:KIT"

    @Test fun oneReadIsNotEnough() {
        assertFalse(StableReads().offer(a, 0))
    }

    @Test fun twoAgreeingReadsFireOnce() {
        val r = StableReads()
        assertFalse(r.offer(a, 0))
        assertTrue(r.offer(a, 66))
        // Holding the code in view does not fire again.
        assertFalse(r.offer(a, 133))
        assertFalse(r.offer(a, 200))
    }

    @Test fun aStrayReadOfAnotherCodeNeverFires() {
        val r = StableReads()
        val fired = listOf(a, b, a, b, a).mapIndexed { i, p -> r.offer(p, i * 66L) }
        assertEquals(listOf(false, false, false, false, false), fired)
    }

    @Test fun aDifferentCodeRestartsTheRun() {
        val r = StableReads()
        r.offer(a, 0)
        assertFalse(r.offer(b, 66))
        assertTrue(r.offer(b, 133))
    }

    @Test fun aLongPauseRestartsTheRun() {
        val r = StableReads(maxGapMs = 1_000)
        r.offer(a, 0)
        assertFalse(r.offer(a, 1_500))
        assertTrue(r.offer(a, 1_600))
    }

    @Test fun slowDecodesUpToTwoSecondsApartStillCount() {
        val r = StableReads()
        assertFalse(r.offer(a, 0))
        assertTrue(r.offer(a, 1_800))
    }

    @Test fun theSameCodeFiresAgainAfterTheRunIsBroken() {
        val r = StableReads()
        r.offer(a, 0)
        assertTrue(r.offer(a, 66))
        r.offer(b, 133)
        r.offer(a, 200)
        assertTrue(r.offer(a, 266))
    }
}
