package dev.nemurilink.app

import java.util.Calendar

/**
 * Config-driven LOCAL parser: the in-app replacement for the vendor
 * server's product_info/protocol_conf + revu.php parsing (user decision
 * 2026-12-27: 「サーバーはローカル解析で進めて」). No network involved.
 *
 * Config format "nemurilink-local-config" schemaVersion 1 (JSON):
 * {
 *   "schemaVersion": 1,
 *   "model": "HSL-002C",
 *   "status": "UNCALIBRATED" | "CALIBRATED",
 *   "wordSizeInBytes": 1,            // server: word_size_in_bytes
 *   "dataResponseHeaderSize": 6,     // server: data_response_header_size
 *   "dataResponseCheckSize": 2,      // server: data_response_check_size
 *   "pointerArea": {                 // server: index_setting_read/write_*
 *     "readAddress": null,           //   + index_setting_pointer_unsend_size
 *     "writeAddress": null, "size": null
 *   },
 *   "settingInfo": {                 // server: index_setting_info_*
 *     "readAddress": null, "writeAddress": null,
 *     "blocks": [{"addressOffset": null, "size": null}]
 *   },
 *   "dataTypes": [{                  // server: data_#_* / index_#_*
 *     "index": 0,
 *     "address": null,               // data_#_address (device address units)
 *     "numOfData": null,             // data_#_num_of_data
 *     "size": null,                  // data_#_size (bytes per record)
 *     "addressStep": null,           // data_#_address_step (address units)
 *     "pointer": {                   // index_#_data_pointer_*
 *       "byteOffsetInRead": null,
 *       "bitLayout": null,           // server string, e.g. "00001111":
 *                                    //   '1'=value mask, '0'/'F'=ignore,
 *                                    //   'E'/'O'=even/odd parity bit;
 *                                    //   bytes read BE, right end = LSB
 *       "latestPosCorrection": null, "minValue": null, "maxValue": null,
 *       "clearValue": null
 *     },
 *     "numOfUnsend": {               // index_#_num_of_unsend_*
 *       "byteOffsetInRead": null, "bitLayout": null,
 *       "minValue": null, "clearValue": null
 *     },
 *     "fields": [
 *       {"name":"sleep_datetime","offset":null,"length":6,
 *        "encoding":"bcd_datetime"}
 *     ]
 *   }]
 * }
 *
 * Addresses are device address units; dump byte offset =
 * (address - dumpBaseAddress) * wordSizeInBytes. Field offsets/lengths are
 * bytes within one record. null = unknown placeholder. Record extraction:
 * if numOfData is set, records are read sequentially from address; else
 * the original ring-buffer rule is used (pointer = latest record slot,
 * numOfUnsend records ending at the pointer, wrapping minValue..maxValue).
 * Note the original app never used data_#_num_of_data (SERVER_PROTOCOL.md
 * §4.2 #51) — the ring rule is the faithful one. While status is
 * UNCALIBRATED (or required addresses are null) the engine extracts NO
 * records and reports why — placeholders must never be presented as fact.
 *
 * Field encodings: bcd_datetime (YY MM DD hh mm [ss]), bin_datetime,
 * ascii_datetime (YYYYMMDDHHMM[SS]), bcd_time (hh mm), bin_time,
 * uint (length 1/2/4, "endian":"le"|"be"), bcd_uint, epoch_minutes /
 * epoch_seconds (uint + endian), minutes/seconds (uint), u8_array, bitfield
 * ("bitOffset"/"bitLength" within the field bytes, LSB-first per byte
 * stream little-endian), raw_hex.
 */
object LocalParser {

    const val STATUS_UNCALIBRATED = "UNCALIBRATED"
    const val STATUS_CALIBRATED = "CALIBRATED"

