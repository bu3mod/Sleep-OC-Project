package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Engine mechanics (synthetic) + calibrated-default checks.
 *  Real-dump fixture parsing lives in SleepRecordsTest. */
class LocalParserTest {

    private fun bcd(v: Int) = (((v / 10) shl 4) or (v % 10)).toByte()

    @Test
    fun defaultConfigIsCalibratedHsl002c() {
        // Calibrated 2026-12-27 from the first full real dump.
        val config = LocalParser.parseConfig(LocalParser.DEFAULT_CONFIG_JSON)
        assertEquals("HSL-002C", config.model)
        assertEquals(LocalParser.STATUS_CALIBRATED, config.status)
        assertEquals(286, config.dataTypes[0].address)
        assertEquals(14, config.dataTypes[0].numOfData)
        assertEquals(64, config.dataTypes[0].size)
    }

    @Test
    fun uncalibratedConfigExtractsNothing() {
        val config = LocalParser.parseConfig(
            LocalParser.DEFAULT_CONFIG_JSON.replace("\"CALIBRATED\"", "\"UNCALIBRATED\"")
        )
        val result = LocalParser.parse(config, ByteArray(2048), BooleanArray(2048) { true }, 0)
        assertTrue(result.records.isEmpty())
        assertTrue(result.warnings.any { it.contains("UNCALIBRATED") })
    }

