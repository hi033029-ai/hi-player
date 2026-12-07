package com.example.player

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrColorInfoCompletionTest {
    private fun video(info: ColorInfo?) = Format.Builder().setSampleMimeType("video/hevc").setColorInfo(info).build()

    @Test fun pqWithoutRangeOrPrimariesStaysHdrForGrading() {
        val format = video(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build())
        val completed = completeHdrColorInfo(format).colorInfo!!
        assertTrue(completed.isDataSpaceValid)
        assertEquals(C.COLOR_TRANSFER_ST2084, completed.colorTransfer)
        assertEquals(C.COLOR_SPACE_BT2020, completed.colorSpace)
        assertEquals(C.COLOR_RANGE_LIMITED, completed.colorRange)
    }

    @Test fun signalledValuesAreKept() {
        val format = video(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_HLG)
            .setColorRange(C.COLOR_RANGE_FULL).build())
        val completed = completeHdrColorInfo(format).colorInfo!!
        assertEquals(C.COLOR_RANGE_FULL, completed.colorRange)
        assertEquals(C.COLOR_SPACE_BT2020, completed.colorSpace)
    }

    @Test fun sdrCompleteAndMissingMetadataAreUntouched() {
        val sdr = video(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_SDR).build())
        assertSame(sdr, completeHdrColorInfo(sdr))
        val none = video(null)
        assertSame(none, completeHdrColorInfo(none))
        val complete = video(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084)
            .setColorSpace(C.COLOR_SPACE_BT2020).setColorRange(C.COLOR_RANGE_LIMITED).build())
        assertSame(complete, completeHdrColorInfo(complete))
    }
}