    /**
     * Built-in HSL-002C config, CALIBRATED from the first full real
     * dump (2026-12-27, see CALIBRATION.md / SleepRecords.kt).
     * Record slots: base 0x011E (286), stride 64, 14 records.
     * Fields with "candidate" in the name are provisional semantics;
     * datetimes/alarm/snooze-count are evidence-backed.
     */
    val DEFAULT_CONFIG_JSON = """
{
  "schemaVersion": 1,
  "model": "HSL-002C",
  "status": "CALIBRATED",
  "wordSizeInBytes": 1,
  "dataResponseHeaderSize": 6,
  "dataResponseCheckSize": 2,
  "pointerArea": {
    "readAddress": null, "writeAddress": null, "size": null
  },
  "settingInfo": {
    "readAddress": 208, "writeAddress": null,
    "blocks": [{"addressOffset": 0, "size": 16}]
  },
  "dataTypes": [
    {
      "index": 0,
      "address": 286,
      "numOfData": 14,
      "size": 64,
      "addressStep": 64,
      "pointer": {
        "byteOffsetInRead": null, "bitLayout": null,
        "latestPosCorrection": null, "minValue": null, "maxValue": null,
        "clearValue": null
      },
      "numOfUnsend": {
        "byteOffsetInRead": null, "bitLayout": null,
        "minValue": null, "clearValue": null
      },
      "fields": [
        {"name": "prefix_unknown", "offset": 0, "length": 2, "encoding": "raw_hex"},
        {"name": "bed_in_datetime", "offset": 2, "length": 5, "encoding": "bin_datetime"},
        {"name": "sleep_datetime", "offset": 7, "length": 5, "encoding": "bin_datetime"},
        {"name": "bed_out_datetime", "offset": 12, "length": 5, "encoding": "bin_datetime"},
        {"name": "wakeup_datetime", "offset": 17, "length": 5, "encoding": "bin_datetime"},
        {"name": "unknown_22", "offset": 22, "length": 1, "encoding": "uint"},
        {"name": "alarm_hour", "offset": 23, "length": 1, "encoding": "uint"},
        {"name": "alarm_min", "offset": 24, "length": 1, "encoding": "uint"},
        {"name": "alarm_kind_candidate", "offset": 25, "length": 1, "encoding": "uint"},
        {"name": "alarm_sound_sec_candidate", "offset": 26, "length": 1, "encoding": "uint"},
        {"name": "snooze_interval_min_candidate", "offset": 27, "length": 1, "encoding": "uint"},
        {"name": "snooze_count", "offset": 28, "length": 1, "encoding": "uint"},
        {"name": "sukkiri_window_min_candidate", "offset": 29, "length": 1, "encoding": "uint"},
        {"name": "unknown_30", "offset": 30, "length": 1, "encoding": "uint"},
        {"name": "movement_provisional", "offset": 31, "length": 33, "encoding": "raw_hex"}
      ]
    }
  ]
}
""".trimIndent()

    data class FieldDef(
        val name: String, val offset: Int?, val length: Int,
        val encoding: String, val endian: String,
        val bitOffset: Int?, val bitLength: Int?
    )

    data class BitFieldDef(
        val byteOffset: Int?, val bitLayout: String?,
        val correction: Int?, val minValue: Int?, val maxValue: Int?
    )

    data class DataTypeDef(
        val index: Int, val address: Int?, val numOfData: Int?,
        val size: Int?, val addressStep: Int?,
        val pointer: BitFieldDef,
        val numOfUnsend: BitFieldDef, val fields: List<FieldDef>
    )

    data class Config(
        val schemaVersion: Int, val model: String, val status: String,
        val wordSizeInBytes: Int, val headerSize: Int, val checkSize: Int,
        val pointerAreaReadAddress: Int?, val pointerAreaSize: Int?,
        val settingInfoReadAddress: Int?,
        val dataTypes: List<DataTypeDef>, val raw: Map<String, Any?>
    ) {
        val calibrated: Boolean get() = status == STATUS_CALIBRATED
    }

    data class Record(
        val dataTypeIndex: Int, val recordIndex: Int,
        val address: Int, val dumpOffset: Int,
        val values: Map<String, Any?>, val warnings: List<String>
    )

    data class Result(
        val status: String,
        val records: List<Record>,
        val pointerValues: Map<Int, Long?>,
        val unsendValues: Map<Int, Long?>,
        val warnings: List<String>
    ) {
        fun toJsonValue(): Map<String, Any?> = linkedMapOf(
            "configStatus" to status,
            "records" to records.map { r ->
                linkedMapOf<String, Any?>(
                    "dataTypeIndex" to r.dataTypeIndex,
                    "recordIndex" to r.recordIndex,
                    "address" to r.address,
                    "dumpOffset" to r.dumpOffset,
                    "values" to r.values,
                    "warnings" to r.warnings
                )
            },
            "pointerValues" to pointerValues.mapKeys { it.key.toString() },
            "unsendValues" to unsendValues.mapKeys { it.key.toString() },
            "warnings" to warnings
        )
    }

