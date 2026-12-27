package dev.nemurilink.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Paper-sheet OMR decoder (v1.2.0 sheet v1 / v1.3.0 sheet v2 with
 * 「不明」cells), OpticalKeyboard-style:
 * four corner QR codes give orientation + perspective reference;
 * digit cells (0-9 blocks) are read by centre darkness after mapping
 * canonical sheet coordinates (mm) into the photo via homography.
 *
 * Canonical layout mirrors tools/make_paper_sheet.py and
 * paper/sheet_layout_v1.json — keep all three in sync.
 * Pure JVM logic (ZXing core only) so synthetic sheets can be tested
 * in unit tests. Real print+pen+photo is unverified until user tries.
 */

/** Grayscale image, luminance 0(black)..255(white), row-major. */
class GrayImage(val width: Int, val height: Int, val lum: IntArray) {
    init { require(lum.size == width * height) }
    fun at(x: Int, y: Int): Int =
        if (x in 0 until width && y in 0 until height) lum[y * width + x] else 255

    fun luminanceSource(): LuminanceSource {
        val bytes = ByteArray(lum.size) { lum[it].toByte() }
        return PlanarYUVLuminanceSource(bytes, width, height, 0, 0, width, height, false)
    }

    companion object {
        fun fromArgb(width: Int, height: Int, argb: IntArray): GrayImage {
            val lum = IntArray(width * height)
            for (i in argb.indices) {
                val p = argb[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                lum[i] = (r * 299 + g * 587 + b * 114) / 1000
            }
            return GrayImage(width, height, lum)
        }
    }
}

data class Pt(val x: Double, val y: Double)

/** Homography mapping canonical mm -> image px (3x3, h33=1). */
class Homography(private val h: DoubleArray) {
    fun map(p: Pt): Pt {
        val d = h[6] * p.x + h[7] * p.y + 1.0
        return Pt(
            (h[0] * p.x + h[1] * p.y + h[2]) / d,
            (h[3] * p.x + h[4] * p.y + h[5]) / d
        )
    }

