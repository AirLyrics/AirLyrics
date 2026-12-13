package com.andsi.airlyrics.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SixSevenTest {
    @Test fun quickWordsMakeASmallerGestureAndRestBeforeTheNextBeat() {
        val quick = SixSeven(SixSeven.Beat(0, 100), null)
        val regular = SixSeven(SixSeven.Beat(0, 450), null)
        val quickPeak = (0L..100L).maxOf(quick::swing)
        assertTrue(quickPeak > 0f)
        assertTrue(quickPeak < (0L..450L).maxOf(regular::swing))
        assertEquals(0f, quick.swing(100))
    }

    @Test fun pairedWordsReboundAcrossRestAndSettleWithDecreasingTravel() {
        val beat = SixSeven.Beat(500, 1000)
        val current = SixSeven(beat, null)
        val previous = SixSeven(SixSeven.Beat(0, 500), beat)
        val peak = current.swing(620)
        val rebound = current.swing(740)
        val returnSwing = current.swing(860)
        assertTrue("The current word should cross below its resting position", rebound < 0f)
        assertTrue("It should rise once more", returnSwing > 0f)
        assertTrue(peak > -rebound)
        assertTrue(-rebound > returnSwing)
        assertTrue(previous.swing(740) > 0f)
        assertTrue(previous.swing(860) < 0f)
        val lastDip = current.swing(940)
        assertTrue("The pair should visibly trade places a second time", lastDip < -.20f)
        assertTrue(previous.swing(940) > .20f)
        assertTrue(returnSwing > -lastDip)
        for (word in listOf(current, previous)) {
            assertTrue("The pair should settle before handoff", kotlin.math.abs(word.swing(995)) < .01f)
            assertEquals(0f, word.swing(1000))
        }
    }

    @Test fun previewLengthBeatHasTwoDistinctUpAndDownSwings() {
        val word = SixSeven(SixSeven.Beat(0, 450), null)
        assertTrue(word.swing(100) > .9f)
        assertTrue(word.swing(200) < -.5f)
        assertTrue(word.swing(300) > .3f)
        assertTrue(word.swing(400) < -.2f)
        assertEquals(0f, word.swing(450))
    }

    @Test fun heldNoteRepeatsOnceMoreSoftlyWhileThePreviousWordCountersIt() {
        val held = SixSeven.Beat(500, 2500)
        val current = SixSeven(held, null)
        val previous = SixSeven(SixSeven.Beat(0, 500), held)
        val first = current.swing(620)
        val repeat = current.swing(1120)
        assertTrue(repeat > 0f)
        assertTrue(repeat < first)
        assertTrue(previous.swing(620) < 0f)
        assertTrue(previous.swing(1120) < 0f)
        assertEquals(0f, current.swing(2000))
        assertEquals(0f, previous.swing(2000))
    }
}