    fun parseConfig(json: String): Config {
        val root = MiniJson.parse(json).asMap()
        require(root.isNotEmpty()) { "config is not a JSON object" }
        val schema = root["schemaVersion"].asIntOrNull() ?: 0
        require(schema == 1) { "unsupported schemaVersion: $schema" }
        val pointerArea = root["pointerArea"].asMap()
        val setting = root["settingInfo"].asMap()
        fun bitDef(m: Map<String, Any?>, correctionKey: String? = null) = BitFieldDef(
            byteOffset = m["byteOffsetInRead"].asIntOrNull(),
            bitLayout = m["bitLayout"].asStringOrNull(),
            correction = correctionKey?.let { m[it].asIntOrNull() },
            minValue = m["minValue"].asIntOrNull(),
            maxValue = m["maxValue"].asIntOrNull()
        )
        val types = root["dataTypes"].asList().map { item ->
            val m = item.asMap()
            val pointer = m["pointer"].asMap()
            DataTypeDef(
                index = m["index"].asIntOrNull() ?: 0,
                address = m["address"].asIntOrNull(),
                numOfData = m["numOfData"].asIntOrNull(),
                size = m["size"].asIntOrNull(),
                addressStep = m["addressStep"].asIntOrNull(),
                pointer = bitDef(pointer, "latestPosCorrection"),
                numOfUnsend = bitDef(m["numOfUnsend"].asMap()),
                fields = m["fields"].asList().map { f ->
                    val fm = f.asMap()
                    FieldDef(
                        name = fm["name"].asStringOrNull() ?: "?",
                        offset = fm["offset"].asIntOrNull(),
                        length = fm["length"].asIntOrNull() ?: 1,
                        encoding = fm["encoding"].asStringOrNull() ?: "raw_hex",
                        endian = fm["endian"].asStringOrNull() ?: "le",
                        bitOffset = fm["bitOffset"].asIntOrNull(),
                        bitLength = fm["bitLength"].asIntOrNull()
                    )
                }
            )
        }
        return Config(
            schemaVersion = schema,
            model = root["model"].asStringOrNull() ?: "",
            status = root["status"].asStringOrNull() ?: STATUS_UNCALIBRATED,
            wordSizeInBytes = (root["wordSizeInBytes"].asIntOrNull() ?: 1).coerceAtLeast(1),
            headerSize = root["dataResponseHeaderSize"].asIntOrNull() ?: 6,
            checkSize = root["dataResponseCheckSize"].asIntOrNull() ?: 2,
            pointerAreaReadAddress = pointerArea["readAddress"].asIntOrNull(),
            pointerAreaSize = pointerArea["size"].asIntOrNull(),
            settingInfoReadAddress = setting["readAddress"].asIntOrNull(),
            dataTypes = types,
            raw = root
        )
    }