    companion object {
        /** Solve from 4 point correspondences (Gaussian elimination). */
        fun fromCorrespondences(src: List<Pt>, dst: List<Pt>): Homography? {
            require(src.size == 4 && dst.size == 4)
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i]
                val (u, v) = dst[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            for (col in 0 until 8) {
                var pivot = col
                for (r in col + 1 until 8) {
                    if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
                }
                if (abs(a[pivot][col]) < 1e-12) return null
                val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
                val div = a[col][col]
                for (j in col until 9) a[col][j] /= div
                for (r in 0 until 8) {
                    if (r == col) continue
                    val factor = a[r][col]
                    if (factor != 0.0) {
                        for (j in col until 9) a[r][j] -= factor * a[col][j]
                    }
                }
            }
            return Homography(DoubleArray(8) { a[it][8] })
        }
    }
}

/**
 * Canonical sheet layout. v1 (v1.2.0, already delivered) has no 不明
 * cells; v2 (v1.3.0) shifts digit blocks left and adds a uniform
 * 「不明」 column at the right edge (x=184mm, 14mm wide) for every
 * field, so deliberately-unknown is distinct from blank.
 * Mirrors tools/make_paper_sheet.py + paper/sheet_layout_v*.json.
 */
class SheetLayout private constructor(
    val version: Int,
    val digitsXMm: Double,
    val digitGapMm: Double,
    val hasUnknown: Boolean
) {
    val layoutId: String get() = "NL-SHEET-v$version"
    val rows: List<Row> get() = ROWS

    fun digitBlockXMm(digitIndex: Int): Double =
        digitsXMm + digitIndex * (DIGIT_W_MM + digitGapMm)

    /** Cell rect (x,y,w,h) mm, top-left origin, for digit value 0-9. */
    fun cellRectMm(rowYMm: Double, digitIndex: Int, value: Int): DoubleArray {
        val col = value % 5
        val r = if (value < 5) 0 else 1
        return doubleArrayOf(
            digitBlockXMm(digitIndex) + col * CELL_MM,
            rowYMm + r * CELL_MM, CELL_MM, CELL_MM
        )
    }

    /** Fill-box rect (x,y,w,h) mm for a choice option. */
    fun choiceRectMm(rowYMm: Double, optionIndex: Int, optionCount: Int): DoubleArray {
        val w = if (optionCount == 2) 34.0 else 44.0
        val gap = 4.0
        return doubleArrayOf(
            digitsXMm + optionIndex * (w + gap), rowYMm, CHOICE_H_MM, CHOICE_H_MM
        )
    }

    /** 「不明」cell rect for a row, or null on v1 sheets. */
    fun unknownRectMm(row: Row): DoubleArray? {
        if (!hasUnknown) return null
        val h = if (row is Row.Digits) DIGIT_H_MM else CHOICE_H_MM
        return doubleArrayOf(UNKNOWN_X_MM, row.yMm, UNKNOWN_W_MM, h)
    }

    data class DigitField(val key: String, val label: String, val ndigits: Int)
    data class ChoiceField(val key: String, val label: String, val options: List<String>)

    sealed class Row {
        abstract val key: String
        abstract val label: String
        abstract val yMm: Double
        data class Digits(val field: DigitField, override val yMm: Double) : Row() {
            override val key get() = field.key
            override val label get() = field.label
        }
        data class Choice(val field: ChoiceField, override val yMm: Double) : Row() {
            override val key get() = field.key
            override val label get() = field.label
        }
    }

    companion object {
        const val QR_SIZE_MM = 22.0
        val QR_CENTERS_MM: Map<String, Pt> = mapOf(
            "TL" to Pt(16.0, 16.0), "TR" to Pt(194.0, 16.0),
            "BR" to Pt(194.0, 281.0), "BL" to Pt(16.0, 281.0)
        )
        const val CELL_MM = 7.0
        const val DIGIT_W_MM = 35.0
        const val DIGIT_H_MM = 14.0
        const val ROW_PITCH_MM = 19.0
        const val FIRST_ROW_Y_MM = 50.0
        const val CHOICE_H_MM = 11.0
        const val CHOICE_PITCH_MM = 15.0
        const val UNKNOWN_X_MM = 184.0
        const val UNKNOWN_W_MM = 14.0

        val V1 = SheetLayout(1, digitsXMm = 52.0, digitGapMm = 2.0, hasUnknown = false)
        val V2 = SheetLayout(2, digitsXMm = 38.0, digitGapMm = 1.0, hasUnknown = true)
        fun forVersion(version: Int): SheetLayout? = when (version) {
            1 -> V1; 2 -> V2; else -> null
        }

        // Field order = paper order = manual-entry form order.
        val DIGIT_FIELDS = listOf(
            DigitField("date", "1 日付（月/日）", 4),
            DigitField("deviceClock", "2 本体表示の現在時刻", 4),
            DigitField("alarmTime", "3 アラーム時刻", 4),
            DigitField("latestSleepDuration", "5 前回の睡眠時間（本体表示）", 4),
            DigitField("bedtime", "6 就床時刻（SLEEP表示）", 4),
            DigitField("wakeTime", "8 起床・測定終了時刻", 4),
            DigitField("morningSleepDuration", "9 今回の睡眠時間（本体表示）", 4),
            DigitField("snoozeCount", "10 スヌーズ回数", 1)
        )
        // inserted after digit-field index
        val CHOICE_FIELDS = listOf(
            2 to ChoiceField("alarmType", "4 アラーム種類", listOf("通常", "スッキリ")),
            4 to ChoiceField("placement", "7 置き場所",
                listOf("50cm以内", "枕の下に入れない", "扇風機OFF"))
        )

        val ROWS: List<Row> by lazy {
            val rows = mutableListOf<Row>()
            var y = FIRST_ROW_Y_MM
            for ((i, f) in DIGIT_FIELDS.withIndex()) {
                rows += Row.Digits(f, y)
                y += ROW_PITCH_MM
                for ((after, cf) in CHOICE_FIELDS) {
                    if (after == i) {
                        rows += Row.Choice(cf, y)
                        y += CHOICE_PITCH_MM
                    }
                }
            }
            rows
        }
    }
}

data class DigitReading(
    val digit: Int?,          // null = blank / unreadable
    val confidence: Double,   // 0..1
    val ambiguous: Boolean,   // two cells filled / low margin
    val darkness: List<Double> // per value 0-9
)

data class FieldReading(
    val key: String,
    val label: String,
    val digits: List<DigitReading> = emptyList(),
    val choices: List<Boolean> = emptyList(),       // filled?
    val choiceConfidence: List<Double> = emptyList(),
    val unknown: Boolean = false,                   // 「不明」cell filled (v2)
    val unknownDarkness: Double = 0.0
) {
    /** Value present (digits or a choice), ignoring the 不明 cell. */
    val hasValue: Boolean
        get() = digits.any { it.digit != null } || choices.any { it }

    /** Both a value and 「不明」filled: user must resolve manually. */
    val unknownConflict: Boolean get() = unknown && hasValue

    /** Formatted value, "?" for missing digits, "不明" if marked
     *  unknown with no value. Empty if all blank (forgotten/unfilled). */
    fun formatted(): String {
        if (digits.isNotEmpty()) {
            if (digits.all { it.digit == null }) return if (unknown) "不明" else ""
            val s = digits.joinToString("") { it.digit?.toString() ?: "?" }
            val v = when {
                key == "date" && s.length == 4 -> "${s.substring(0, 2)}/${s.substring(2)}"
                s.length == 4 -> "${s.substring(0, 2)}:${s.substring(2)}"
                else -> s
            }
            return if (unknown) "$v＋不明" else v
        }
        val v = SheetLayout.ROWS.filterIsInstance<SheetLayout.Row.Choice>()
            .firstOrNull { it.key == key }?.field?.options
            ?.filterIndexed { i, _ -> choices.getOrElse(i) { false } }
            ?.joinToString(",") ?: ""
        return when {
            v.isEmpty() && unknown -> "不明"
            v.isNotEmpty() && unknown -> "$v＋不明"
            else -> v
        }
    }

    val needsCheck: Boolean
        get() = unknownConflict ||
            unknownDarkness in 0.25..0.65 ||
            digits.any { it.ambiguous || (it.digit != null && it.confidence < 0.6) } ||
            choiceConfidence.any { it in 0.25..0.65 }
}

data class OmrResult(
    val fields: List<FieldReading>,
    val cornersFound: Set<String>,
    val sheetVersion: Int = 2
) {
    fun field(key: String): FieldReading? = fields.firstOrNull { it.key == key }

    /** Convert to KnownAnswers; "?" digits are kept visible for correction.
     *  「不明」fields go to unknownFields with blank values (conflicts keep
     *  both so the confirmation form can resolve them). */
    fun toKnownAnswers(): KnownAnswers {
        fun f(k: String): String {
            val fr = field(k) ?: return ""
            if (fr.unknown && !fr.hasValue) return ""
            return fr.formatted().removeSuffix("＋不明")
        }
        return KnownAnswers(
            deviceClock = f("deviceClock"),
            latestSleepDuration = f("latestSleepDuration"),
            alarmTime = f("alarmTime"),
            bedtime = f("bedtime"),
            wakeTime = f("wakeTime"),
            notes = "",
            sheetDate = f("date"),
            alarmType = f("alarmType"),
            morningSleepDuration = f("morningSleepDuration"),
            snoozeCount = f("snoozeCount"),
            placement = f("placement"),
            source = "paper-omr",
            unknownFields = fields.filter { it.unknown }.map { it.key }
        )
    }
}

object SheetOmr {

