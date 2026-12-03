package com.example.player

import org.junit.Assert.*
import org.junit.Test

class StreamLabelsTest {
    // Android dataspaces: BT.2020 PQ (limited), BT.709 SDR (limited), BT.2020 SDR (limited).
    private val pq = 0x11C60000
    private val sdr709 = 0x10C10000
    private val sdr2020 = 0x10C60000

    @Test fun sdrLabelsMixedWithHdrLabelsKeepEveryLaterFrameSdr() {
        val labels = StreamLabels()
        assertFalse(labels.note(pq))
        assertFalse(labels.sdr(pq))
        assertTrue(labels.note(sdr709))
        // The flicker: frames labelled HDR again must stay on the SDR decode.
        assertFalse(labels.note(pq))
        assertTrue(labels.sdr(pq))
        assertTrue(labels.sdr(0))
        assertEquals(sdr709, labels.labelFor(pq))
        assertFalse(FrameDataSpace.isBt2020(labels.labelFor(pq)))
    }

    @Test fun missingLabelsCountAsMixedToo() {
        val labels = StreamLabels()
        assertFalse(labels.note(0))
        assertTrue(labels.note(sdr2020))
        assertTrue(labels.sdr(0))
        assertTrue(FrameDataSpace.isBt2020(labels.labelFor(0)))
    }

    @Test fun sdrLabelsThatOnlyOpenAStreamDecideNothingBeyondTheirFrames() {
        val labels = StreamLabels()
        repeat(3) { assertFalse(labels.note(sdr709)) }
        assertTrue(labels.sdr(sdr709))
        repeat(50) { assertFalse(labels.note(pq)) }
        assertFalse(labels.sdr(pq))
        assertEquals(0, labels.labelFor(pq))
        assertEquals(0, labels.sdrLabel)
    }

    @Test fun steadySdrLabelsDecideTheStreamAfterAWhile() {
        val labels = StreamLabels()
        repeat(29) { assertFalse(labels.note(sdr709)) }
        assertTrue(labels.note(sdr709))
        assertEquals(sdr709, labels.sdrLabel)
        assertTrue(labels.sdr(pq))
    }

    @Test fun unlabelledOrHdrFramesNeverDecideAndResetStartsOver() {
        val labels = StreamLabels()
        repeat(100) { assertFalse(labels.note(if (it % 2 == 0) 0 else pq)) }
        assertFalse(labels.sdr(pq))
        assertFalse(labels.sdr(0))
        assertTrue(labels.note(sdr709))
        labels.reset()
        assertEquals(0, labels.sdrLabel)
        assertFalse(labels.sdr(pq))
        assertFalse(labels.note(sdr709))
    }
}