    /**
     * Extract records from a dump. [dumpBaseAddress] is the device address
     * of dump byte 0. Invalid (gap) bytes make affected fields null with a
     * warning instead of silently decoding zeros.
     */
    fun parse(config: Config, dump: ByteArray, valid: BooleanArray, dumpBaseAddress: Int): Result {
        val warnings = mutableListOf<String>()
        if (!config.calibrated) {
            warnings += "設定は未校正（UNCALIBRATED）です。実機ダンプでアドレス・記録形式を確定するまで、" +
                "ローカル解析の記録は表示しません（推定候補を参照）。"
            return Result(config.status, emptyList(), emptyMap(), emptyMap(), warnings)
        }
        fun byteOffset(address: Int): Int = (address - dumpBaseAddress) * config.wordSizeInBytes
        fun sliceOk(offset: Int, length: Int): Boolean =
            offset >= 0 && offset + length <= dump.size &&
                (offset until offset + length).all { valid.getOrElse(it) { false } }

        // Pointer/unsent bitfields live in the pointer area
        // (index_setting_read_address), NOT in setting-info.
        val pointerValues = mutableMapOf<Int, Long?>()
        val unsendValues = mutableMapOf<Int, Long?>()
        val pointerAreaOffset = config.pointerAreaReadAddress?.let { byteOffset(it) }
        fun readBitField(def: BitFieldDef, label: String, mode: Int, maxOverride: Int? = null): Long? {
            val bo = def.byteOffset ?: return null
            val layout = def.bitLayout ?: run {
                warnings += "$label: bitLayout が未設定です"
                return null
            }
            val base = pointerAreaOffset ?: run {
                warnings += "$label: pointerArea.readAddress が未設定です"
                return null
            }
            val byteLen = (layout.length + 7) / 8
            if (!sliceOk(base + bo, byteLen)) {
                warnings += "$label: ダンプ範囲外または欠落（offset ${base + bo}）"
                return null
            }
            return decodeBitLayout(
                dump, base + bo, layout, def.correction ?: 0,
                def.minValue ?: 0, maxOverride ?: def.maxValue ?: Int.MAX_VALUE, mode, label, warnings
            )
        }

        val records = mutableListOf<Record>()
        for (type in config.dataTypes) {
            val pointer = readBitField(type.pointer, "pointer[${type.index}]", mode = 0)
            pointerValues[type.index] = pointer
            // Original: unsent max = pointer max + 1, correction 0, mode 1.
            val unsend = readBitField(
                type.numOfUnsend, "numOfUnsend[${type.index}]", mode = 1,
                maxOverride = type.pointer.maxValue?.plus(1)
            )
            unsendValues[type.index] = unsend
            val address = type.address
            val size = type.size
            if (address == null || size == null) {
                warnings += "dataType ${type.index}: address/size のいずれかが未設定のため記録を抽出しません"
                continue
            }
            val step = type.addressStep ?: (size / config.wordSizeInBytes).coerceAtLeast(1)
            // Slot list: sequential if numOfData set, else ring rule
            // (unsend records ending at pointer slot, wrapping min..max).
            val slots: List<Int> = when {
                type.numOfData != null -> (0 until type.numOfData).toList()
                pointer != null && unsend != null &&
                    type.pointer.minValue != null && type.pointer.maxValue != null -> {
                    val min = type.pointer.minValue
                    val span = type.pointer.maxValue - min + 1
                    val count = unsend.toInt().coerceIn(0, span)
                    (0 until count).map { k ->
                        min + Math.floorMod(pointer.toInt() - min - (count - 1 - k), span)
                    }
                }
                else -> {
                    warnings += "dataType ${type.index}: numOfData もポインタ/未送信数も無いため記録を抽出しません"
                    continue
                }
            }
            for ((i, slot) in slots.withIndex()) {
                val recAddress = address + slot * step
                val recOffset = byteOffset(recAddress)
                val recWarnings = mutableListOf<String>()
                if (!sliceOk(recOffset, size)) {
                    recWarnings += "記録領域がダンプ範囲外または欠落（offset $recOffset, size $size）"
                }
                val values = LinkedHashMap<String, Any?>()
                for (field in type.fields) {
                    val fo = field.offset
                    if (fo == null) {
                        values[field.name] = null
                        recWarnings += "${field.name}: offset 未設定"
                        continue
                    }
                    val abs = recOffset + fo
                    if (!sliceOk(abs, field.length)) {
                        values[field.name] = null
                        recWarnings += "${field.name}: ダンプ範囲外または欠落（offset $abs）"
                        continue
                    }
                    values[field.name] = decodeField(field, dump, abs, recWarnings)
                }
                records += Record(type.index, i, recAddress, recOffset, values, recWarnings)
            }
        }
        return Result(config.status, records, pointerValues, unsendValues, warnings)
    }

    /**
     * Server bit-layout semantics (module.aj, SERVER_PROTOCOL.md §4.3):
     * layout string, right end = LSB; '1' = value mask, '0'/'F' ignored,
     * 'E'/'O' = even/odd parity bit. Bytes are read big-endian, masked,
     * correction added, then range-corrected once: value > max wraps to
     * min + (value - max); value < min returns max in pointer mode (0),
     * or the value itself (0 if negative) in unsent mode (1).
     */
    private fun decodeBitLayout(
        bytes: ByteArray, offset: Int, layout: String, correction: Int,
        min: Int, max: Int, mode: Int, label: String, warnings: MutableList<String>
    ): Long {
        val byteLen = (layout.length + 7) / 8
        var raw = 0L
        for (i in 0 until byteLen) raw = (raw shl 8) or (bytes[offset + i].toLong() and 0xFF)
        var value = 0L
        var parityBits = 0
        var parityValue = 0
        // Layout may be shorter than byteLen*8; it aligns to the LSB end.
        for ((idx, ch) in layout.withIndex()) {
            val bitPos = layout.length - 1 - idx
            val bit = ((raw shr bitPos) and 1L).toInt()
            when (ch) {
                '1' -> if (bit == 1) value = value or (1L shl bitPos)
                'E', 'O' -> { parityBits++; parityValue = bit }
                else -> Unit // '0', 'F': ignored
            }
        }
        if (parityBits == 1) {
            val ones = java.lang.Long.bitCount(value)
            val expectEven = layout.contains('E')
            val ok = if (expectEven) (ones + parityValue) % 2 == 0
                     else (ones + parityValue) % 2 == 1
            if (!ok) warnings += "$label: パリティ不一致（layout=$layout）"
        }
        var v = value + correction
        if (v > max) v = min + (v - max)
        if (v < min) v = if (mode == 0) max.toLong() else if (v < 0) 0 else v
        return v
    }