    data class CornerDetection(
        val corners: Map<String, Pt>,
        val sheetVersion: Int?   // null if mixed/unknown versions
    )

    /**
     * Detect the four corner QRs. Returns corner id -> centre px plus
     * the sheet version from the corner payloads (v1/v2).
     * Empty/partial map if not all four are visible.
     */
    fun detectCorners(image: GrayImage): CornerDetection {
        val corners = mutableMapOf<String, Pt>()
        val versions = mutableMapOf<String, Int>()
        fun collect(img: GrayImage, offsetX: Int, offsetY: Int) {
            val hints = mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
            val reader = GenericMultipleBarcodeReader(MultiFormatReader())
            for (binarizer in listOf(
                HybridBinarizer(img.luminanceSource()),
                com.google.zxing.common.GlobalHistogramBinarizer(img.luminanceSource())
            )) {
                val results = runCatching {
                    reader.decodeMultiple(BinaryBitmap(binarizer), hints)
                }.getOrElse { emptyArray() }
                for (r in results) {
                    val payload = QrPayloads.parse(r.text)
                    if (payload is QrPayload.Corner &&
                        payload.corner !in corners
                    ) {
                        versions[payload.corner] = payload.sheetVersion
                        val pts = r.resultPoints.filterNotNull()
                        if (pts.isNotEmpty()) {
                            corners[payload.corner] = Pt(
                                pts.map { it.x.toDouble() }.average() + offsetX,
                                pts.map { it.y.toDouble() }.average() + offsetY
                            )
                        }
                    }
                }
                if (corners.keys.containsAll(QrPayloads.CORNERS)) return
            }
        }
        collect(image, 0, 0)
        if (!corners.keys.containsAll(QrPayloads.CORNERS)) {
            // Quadrant crops: each corner QR is isolated, which helps
            // when the filled-cell grid confuses the multiple reader
            // (perspective / rotated photos).
            val qw = (image.width * 0.58).toInt()
            val qh = (image.height * 0.58).toInt()
            for ((ox, oy) in listOf(
                0 to 0, image.width - qw to 0,
                0 to image.height - qh, image.width - qw to image.height - qh
            )) {
                val lum = IntArray(qw * qh)
                for (y in 0 until qh) {
                    System.arraycopy(
                        image.lum, (oy + y) * image.width + ox, lum, y * qw, qw
                    )
                }
                collect(GrayImage(qw, qh, lum), ox, oy)
                if (corners.keys.containsAll(QrPayloads.CORNERS)) break
            }
        }
        val distinct = versions.values.distinct()
        return CornerDetection(
            corners,
            if (distinct.size == 1) distinct[0] else null
        )
    }

