package com.yet1other.bit.ui.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QrScannerTest {
    @Test
    fun aTextNoCodeOfOursCanBeIsDropped() {
        assertEquals("BM1:1", "BM1:1".asScanned())
        assertEquals(LONGEST_QR_TEXT, "A".repeat(LONGEST_QR_TEXT).asScanned()?.length)
        assertNull("A".repeat(LONGEST_QR_TEXT + 1).asScanned())
        assertNull("".asScanned())
        assertNull(null.asScanned())
    }
}
