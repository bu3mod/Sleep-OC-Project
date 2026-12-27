package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Synthetic paper-sheet tests: render a sheet programmatically
 * (corner QRs + filled cells), optionally warp/rotate/degrade it,
 * and check the OMR decoder recovers the exact values.
 * This proves decoder mechanics only — real print+pen+photo is
 * unverified until the user tries it.
 */
class QrAndOmrTest {

    private val pxPerMm = 5.0
    private val w = (210 * pxPerMm).toInt()   // 1050
    private val h = (297 * pxPerMm).toInt()   // 1485

    private fun renderSheet(
        digits: Map<String, String>,       // field key -> digit string
        choices: Map<String, Set<Int>> = emptyMap(),
        extraFills: Map<String, Map<Int, Set<Int>>> = emptyMap(),
        layout: SheetLayout = SheetLayout.V2,
        unknownFields: Set<String> = emptySet()  // 「不明」cells filled (v2)
    ): GrayImage {
        val lum = IntArray(w * h) { 255 }
        fun setPx(x: Int, y: Int, v: Int) {
            if (x in 0 until w && y in 0 until h) lum[y * w + x] = v
        }
        fun fillRectMm(xMm: Double, yMm: Double, wMm: Double, hMm: Double, v: Int) {
            val x0 = (xMm * pxPerMm).roundToInt()
            val y0 = (yMm * pxPerMm).roundToInt()
            val x1 = ((xMm + wMm) * pxPerMm).roundToInt()
            val y1 = ((yMm + hMm) * pxPerMm).roundToInt()
            for (y in y0 until y1) for (x in x0 until x1) setPx(x, y, v)
        }
        fun borderRectMm(xMm: Double, yMm: Double, wMm: Double, hMm: Double) {
            val x0 = (xMm * pxPerMm).roundToInt()
            val y0 = (yMm * pxPerMm).roundToInt()
            val x1 = ((xMm + wMm) * pxPerMm).roundToInt()
            val y1 = ((yMm + hMm) * pxPerMm).roundToInt()
            for (x in x0..x1) { setPx(x, y0, 0); setPx(x, y1, 0) }
            for (y in y0..y1) { setPx(x0, y, 0); setPx(x1, y, 0) }
        }
        // Corner QRs
        for ((corner, center) in SheetLayout.QR_CENTERS_MM) {
            val matrix = QrCodec.encodeMatrix(
                QrPayloads.cornerPayload(corner, layout.version), 0)
                ?: error("QR encode failed")
            val sizePx = (SheetLayout.QR_SIZE_MM * pxPerMm).roundToInt()
            val x0 = (center.x * pxPerMm).roundToInt() - sizePx / 2
            val y0 = (center.y * pxPerMm).roundToInt() - sizePx / 2
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    val mx = x * matrix[0].size / sizePx
                    val my = y * matrix.size / sizePx
                    setPx(x0 + x, y0 + y, if (matrix[my][mx]) 0 else 255)
                }
            }
        }
        // Cells
        for (row in layout.rows) {
            // 「不明」cell (v2)
            layout.unknownRectMm(row)?.let { r ->
                borderRectMm(r[0], r[1], r[2], r[3])
                if (row.key in unknownFields) fillRectMm(r[0], r[1], r[2], r[3], 0)
            }
            when (row) {
                is SheetLayout.Row.Digits -> {
                    val value = digits[row.key] ?: ""
                    for (d in 0 until row.field.ndigits) {
                        for (v in 0..9) {
                            val r = layout.cellRectMm(row.yMm, d, v)
                            borderRectMm(r[0], r[1], r[2], r[3])
                        }
                        val filled = mutableSetOf<Int>()
                        if (d < value.length && value[d].isDigit()) {
                            filled += value[d] - '0'
                        }
                        filled += extraFills[row.key]?.get(d) ?: emptySet()
                        for (v in filled) {
                            val r = layout.cellRectMm(row.yMm, d, v)
                            fillRectMm(r[0], r[1], r[2], r[3], 0)
                        }
                    }
                }
                is SheetLayout.Row.Choice -> {
                    for (i in row.field.options.indices) {
                        val r = layout.choiceRectMm(row.yMm, i, row.field.options.size)
                        borderRectMm(r[0], r[1], r[2], r[3])
                        if (choices[row.key]?.contains(i) == true) {
                            fillRectMm(r[0], r[1], r[2], r[3], 0)
                        }
                    }
                }
            }
        }
        return GrayImage(w, h, lum)
    }

    private fun warp(src: GrayImage, dstCorners: List<Pt>): GrayImage {
        // dst image same size; src corners = sheet corners in px
        val srcCorners = listOf(
            Pt(0.0, 0.0), Pt(src.width.toDouble(), 0.0),
            Pt(src.width.toDouble(), src.height.toDouble()),
            Pt(0.0, src.height.toDouble())
        )
        val inv = Homography.fromCorrespondences(dstCorners, srcCorners)
            ?: error("homography failed")
        val lum = IntArray(src.width * src.height) { 255 }
        for (y in 0 until src.height) {
            for (x in 0 until src.width) {
                val p = inv.map(Pt(x.toDouble(), y.toDouble()))
                lum[y * src.width + x] = src.at(p.x.roundToInt(), p.y.roundToInt())
            }
        }
        return GrayImage(src.width, src.height, lum)
    }

    private fun rotate180(src: GrayImage): GrayImage {
        val lum = IntArray(src.width * src.height)
        for (y in 0 until src.height) {
            for (x in 0 until src.width) {
                lum[y * src.width + x] =
                    src.lum[(src.height - 1 - y) * src.width + (src.width - 1 - x)]
            }
        }
        return GrayImage(src.width, src.height, lum)
    }

    private fun degrade(src: GrayImage): GrayImage {
        val rnd = Random(42)
        val lum = IntArray(src.lum.size) { i ->
            (src.lum[i] * 0.72 + 55 + rnd.nextInt(-14, 15)).roundToInt()
                .coerceIn(0, 255)
        }
        return GrayImage(src.width, src.height, lum)
    }

    private val fullDigits = mapOf(
        "date" to "1227",
        "deviceClock" to "2305",
        "alarmTime" to "0637",
        "latestSleepDuration" to "0642",
        "bedtime" to "2340",
        "wakeTime" to "0637",
        "morningSleepDuration" to "0558",
        "snoozeCount" to "2"
    )
    private val fullChoices = mapOf(
        "alarmType" to setOf(0),
        "placement" to setOf(0, 2)
    )

    private fun assertFull(result: OmrResult?, sheetVersion: Int = 2) {
        assertNotNull("corner QRs not detected / decode failed", result)
        result!!
        assertEquals(sheetVersion, result.sheetVersion)
        assertTrue(result.fields.none { it.unknown })
        assertEquals("12/27", result.field("date")!!.formatted())
        assertEquals("23:05", result.field("deviceClock")!!.formatted())
        assertEquals("06:37", result.field("alarmTime")!!.formatted())
        assertEquals("通常", result.field("alarmType")!!.formatted())
        assertEquals("06:42", result.field("latestSleepDuration")!!.formatted())
        assertEquals("23:40", result.field("bedtime")!!.formatted())
        assertEquals("50cm以内,扇風機OFF", result.field("placement")!!.formatted())
        assertEquals("06:37", result.field("wakeTime")!!.formatted())
        assertEquals("05:58", result.field("morningSleepDuration")!!.formatted())
        assertEquals("2", result.field("snoozeCount")!!.formatted())
        val ka = result.toKnownAnswers()
        assertEquals("23:40", ka.bedtime)
        assertEquals("paper-omr", ka.source)
    }

    @Test fun omrFullSheetIdentity() {
        assertFull(SheetOmr.decode(renderSheet(fullDigits, fullChoices)))
    }

    @Test fun omrPerspectiveWarp() {
        val img = renderSheet(fullDigits, fullChoices)
        val warped = warp(
            img,
            listOf(
                Pt(90.0, 60.0), Pt(w - 40.0, 130.0),
                Pt(w - 110.0, h - 50.0), Pt(30.0, h - 140.0)
            )
        )
        assertFull(SheetOmr.decode(warped))
    }

    @Test fun omrRotated180() {
        assertFull(SheetOmr.decode(rotate180(renderSheet(fullDigits, fullChoices))))
    }

    @Test fun omrBrightnessAndNoise() {
        val img = degrade(renderSheet(fullDigits, fullChoices))
        assertFull(SheetOmr.decode(img))
    }

    @Test fun omrBlankSheetNoDigits() {
        val result = SheetOmr.decode(renderSheet(emptyMap()))
        assertNotNull(result)
        for (f in result!!.fields) {
            assertEquals("field ${f.key} should be blank", "", f.formatted())
            assertTrue(f.digits.all { it.digit == null })
        }
    }

    @Test fun omrPartialSheet() {
        val result = SheetOmr.decode(
            renderSheet(mapOf("bedtime" to "0155"))
        )
        assertNotNull(result)
        assertEquals("01:55", result!!.field("bedtime")!!.formatted())
        assertEquals("", result.field("alarmTime")!!.formatted())
    }

    @Test fun omrAmbiguousTwoFilledFlagged() {
        val result = SheetOmr.decode(
            renderSheet(
                mapOf("bedtime" to "2340"),
                extraFills = mapOf("bedtime" to mapOf(0 to setOf(7)))
            )
        )
        assertNotNull(result)
        val first = result!!.field("bedtime")!!.digits[0]
        assertTrue("two filled cells must be ambiguous", first.ambiguous)
        assertTrue(result.field("bedtime")!!.needsCheck)
    }

    @Test fun omrV1SheetStillDecodes() {
        assertFull(
            SheetOmr.decode(
                renderSheet(fullDigits, fullChoices, layout = SheetLayout.V1)
            ),
            sheetVersion = 1
        )
    }

    @Test fun omrUnknownVsBlankDistinguished() {
        val result = SheetOmr.decode(
            renderSheet(
                digits = mapOf("bedtime" to "2340", "date" to "1227"),
                choices = mapOf("alarmType" to setOf(1)),
                unknownFields = setOf(
                    "alarmTime", "latestSleepDuration", "placement", "snoozeCount"
                )
            )
        )
        assertNotNull(result)
        result!!
        assertEquals(2, result.sheetVersion)
        // explicit unknown
        assertEquals("不明", result.field("alarmTime")!!.formatted())
        assertTrue(result.field("alarmTime")!!.unknown)
        assertEquals("不明", result.field("placement")!!.formatted())
        assertEquals("不明", result.field("snoozeCount")!!.formatted())
        // blank stays blank (forgotten/unfilled), not unknown
        assertEquals("", result.field("wakeTime")!!.formatted())
        assertTrue(!result.field("wakeTime")!!.unknown)
        assertEquals("", result.field("morningSleepDuration")!!.formatted())
        // values still read
        assertEquals("23:40", result.field("bedtime")!!.formatted())
        assertEquals("スッキリ", result.field("alarmType")!!.formatted())
        val ka = result.toKnownAnswers()
        assertEquals(
            setOf("alarmTime", "latestSleepDuration", "placement", "snoozeCount"),
            ka.unknownFields.toSet()
        )
        assertEquals("", ka.alarmTime)
        assertEquals("23:40", ka.bedtime)
        assertTrue(!ka.isEmpty)
    }

    @Test fun omrDigitsPlusUnknownConflictFlagged() {
        val result = SheetOmr.decode(
            renderSheet(
                digits = mapOf("bedtime" to "2340"),
                choices = mapOf("alarmType" to setOf(0)),
                unknownFields = setOf("bedtime", "alarmType")
            )
        )
        assertNotNull(result)
        val bed = result!!.field("bedtime")!!
        assertTrue(bed.unknownConflict)
        assertTrue(bed.needsCheck)
        assertEquals("23:40＋不明", bed.formatted())
        assertTrue(result.field("alarmType")!!.unknownConflict)
        // both kept for the confirmation form to resolve
        val ka = result.toKnownAnswers()
        assertEquals("23:40", ka.bedtime)
        assertTrue("bedtime" in ka.unknownFields)
    }

    @Test fun qrPayloadRoundtripAndForeignReject() {
        val ka = KnownAnswers(
            deviceClock = "23:05", alarmTime = "6:37", alarmType = "通常",
            bedtime = "23:40", wakeTime = "6:37", sheetDate = "12/27",
            morningSleepDuration = "5:58", snoozeCount = "2",
            placement = "50cm以内", notes = "メモ",
            unknownFields = listOf("latestSleepDuration", "snoozeCount")
        )
        val text = QrPayloads.encodeKnownAnswers(ka)
        assertNotNull(text)
        val parsed = QrPayloads.parse(text!!)
        assertTrue(parsed is QrPayload.KnownAnswersPayload)
        val back = (parsed as QrPayload.KnownAnswersPayload).answers
        assertEquals("23:40", back.bedtime)
        assertEquals("通常", back.alarmType)
        assertEquals("メモ", back.notes)
        assertEquals("qr", back.source)
        assertEquals(
            listOf("latestSleepDuration", "snoozeCount"), back.unknownFields
        )

        assertTrue(QrPayloads.parse(QrPayloads.templatePayload())
            is QrPayload.SheetTemplate)
        assertEquals(
            1, (QrPayloads.parse("nemurilink-sheet:v1:BR")
                as QrPayload.Corner).sheetVersion
        )
        assertEquals(
            2, (QrPayloads.parse("nemurilink-sheet:v2:TL")
                as QrPayload.Corner).sheetVersion
        )
        assertTrue(QrPayloads.parse("https://example.com/") is QrPayload.Foreign)
        assertTrue(QrPayloads.parse("""{"t":"other","v":1}""")
            is QrPayload.Foreign)
        assertTrue(QrPayloads.parse("""{"t":"nemurilink-ka","v":99,"ka":{}}""")
            is QrPayload.Foreign)
        assertTrue(QrPayloads.parse("nemurilink-sheet:v1:XX")
            is QrPayload.Foreign)
        assertTrue(QrPayloads.parse("nemurilink-sheet:v2:XX")
            is QrPayload.Foreign)
        // too-long notes are refused for QR export
        assertNull(QrPayloads.encodeKnownAnswers(
            ka.copy(notes = "あ".repeat(2000))
        ))
    }

    @Test fun qrEncodeDecodeMatrix() {
        val payload = QrPayloads.encodeKnownAnswers(
            KnownAnswers(bedtime = "23:40", alarmTime = "6:37")
        )!!
        val matrix = QrCodec.encodeMatrix(payload, 720)!!
        val size = matrix.size
        val lum = IntArray(size * size) { i ->
            if (matrix[i / size][i % size]) 0 else 255
        }
        val decoded = QrCodec.decodeGray(GrayImage(size, size, lum))
        assertEquals(payload, decoded)
    }

    @Test fun knownAnswersV11JsonCompatibility() {
        val v11 = """{"deviceClock":"17:05","latestSleepDuration":"6:42",""" +
            """"alarmTime":"7:00","bedtime":"12/26 23:40","wakeTime":"12/27 6:50",""" +
            """"nightsStored":"3","batteryChangeDate":"2026-12-20","notes":"x",""" +
            """"enteredAtMillis":123,"timezoneId":"Asia/Tokyo"}"""
        val ka = KnownAnswers.fromJson(v11)
        assertEquals("17:05", ka.deviceClock)
        assertEquals("", ka.sheetDate)
        assertEquals("", ka.alarmType)
        assertEquals(emptyList<String>(), ka.unknownFields)
        // new JSON round-trips the paper fields
        val ka2 = KnownAnswers.fromJson(
            ka.copy(sheetDate = "12/27", alarmType = "スッキリ",
                morningSleepDuration = "5:58", snoozeCount = "1",
                placement = "50cm以内", source = "paper-manual",
                unknownFields = listOf("alarmTime", "placement", "bogusKey")
            ).toJson()
        )
        assertEquals("12/27", ka2.sheetDate)
        assertEquals("スッキリ", ka2.alarmType)
        assertEquals("paper-manual", ka2.source)
        // unknown flags round-trip; bogus keys are dropped on load
        assertEquals(listOf("alarmTime", "placement"), ka2.unknownFields)
        assertTrue(ka2.summaryLines().any { it.contains("不明（明示）") })
    }
}
