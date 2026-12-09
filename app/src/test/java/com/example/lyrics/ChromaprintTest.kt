package com.example.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class ChromaprintTest {
    private fun header(vararg bytes: Int) = Chromaprint.base64Url(ByteArray(bytes.size) { bytes[it].toByte() })

    // Chromaprint's own FingerprintCompressor test vectors (algorithm 0).
    @Test fun compressesLikeChromaprint() {
        assertEquals(header(0, 0, 0, 1, 1), Chromaprint.encode(intArrayOf(1), 0))
        assertEquals(header(0, 0, 0, 1, 73, 0), Chromaprint.encode(intArrayOf(7), 0))
        assertEquals(header(0, 0, 0, 1, 7, 0), Chromaprint.encode(intArrayOf(1 shl 6), 0))
        assertEquals(header(0, 0, 0, 1, 7, 2), Chromaprint.encode(intArrayOf(1 shl 8), 0))
        assertEquals(header(0, 0, 0, 2, 65, 0), Chromaprint.encode(intArrayOf(1, 0), 0))
        assertEquals(header(0, 0, 0, 2, 1, 0), Chromaprint.encode(intArrayOf(1, 1), 0))
    }

    @Test fun base64IsUrlSafeWithoutPadding() {
        assertEquals("-_8", Chromaprint.base64Url(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
        assertEquals("AQID", Chromaprint.base64Url(byteArrayOf(1, 2, 3)))
    }

    /**
     * 30 s of two stepping tones at 11025 Hz. The expected values come from
     * fpcalc 1.5.1 (Chromaprint's reference tool) run on the same samples.
     */
    @Test fun matchesFpcalcOnTheSameSamples() {
        val rate = Chromaprint.SAMPLE_RATE
        val samples = ShortArray(rate * 30) { n ->
            val t = n.toDouble() / rate
            val s = 8000 * sin(2 * PI * (220 + 110 * floor(t % 8)) * t) +
                6000 * sin(2 * PI * 440 * 2.0.pow(floor((2 * t) % 12) / 12) * t)
            s.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        val raw = Chromaprint.raw(samples)
        assertEquals(expectedRaw.size, raw.size)
        val differentBits = raw.indices.sumOf { Integer.bitCount(raw[it] xor expectedRaw[it]) }
        // Floating-point order can flip the odd bit; AcoustID tolerates far more than this.
        assertTrue("$differentBits bits differ", differentBits <= raw.size * 32 / 100)
        if (differentBits == 0) assertEquals(expectedEncoded, Chromaprint.encode(raw))
    }

    @Test fun resamplingKeepsTheFingerprint() {
        val rate = 44100
        val source = FloatArray(rate * 30) { n ->
            val t = n.toDouble() / rate
            (8000 * sin(2 * PI * (220 + 110 * floor(t % 8)) * t) +
                6000 * sin(2 * PI * 440 * 2.0.pow(floor((2 * t) % 12) / 12) * t)).toFloat()
        }
        val raw = Chromaprint.raw(Chromaprint.resample(source, source.size, rate))
        val n = minOf(raw.size, expectedRaw.size)
        val differentBits = (0 until n).sumOf { Integer.bitCount(raw[it] xor expectedRaw[it]) }
        assertTrue("$differentBits bits differ", differentBits <= n * 32 * 5 / 100)
    }

    private val expectedRaw = intArrayOf(
        553887782, 1627584550, 1627531302, 1628580134, 1697786150, 1701194534, 1706507062, 1840593462, 1839020566, 1837971988,
        1837644356, 2106071620, 2106116676, 1569229380, 2043185780, 2034866788, 1795791716, 722049124, 705276007, 705276006,
        706455654, 707438678, 707442806, 707442802, 673905778, 673846370, 673846371, 673842529, 678037361, 753602129,
        820710995, 816717379, 816790083, 279919171, 279788099, 61618883, 44841667, 44841667, 49118099, 40762771,
        40760755, 39711155, 38597027, 38598051, 306509219, 910228899, 641792423, 927070583, 893511990, 356641078,
        490858806, 222423350, 222423350, 230795574, 226605366, 226605366, 1434564918, 1971427639, 1703000372, -511591564,
        -511337612, -507147404, -515274396, -519468700, -519333532, -485844892, 1645140071, 1645090918, 1645099110, 1646147686,
        1647196246, 577648722, 602815810, 615462722, 616511042, 613364290, 747123266, 1015559746, 478690883, 478805571,
        411679299, 982104643, 717863747, 709405011, 710453479, 708356327, 707307695, 774421677, 774419625, 774418601,
        606785709, 607785121, 605684897, 609881505, 609946273, 550963955, 814819922, 817048082, 280111618, 279063042,
        27339266, 44313090, 44317186, 44423954, 45988146, 110999858, 1183693168, 1183365600, 1183366112, 1183615712,
        1455721184, 1589676644, 2135005796, 1057069924, 788633701, 771860582, 771860582, 772008054, 637691990, 637696114,
        637697138, 604173394, 549623634, 545428035, 545428035, 545489475, 545359427, 541953603, 537762115, 554547523,
        571406419, 571357283, 571357539, 572406247, 578632679, 581713839, 581710511, 582759083, 580661915, 596390539,
        629945994, 629686158, 629701519, 768129439, 768195030, 768190774, 701081910, 693741878, 693741878, 695838774,
        694790198, 690599990, 690591798, 1765513270, 1746573349, 1746589792, 1746540640, 1752828000, 1751780192, 1693125232,
        1894451824, 1890261616, 816519760, 816716355, 820910658, 309082434, 304887874, 305084482, 305019090, 305020146,
        310261234, 311375602, 327955171, 344733411, 344209123, 75513555, 75578947, 92355139, 109132355, 113474371,
        104982851, 104917479, 104917479, 373336495, 641777071, 574666155, 574665131, 591434155, 591499691, 557942187,
        557944239, 553748655, 553748671, 553891958, 553887782, 1627580454, 1628580134, 1630677286, 1698048294, 1709587238,
        1705450294, 1841117750, 1837971990, 1837709844, 2106079812, 2106071620, 2106116676, 1569229380, 2043185780, 2034866788,
        1795791716, 1795790949, 705276006, 705276006, 708552822, 707438678, 707442802, 707459186, 673873010, 673846370,
        673846371,
    )
    private val expectedEncoded =
        "AQAA3cosJS8uHVfw48UvoScV_Icv6Kgu_LiCH8059Dz-Dc-RPEfwoTkDH8N59EoQ6ER7eOsHPUFPEd9wHP8zHKhkGU8PG3_QE8eP" +
        "_8N-VPmJ2MdxHPjxA4-QH8mP78WLH-1DHC_-Izl95MFxNA_2o9SDq1aCH3_w5PiRH09wHid-ox2PKcrxgDt0HTuOPbuwPMV1fMcT" +
        "Q9PDIZUZGj_RH8dz4nJwlE0Ck2nwQv3RXTjOFJ-x_jif4j_yHMlzoB_8HNtx2Dwe5hlC6sCJH38WPNHxo7TyoHlwrMcfBhxNBVew" +
        "ozl6In8w78iJtnmR7XBSHB_w4_hxfEeyd4h4PPiD5yj_BRd--Eh2IcdDWsSPB93h4rvwnEkQ2jn-BEfjH93x48G94puMTQe4H9eD" +
        "_Th-HNex4zqKbGmIyriOO8Xx47uCfsZL5fADHdWP4wp-NOfQ8_g35EHy3EC_wCe243iPXkEAwBwjyhsiCDEOGwcZhFQA4ghHyCKA" +
        "EAAMkIHcFUSQI5BRSBMFhLBEMLdaJMyoJhUE1DFDQCOCMOAch1owQxQylCCLLETKFAeUd8QRhARChCCiAFKMU0CZd4YYohFhgDgh" +
        "MELGIIAMEYohoAAxDgFCmAHESmkgMMCgThhnxlmjBGSEIAFQM2R5QhwlhBAAkNPAEORIMUQ4JAlEDlHECFHQEY-FEYQASI1yDEIq" +
        "AHECIYYARAYA"
}