    private fun extractBits(bytes: ByteArray, offset: Int, bitOffset: Int, bitLength: Int): Long {
        var v = 0L
        for (b in 0 until bitLength) {
            val absBit = bitOffset + b
            val byte = bytes[offset + absBit / 8].toInt() and 0xFF
            if ((byte shr (absBit % 8)) and 1 == 1) v = v or (1L shl b)
        }
        return v
    }

    private fun bcd(byte: Byte): Int? {
        val v = byte.toInt() and 0xFF
        val hi = v shr 4; val lo = v and 0x0F
        return if (hi > 9 || lo > 9) null else hi * 10 + lo
    }

    private fun uint(bytes: ByteArray, offset: Int, length: Int, endian: String): Long {
        var v = 0L
        if (endian == "be") {
            for (i in 0 until length) v = (v shl 8) or (bytes[offset + i].toLong() and 0xFF)
        } else {
            for (i in length - 1 downTo 0) v = (v shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return v
    }

    private fun formatDateTime(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): String? {
        if (mo !in 1..12 || d !in 1..31 || h !in 0..23 || mi !in 0..59 || s !in 0..59) return null
        val c = Calendar.getInstance()
        c.isLenient = false
        return try {
            c.set(y, mo - 1, d, h, mi, s)
            c.timeInMillis
            "%04d-%02d-%02d %02d:%02d:%02d".format(y, mo, d, h, mi, s)
        } catch (e: Exception) {
            null
        }
    }

    private fun decodeField(
        field: FieldDef, bytes: ByteArray, offset: Int, warnings: MutableList<String>
    ): Any? {
        val len = field.length
        return when (field.encoding) {
            "bcd_datetime", "bin_datetime" -> {
                val parts = (0 until minOf(len, 6)).map { i ->
                    if (field.encoding == "bcd_datetime") bcd(bytes[offset + i])
                    else bytes[offset + i].toInt() and 0xFF
                }
                if (parts.size < 5 || parts.any { it == null }) {
                    warnings += "${field.name}: 日時として不正"
                    null
                } else {
                    val y = parts[0]!!
                    formatDateTime(
                        if (y < 100) 2000 + y else y,
                        parts[1]!!, parts[2]!!, parts[3]!!, parts[4]!!,
                        if (parts.size >= 6) parts[5]!! else 0
                    ) ?: run { warnings += "${field.name}: 日時として不正"; null }
                }
            }
            "ascii_datetime" -> {
                val text = String(bytes, offset, len, Charsets.US_ASCII)
                if (text.length >= 12 && text.all { it.isDigit() }) {
                    formatDateTime(
                        text.substring(0, 4).toInt(), text.substring(4, 6).toInt(),
                        text.substring(6, 8).toInt(), text.substring(8, 10).toInt(),
                        text.substring(10, 12).toInt(),
                        if (text.length >= 14) text.substring(12, 14).toInt() else 0
                    )
                } else {
                    warnings += "${field.name}: ASCII日時として不正"
                    null
                }
            }
            "bcd_time", "bin_time" -> {
                val h = if (field.encoding == "bcd_time") bcd(bytes[offset])
                        else bytes[offset].toInt() and 0xFF
                val mi = if (len >= 2) {
                    if (field.encoding == "bcd_time") bcd(bytes[offset + 1])
                    else bytes[offset + 1].toInt() and 0xFF
                } else 0
                if (h == null || mi == null || h !in 0..23 || mi !in 0..59) {
                    warnings += "${field.name}: 時刻として不正"
                    null
                } else "%02d:%02d".format(h, mi)
            }
            "uint", "minutes", "seconds" -> uint(bytes, offset, len, field.endian)
            "bcd_uint" -> {
                var v = 0L
                var ok = true
                for (i in 0 until len) {
                    val d = bcd(bytes[offset + i])
                    if (d == null) { ok = false; break }
                    v = v * 100 + d
                }
                if (ok) v else { warnings += "${field.name}: BCDとして不正"; null }
            }
            "epoch_minutes", "epoch_seconds" -> {
                val raw = uint(bytes, offset, len, field.endian)
                val millis = if (field.encoding == "epoch_minutes") raw * 60000L else raw * 1000L
                val c = Calendar.getInstance()
                c.timeInMillis = millis
                "%04d-%02d-%02d %02d:%02d:%02d".format(
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND)
                )
            }
            "u8_array" -> (0 until len).map { bytes[offset + it].toInt() and 0xFF }
            "bitfield" -> extractBits(bytes, offset, field.bitOffset ?: 0, field.bitLength ?: (len * 8))
            else -> Hex.encode(bytes.copyOfRange(offset, offset + len))
        }
    }
}