    /** Decode any single QR (template / known-answer) in the image. */
    fun decodeSingleQr(image: GrayImage): String? {
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        )
        val reader = MultiFormatReader()
        val bitmap = BinaryBitmap(HybridBinarizer(image.luminanceSource()))
        return runCatching { reader.decode(bitmap, hints).text }.getOrNull()
    }

    /**
     * Full OMR decode. Returns null if the four corner QRs are not all
     * found (caller shows retake guidance + manual entry).
     */
    fun decode(image: GrayImage): OmrResult? {
        val detection = detectCorners(image)
        if (!detection.corners.keys.containsAll(QrPayloads.CORNERS)) return null
        val layout = detection.sheetVersion?.let { SheetLayout.forVersion(it) }
            ?: return null
        return decodeWithCorners(image, detection.corners, layout)
    }

    fun decodeWithCorners(
        image: GrayImage, cornersPx: Map<String, Pt>,
        layout: SheetLayout = SheetLayout.V2
    ): OmrResult? {
        val order = listOf("TL", "TR", "BR", "BL")
        val src = order.map { SheetLayout.QR_CENTERS_MM.getValue(it) }
        val dst = order.map { cornersPx[it] ?: return null }
        val homography = Homography.fromCorrespondences(src, dst) ?: return null
        // px per mm estimate for sampling radius
        val scale = run {
            val a = homography.map(Pt(16.0, 16.0))
            val b = homography.map(Pt(194.0, 16.0))
            sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)) / 178.0
        }
        val fields = layout.rows.map { row ->
            val unknownDarkness = layout.unknownRectMm(row)?.let {
                cellDarkness(image, homography, it, scale)
            } ?: 0.0
            val unknown = unknownDarkness > 0.35
            when (row) {
                is SheetLayout.Row.Digits -> FieldReading(
                    key = row.key, label = row.label,
                    digits = (0 until row.field.ndigits).map { d ->
                        val darkness = (0..9).map { v ->
                            val rect = layout.cellRectMm(row.yMm, d, v)
                            cellDarkness(image, homography, rect, scale)
                        }
                        readDigit(darkness)
                    },
                    unknown = unknown, unknownDarkness = unknownDarkness
                )
                is SheetLayout.Row.Choice -> {
                    val darkness = row.field.options.indices.map { i ->
                        val rect = layout.choiceRectMm(
                            row.yMm, i, row.field.options.size
                        )
                        cellDarkness(image, homography, rect, scale)
                    }
                    FieldReading(
                        key = row.key, label = row.label,
                        choices = darkness.map { it > 0.35 },
                        choiceConfidence = darkness,
                        unknown = unknown, unknownDarkness = unknownDarkness
                    )
                }
            }
        }
        return OmrResult(fields, cornersPx.keys, layout.version)
    }

    /**
     * Darkness 0..1 of a cell's centre region (inner 50%), so borders
     * and the small corner numeral do not count as fill.
     */
    fun cellDarkness(
        image: GrayImage, homography: Homography,
        rectMm: DoubleArray, pxPerMm: Double
    ): Double {
        val (x, y, w, h) = listOf(rectMm[0], rectMm[1], rectMm[2], rectMm[3])
        val cx = x + w / 2
        val cy = y + h / 2
        val halfW = w * 0.25
        val halfH = h * 0.25
        var sum = 0.0
        var count = 0
        val steps = 7
        for (iy in 0 until steps) {
            for (ix in 0 until steps) {
                val mx = cx - halfW + (2 * halfW) * ix / (steps - 1)
                val my = cy - halfH + (2 * halfH) * iy / (steps - 1)
                val p = homography.map(Pt(mx, my))
                // small local average for noise robustness
                val r = max(1, (pxPerMm * 0.5).toInt())
                var local = 0
                var localCount = 0
                var dy = -r
                while (dy <= r) {
                    var dx = -r
                    while (dx <= r) {
                        local += image.at(p.x.toInt() + dx, p.y.toInt() + dy)
                        localCount++
                        dx += max(1, r / 2)
                    }
                    dy += max(1, r / 2)
                }
                sum += 1.0 - (local.toDouble() / localCount) / 255.0
                count++
            }
        }
        return if (count == 0) 0.0 else (sum / count).coerceIn(0.0, 1.0)
    }

    fun readDigit(darkness: List<Double>): DigitReading {
        require(darkness.size == 10)
        val sorted = darkness.withIndex().sortedByDescending { it.value }
        val best = sorted[0]
        val second = sorted[1]
        val median = darkness.sorted()[5]
        val threshold = max(0.30, median + 0.22)
        if (best.value < threshold) {
            // blank (or too faint): no digit, low confidence in "blank"
            return DigitReading(null, confidence = 1.0 - best.value,
                ambiguous = best.value > 0.18, darkness = darkness)
        }
        val margin = best.value - second.value
        val ambiguous = margin < 0.18
        val confidence = min(1.0, 0.45 + margin * 1.1 + (best.value - 0.3) * 0.5)
            .coerceIn(0.0, 1.0)
        return DigitReading(best.index, confidence, ambiguous, darkness)
    }
}

/** QR encode/decode helpers (ZXing core). */
object QrCodec {
    /** Encode to a square boolean matrix (true = black), with quiet zone. */
    fun encodeMatrix(text: String, sizePx: Int = 720): Array<BooleanArray>? {
        return runCatching {
            val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, sizePx, sizePx,
                mapOf(
                    com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8",
                    com.google.zxing.EncodeHintType.MARGIN to 2
                )
            )
            Array(matrix.height) { y ->
                BooleanArray(matrix.width) { x -> matrix.get(x, y) }
            }
        }.getOrNull()
    }

    fun decodeGray(image: GrayImage): String? = SheetOmr.decodeSingleQr(image)
}