    @Test
    fun calibratedSyntheticConfigExtractsRecords() {
        val configJson = """
        {
          "schemaVersion": 1, "model": "SYNTHETIC", "status": "CALIBRATED",
          "wordSizeInBytes": 1, "dataResponseHeaderSize": 6, "dataResponseCheckSize": 2,
          "pointerArea": {"readAddress": 0, "writeAddress": 0, "size": 16},
          "settingInfo": {"readAddress": 64, "writeAddress": 64, "blocks": []},
          "dataTypes": [{
            "index": 0, "address": 256, "numOfData": 2, "size": 64, "addressStep": 64,
            "pointer": {"byteOffsetInRead": 2, "bitLayout": "00001111",
                        "latestPosCorrection": 0, "minValue": 0, "maxValue": 13, "clearValue": 0},
            "numOfUnsend": {"byteOffsetInRead": 3, "bitLayout": "00001111",
                            "minValue": 0, "clearValue": 0},
            "fields": [
              {"name": "sleep_datetime", "offset": 0, "length": 6, "encoding": "bcd_datetime"},
              {"name": "wakeup_datetime", "offset": 8, "length": 6, "encoding": "bcd_datetime"},
              {"name": "sleeping_time", "offset": 16, "length": 2, "encoding": "minutes", "endian": "le"},
              {"name": "alarm_hour", "offset": 18, "length": 1, "encoding": "uint"},
              {"name": "alarm_min", "offset": 19, "length": 1, "encoding": "uint"},
              {"name": "changing_sides", "offset": 20, "length": 8, "encoding": "u8_array"}
            ]
          }]
        }
        """.trimIndent()
        val dump = ByteArray(1024)
        // pointer area: pointer low nibble of byte2 = 5, unsent low nibble of byte3 = 2
        dump[2] = 0x05
        dump[3] = 0x02
        fun record(offset: Int, d: Int, sleepMin: Int) {
            val start = byteArrayOf(bcd(26), bcd(12), bcd(d), bcd(23), bcd(10), bcd(0))
            val end = byteArrayOf(bcd(26), bcd(12), bcd(d + 1), bcd(6), bcd(40), bcd(0))
            System.arraycopy(start, 0, dump, offset, 6)
            System.arraycopy(end, 0, dump, offset + 8, 6)
            dump[offset + 16] = (sleepMin and 0xFF).toByte()
            dump[offset + 17] = (sleepMin shr 8).toByte()
            dump[offset + 18] = 7
            dump[offset + 19] = 0
            for (i in 0 until 8) dump[offset + 20 + i] = i.toByte()
        }
        record(256, 25, 450)
        record(320, 26, 445)

        val result = LocalParser.parse(
            LocalParser.parseConfig(configJson), dump, BooleanArray(1024) { true }, 0
        )
        assertEquals(5L, result.pointerValues[0])
        assertEquals(2L, result.unsendValues[0])
        assertEquals(2, result.records.size)
        val r0 = result.records[0]
        assertEquals("2026-12-25 23:10:00", r0.values["sleep_datetime"])
        assertEquals("2026-12-26 06:40:00", r0.values["wakeup_datetime"])
        assertEquals(450L, r0.values["sleeping_time"])
        assertEquals(7L, r0.values["alarm_hour"])
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), r0.values["changing_sides"])
        assertEquals(445L, result.records[1].values["sleeping_time"])
    }

    @Test
    fun gapBytesYieldNullFieldsWithWarnings() {
        val dump = ByteArray(2048)
        val valid = BooleanArray(2048) { false }
        val result = LocalParser.parse(
            LocalParser.parseConfig(LocalParser.DEFAULT_CONFIG_JSON), dump, valid, 0
        )
        assertEquals(14, result.records.size)
        assertNull(result.records[0].values["bed_in_datetime"])
        assertTrue(result.records[0].warnings.isNotEmpty())
    }

    @Test
    fun decodersCoverEpochAndBitfield() {
        val configJson = """
        {"schemaVersion":1,"model":"S","status":"CALIBRATED","wordSizeInBytes":1,
         "pointerArea":{"readAddress":null},"settingInfo":{"readAddress":null},
         "dataTypes":[{"index":0,"address":0,"numOfData":1,"size":16,"addressStep":16,
           "pointer":{"byteOffsetInRead":null},"numOfUnsend":{"byteOffsetInRead":null},
           "fields":[
             {"name":"epoch","offset":0,"length":4,"encoding":"epoch_minutes","endian":"le"},
             {"name":"flags","offset":4,"length":1,"encoding":"bitfield","bitOffset":2,"bitLength":3},
             {"name":"when","offset":5,"length":12,"encoding":"ascii_datetime"}
           ]}]}
        """.trimIndent()
        val dump = ByteArray(64)
        val epochMin = 0L // 1970-01-01 00:00 local-ish; just check it decodes to a date string
        for (i in 0 until 4) dump[i] = ((epochMin shr (8 * i)) and 0xFF).toByte()
        dump[4] = 0b00011100 // bits 2..4 set => 7
        "202612272359".toByteArray().copyInto(dump, 5)
        val result = LocalParser.parse(
            LocalParser.parseConfig(configJson), dump, BooleanArray(64) { true }, 0
        )
        val values = result.records[0].values
        assertTrue((values["epoch"] as String).startsWith("19") || (values["epoch"] as String).startsWith("20"))
        assertEquals(7L, values["flags"])
        assertEquals("2026-12-27 23:59:00", values["when"])
    }

    @Test
    fun ringBufferExtractionUsesPointerAndUnsend() {
        // No numOfData: pointer slot 1 (latest), unsend 2, slots 0..13
        // => records are slots 0 then 1, oldest first.
        val configJson = """
        {"schemaVersion":1,"model":"S","status":"CALIBRATED","wordSizeInBytes":1,
         "pointerArea":{"readAddress":0,"size":8},"settingInfo":{"readAddress":null},
         "dataTypes":[{"index":0,"address":256,"numOfData":null,"size":16,"addressStep":16,
           "pointer":{"byteOffsetInRead":0,"bitLayout":"00001111","latestPosCorrection":0,
                      "minValue":0,"maxValue":13},
           "numOfUnsend":{"byteOffsetInRead":1,"bitLayout":"00001111","minValue":0},
           "fields":[{"name":"sleeping_time","offset":0,"length":2,"encoding":"minutes","endian":"le"}]}]}
        """.trimIndent()
        val dump = ByteArray(1024)
        dump[0] = 1 // pointer = slot 1
        dump[1] = 2 // unsend = 2
        dump[256] = 0xC2.toByte(); dump[257] = 0x01 // slot0: 450
        dump[272] = 0xBD.toByte(); dump[273] = 0x01 // slot1: 445
        val result = LocalParser.parse(
            LocalParser.parseConfig(configJson), dump, BooleanArray(1024) { true }, 0
        )
        assertEquals(1L, result.pointerValues[0])
        assertEquals(2L, result.unsendValues[0])
        assertEquals(2, result.records.size)
        assertEquals(450L, result.records[0].values["sleeping_time"])
        assertEquals(445L, result.records[1].values["sleeping_time"])
    }

    @Test
    fun miniJsonRoundTrip() {
        val v = MiniJson.parse("""{"a":[1,2.5,"x\n\"y",true,null],"b":{"c":null}}""")
        val text = MiniJson.stringify(v, indent = 2)
        assertEquals(v, MiniJson.parse(text))
    }

    @Test
    fun knownAnswersRoundTripThroughSessionJson() {
        val ka = KnownAnswers(
            deviceClock = "17:05", latestSleepDuration = "6:42", alarmTime = "7:00",
            bedtime = "12/26 23:40", wakeTime = "12/27 6:50", nightsStored = "3",
            batteryChangeDate = "2026-12-20", notes = "メモ \"引用\"",
            enteredAtMillis = 123456789L, timezoneId = "Asia/Tokyo"
        )
        val session = Session(
            id = "test-1", timestampMillis = 1000L, synthetic = false,
            systemCode = 0x88B4, idmHex = "00", productIndexHex = "11",
            dumpBaseAddress = 0, dumpHex = "AABB", validHex = "0101",
            log = "line1\nline2", knownAnswers = ka, timezoneId = "Asia/Tokyo"
        )
        val json = session.toJson(LocalParser.DEFAULT_CONFIG_JSON)
        val parsed = MiniJson.parse(json).asMap()
        assertEquals("1.6.0", parsed["version"])
        assertEquals("Asia/Tokyo", parsed["timezoneId"])
        assertEquals("CALIBRATED", parsed["localParse"].asMap()["configStatus"])
        val restored = Session.fromJson(json)!!
        assertEquals(ka, restored.knownAnswers)
        assertEquals("Asia/Tokyo", restored.timezoneId)
        assertEquals("AABB", restored.dumpHex)
    }

    @Test
    fun dumpDiffFindsChangedRanges() {
        fun session(id: String, bytes: ByteArray) = Session(
            id = id, timestampMillis = 0L, synthetic = true, systemCode = null,
            idmHex = null, productIndexHex = null, dumpBaseAddress = 0,
            dumpHex = Hex.encode(bytes),
            validHex = Hex.encode(ByteArray(bytes.size) { 1 }), log = ""
        )
        val a = ByteArray(64) { 0 }
        val b = a.copyOf()
        b[10] = 1; b[11] = 2; b[40] = 9
        val result = DumpDiff.diff(session("a", a), session("b", b))
        assertEquals(64, result.comparedBytes)
        assertEquals(3, result.changedBytes)
        assertEquals(2, result.ranges.size)
        assertEquals(10, result.ranges[0].offset)
        assertEquals(2, result.ranges[0].length)
        assertEquals(40, result.ranges[1].offset)
        assertTrue(result.summary().contains("変化 3 bytes"))
    }
}
