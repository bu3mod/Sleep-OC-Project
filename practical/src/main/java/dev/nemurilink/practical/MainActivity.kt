package dev.nemurilink.practical

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * Sleep-OC v27.3 — iOS 18-style, always dark.
 * Framework Views only (no AndroidX, no dependencies).
 * Tabs: 睡眠 / 記録 / 設定. The morning read result is merged into
 * the sleep tab (no separate screen). All data stays on this phone;
 * there is no server connection.
 */
class MainActivity : Activity(), NfcAdapter.ReaderCallback {

    private var nfcAdapter: NfcAdapter? = null
    @Volatile private var busy = false
    private var statusView: TextView? = null
    private var progressView: LinearProgressView? = null
    private lateinit var ios: Ios18
    private var currentTab = UiLogic.Tab.SLEEP
    private var showingDetail = false
    private var showingAbout = false
    private var state: History.State = History.State()

    /** One-line notice/error shown on the sleep tab (read result). */
    private var homeNotice: String? = null
    private var homeError: String? = null

    private val historyFile: File get() = File(filesDir, "records.json")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReport.install(filesDir)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        ios = Ios18(this)
        // NOTE: do not touch window.insetsController here. Before
        // setContentView the decor view does not exist yet and
        // PhoneWindow.getInsetsController() NPEs on mDecor
        // (v27.2 crash-on-open). screen() applies the chrome after
        // setContentView.
        state = loadHistory()
        showHome()
        handleIntent(intent)
    }

    /** Always dark regardless of the system setting (bright screens
     *  hurt right after waking). Styles are dark-only too. */
    private fun applyAlwaysDarkChrome() {
        // Defensive: chrome styling must never crash the app, even
        // if called before the decor view exists.
        runCatching {
        window.statusBarColor = IosColors.background
        window.navigationBarColor = IosColors.background
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                window.decorView.systemUiVisibility and
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and
                    View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        }
    }

    @Deprecated("framework back")
    override fun onBackPressed() {
        when {
            showingDetail -> showRecords()
            showingAbout -> showSettings()
            currentTab != UiLogic.Tab.SLEEP -> showHome()
            else -> super.onBackPressed()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        @Suppress("DEPRECATION")
        val tag = intent?.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG) ?: return
        onTagDiscovered(tag)
    }

    override fun onResume() {
        super.onResume()
        nfcAdapter?.enableReaderMode(
            this, this,
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            null
        )
    }

    override fun onPause() {
        nfcAdapter?.disableReaderMode(this)
        super.onPause()
    }

    // ---- NFC read -------------------------------------------------------

    override fun onTagDiscovered(tag: Tag?) {
        if (tag == null || busy) return
        busy = true
        homeNotice = null
        homeError = null
        vibrateDetect()
        runOnUiThread {
            showHome()
            progressView?.visibility = View.VISIBLE
            progressView?.fraction = 0.02f
            setStatus("読み取り中… 離さないでください")
        }
        Thread {
            try {
                val read = DeviceReader { msg ->
                    runOnUiThread {
                        val f = UiLogic.progressFraction(msg)
                        if (f != null) {
                            progressView?.fraction = f
                            setStatus("読み取り中… 離さないでください")
                        } else {
                            setStatus("読み取り中… 離さないでください")
                        }
                    }
                }.read(tag)
                val parsed = SleepRecords.parse(read.data, read.valid, 0)
                if (parsed.recordsNewestFirst.isEmpty()) {
                    throw IllegalStateException("no records")
                }
                state = History.State(
                    recordsNewestFirst = History.merge(
                        state.recordsNewestFirst, parsed.recordsNewestFirst
                    ),
                    setting = parsed.setting ?: state.setting,
                    lastReadMillis = System.currentTimeMillis()
                )
                saveHistory()
                vibrateSuccess()
                runOnUiThread {
                    busy = false
                    // Morning result merged into the sleep tab.
                    homeNotice = "読み取りました（${read.durationMs / 1000}秒）"
                    showHome()
                }
            } catch (e: Exception) {
                vibrateFail()
                runOnUiThread {
                    busy = false
                    homeError =
                        "読み取れませんでした。本体を密着させたまま、もう一度かざしてください"
                    showHome()
                }
            } finally {
                busy = false
            }
        }.start()
    }

    private fun setStatus(msg: String) {
        statusView?.text = msg
    }

    // Short haptics: detect 10ms, success double-short, fail longer.
    private fun vibratePattern(timings: LongArray) {
        runCatching {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createWaveform(timings, -1))
        }
    }

    private fun vibrateDetect() = vibratePattern(longArrayOf(0, 10))
    private fun vibrateSuccess() = vibratePattern(longArrayOf(0, 30, 60, 30))
    private fun vibrateFail() = vibratePattern(longArrayOf(0, 120))

    // ---- persistence ------------------------------------------------------

    private fun loadHistory(): History.State =
        runCatching {
            if (historyFile.exists()) History.fromJson(historyFile.readText())
            else History.State()
        }.getOrDefault(History.State())

    private fun saveHistory() {
        runCatching { historyFile.writeText(History.toJson(state)) }
    }

    // ---- UI helpers -------------------------------------------------------

    private fun dp(v: Int): Int = ios.dp(v)

    private fun screen(content: LinearLayout, tab: UiLogic.Tab = currentTab) {
        currentTab = tab
        showingDetail = false
        showingAbout = false
        val scroll = ScrollView(this).apply {
            setBackgroundColor(IosColors.background)
            isFillViewport = true
        }
        content.setPadding(dp(16), dp(12), dp(16), dp(24))
        scroll.addView(content)
        val scaffold = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(IosColors.background)
        }
        scaffold.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        scaffold.addView(ios.tabBar(tab) { selected ->
            if (!busy) when (selected) {
                UiLogic.Tab.SLEEP -> showHome()
                UiLogic.Tab.RECORDS -> showRecords()
                UiLogic.Tab.SETTINGS -> showSettings()
            }
        })
        setContentView(scaffold)
        applyAlwaysDarkChrome()
    }

    private val dateFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPAN)
    private val dateYearFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年M月d日（E）", Locale.JAPAN)

    /** Hero duration: 44sp semibold tabular, units 17sp. */
    private fun heroDuration(minutes: Long?): LinearLayout {
        val row = ios.row().apply {
            gravity = android.view.Gravity.BOTTOM
            setPadding(0, dp(2), 0, dp(2))
        }
        if (minutes == null) {
            row.addView(ios.text("-", 44f, 600))
            return row
        }
        val h = minutes / 60
        val m = minutes % 60
        if (h > 0) {
            row.addView(ios.text("$h", 44f, 600))
            row.addView(ios.text("時間", 17f, 400, IosColors.secondaryLabel).apply {
                setPadding(dp(2), 0, dp(6), dp(8))
            })
            row.addView(ios.text("$m", 44f, 600))
            row.addView(ios.text("分", 17f, 400, IosColors.secondaryLabel).apply {
                setPadding(dp(2), 0, 0, dp(8))
            })
        } else {
            row.addView(ios.text("$m", 44f, 600))
            row.addView(ios.text("分", 17f, 400, IosColors.secondaryLabel).apply {
                setPadding(dp(2), 0, 0, dp(8))
            })
        }
        return row
    }

    private fun timesRow(r: SleepRecords.SleepRecord): LinearLayout {
        val row = ios.row().apply { setPadding(0, dp(12), 0, 0) }
        fun cell(label: String, dt: LocalDateTime?): LinearLayout {
            val c = ios.column()
            c.addView(ios.caption(label))
            c.addView(ios.body(UiLogic.timeLabel(dt)))
            c.layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
            return c
        }
        row.addView(cell("就床", r.bedIn))
        row.addView(cell("入眠", r.sleep))
        row.addView(cell("起床", r.wakeup))
        row.addView(cell("離床", r.bedOut))
        return row
    }

    /** Latest-night card (also reused on detail). */
    private fun latestCard(
        r: SleepRecords.SleepRecord,
        prev: SleepRecords.SleepRecord?,
        heading: String,
        chevron: Boolean,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val card = if (onClick != null) ios.pressableCard(onClick) else ios.card()
        val top = ios.row()
        top.addView(ios.footnote(heading))
        top.addView(ios.flexible())
        top.addView(ios.footnote(r.bedIn.format(dateFmt)))
        if (chevron) {
            top.addView(ios.text("›", 20f, 400, IosColors.secondaryLabel).apply {
                setPadding(dp(8), 0, 0, dp(2))
            })
        }
        card.addView(top)
        card.addView(heroDuration(r.sleepingMinutes))
        UiLogic.diffLabel(r.sleepingMinutes, prev?.sleepingMinutes)?.let { diff ->
            card.addView(ios.subhead(diff))
        }
        card.addView(ios.hairline(insetDp = 0).apply {
            (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(12), 0, 0)
        })
        card.addView(timesRow(r))
        card.addView(ios.footnote(
            "アラーム ${r.alarmLabel()} ・ スヌーズ ${r.snoozeCount ?: "-"}回"
        ).apply { setPadding(0, dp(10), 0, 0) })
        if (onClick != null) {
            card.contentDescription =
                "${r.bedIn.format(dateFmt)}の夜、睡眠時間" +
                    "${SleepRecords.formatMinutes(r.sleepingMinutes)}、詳細を開く"
        }
        return card
    }

    private fun chartCard(): LinearLayout? {
        val records = state.recordsNewestFirst.take(14).reversed()
        if (records.isEmpty()) return null
        val card = ios.card()
        val header = ios.row()
        header.addView(ios.headline("睡眠時間"))
        header.addView(ios.flexible())
        header.addView(ios.footnote("直近${records.size}晩"))
        card.addView(header)
        val chart = SleepChartView(this, ios, records)
        val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
        val latest = records.last()
        chart.contentDescription =
            "直近${records.size}晩の睡眠時間。平均${SleepRecords.formatMinutes(avg)}。" +
                "最新は${latest.bedIn.format(dateFmt)}、" +
                SleepRecords.formatMinutes(latest.sleepingMinutes)
        card.addView(chart)
        return card
    }

    // ---- screens ----------------------------------------------------------

    private fun showHome() {
        val root = ios.column()
        root.addView(ios.largeTitle("睡眠"))
        homeNotice?.let {
            root.addView(ios.footnote(it).apply { setPadding(0, 0, 0, dp(8)) })
        }

        val latest = state.recordsNewestFirst.firstOrNull()
        if (latest != null) {
            val prev = state.recordsNewestFirst.getOrNull(1)
            root.addView(latestCard(latest, prev, "最新の夜", chevron = true) {
                showRecordDetail(latest)
            })
            chartCard()?.let { root.addView(it) }
        } else {
            val card = ios.card()
            card.addView(ios.headline("まだ記録がありません"))
            card.addView(ios.subhead(
                "本体をかざすと、ここに最新の夜が表示されます。"
            ).apply { setPadding(0, dp(6), 0, 0) })
            root.addView(card)
        }

        // Read status: one line + linear progress while reading.
        val statusText = when {
            busy -> "読み取り中… 離さないでください"
            homeError != null -> homeError!!
            nfcAdapter == null -> "この端末はNFCに対応していません"
            !nfcAdapter!!.isEnabled -> "NFCが無効です。設定でNFCを有効にしてください"
            else -> "本体をかざすと読み取ります"
        }
        statusView = ios.subhead(
            statusText,
            if (homeError != null && !busy) IosColors.destructive
            else IosColors.secondaryLabel
        ).apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }
        root.addView(statusView)
        val progress = LinearProgressView(this, ios).apply {
            fraction = if (busy) 0.02f else 0f
            visibility = if (busy) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), 0, dp(16), dp(8)) }
        }
        progressView = progress
        root.addView(progress)

        screen(root, UiLogic.Tab.SLEEP)
    }

    private fun showRecords() {
        val root = ios.column()
        root.addView(ios.largeTitle("記録"))
        val records = state.recordsNewestFirst
        if (records.isEmpty()) {
            root.addView(ios.subhead(
                "まだ記録がありません。睡眠タブで本体をかざしてください。"
            ).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
            root.addView(ios.subhead(
                "${records.size}晩 ・ 平均 ${SleepRecords.formatMinutes(avg)}"
            ).apply { setPadding(0, 0, 0, dp(16)) })
            chartCard()?.let { root.addView(it) }

            // Grouped list, sectioned by month.
            val byMonth = records.groupBy { it.bedIn.year * 100 + it.bedIn.monthValue }
            for ((_, monthRecords) in byMonth) {
                val first = monthRecords.first().bedIn
                root.addView(ios.sectionHeader("${first.year}年${first.monthValue}月"))
                val list = ios.groupedList()
                monthRecords.forEachIndexed { i, r ->
                    if (i > 0) list.addView(ios.hairline())
                    val rowContent = ios.column()
                    val topRow = ios.row()
                    topRow.addView(ios.headline(r.bedIn.format(dateFmt)))
                    topRow.addView(ios.flexible())
                    topRow.addView(ios.body(SleepRecords.formatMinutes(r.sleepingMinutes)))
                    topRow.addView(ios.text("›", 20f, 400, IosColors.secondaryLabel).apply {
                        setPadding(dp(8), 0, 0, dp(2))
                    })
                    rowContent.addView(topRow)
                    rowContent.addView(ios.subhead(
                        "${UiLogic.timeLabel(r.bedIn)} 就床 – ${UiLogic.timeLabel(r.bedOut)} 離床"
                    ).apply { setPadding(0, dp(2), 0, 0) })
                    val row = ios.row().apply {
                        minimumHeight = dp(64)
                        setPadding(dp(16), dp(10), dp(16), dp(10))
                        background = ios.pressableBackground(radiusDp = 0f).apply {
                            // rows sit inside the grouped card; keep the
                            // highlight square and let the card clip it
                        }
                        isClickable = true
                        isFocusable = true
                        contentDescription =
                            "${r.bedIn.format(dateFmt)}の夜、睡眠時間" +
                                "${SleepRecords.formatMinutes(r.sleepingMinutes)}、詳細を開く"
                        setOnClickListener { showRecordDetail(r) }
                    }
                    rowContent.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    row.addView(rowContent)
                    list.addView(row)
                }
                root.addView(list)
            }
        }
        screen(root, UiLogic.Tab.RECORDS)
    }

    private fun showRecordDetail(r: SleepRecords.SleepRecord) {
        val root = ios.column()
        root.addView(ios.textButton("‹ 記録") { showRecords() })
        root.addView(ios.text(r.bedIn.format(dateYearFmt) + "の夜", 22f, 700).apply {
            setPadding(0, dp(4), 0, dp(16))
        })

        val idx = state.recordsNewestFirst.indexOfFirst { it.bedIn == r.bedIn }
        val prev = if (idx >= 0) state.recordsNewestFirst.getOrNull(idx + 1) else null
        root.addView(latestCard(r, prev, "睡眠時間", chevron = false))

        root.addView(ios.sectionHeader("タイムライン"))
        val timeline = ios.groupedList()
        fun event(
            label: String, dt: LocalDateTime?, note: String, first: Boolean = false
        ) {
            if (!first) timeline.addView(ios.hairline())
            val row = ios.row().apply {
                minimumHeight = dp(52)
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            row.addView(ios.body(label))
            row.addView(ios.flexible())
            if (note.isNotEmpty()) {
                row.addView(ios.subhead(note).apply { setPadding(0, 0, dp(12), 0) })
            }
            row.addView(ios.body(UiLogic.timeLabel(dt)))
            timeline.addView(row)
        }
        event("就床", r.bedIn, "", first = true)
        event("入眠", r.sleep, "就床+${r.bedInToSleepMinutes ?: "-"}分")
        event("起床", r.wakeup, if (r.wakeup == null) "アラーム前に終了" else "最初の目覚め")
        event("離床", r.bedOut, "スヌーズ ${r.snoozeCount ?: "-"}回")
        root.addView(timeline)
        root.addView(ios.sectionFooter("睡眠時間は入眠から離床までです"))

        root.addView(ios.sectionHeader("この夜の設定"))
        val setting = ios.groupedList()
        setting.addView(ios.listRow("アラーム", r.alarmLabel()))
        setting.addView(ios.hairline())
        setting.addView(ios.listRow("スヌーズ間隔", "${r.snoozeIntervalMin ?: "-"}分"))
        setting.addView(ios.hairline())
        setting.addView(ios.listRow("アラーム鳴動", "${r.alarmSoundSec ?: "-"}秒"))
        setting.addView(ios.hairline())
        setting.addView(ios.listRow("スッキリ幅", "${r.sukkiriWindowMin ?: "-"}分"))
        root.addView(setting)

        screen(root, UiLogic.Tab.RECORDS)
        showingDetail = true
    }

    private fun showSettings() {
        val root = ios.column()
        root.addView(ios.largeTitle("設定"))
        root.addView(ios.spacer(8))

        root.addView(ios.sectionHeader("本体"))
        val device = ios.groupedList()
        val s = state.setting
        if (s == null) {
            device.addView(ios.subhead(
                "まだ読み取っていません。睡眠タブで本体をかざすと、" +
                    "アラーム設定がここに表示されます。"
            ).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) })
        } else {
            device.addView(ios.listRow("アラーム", s.alarmLabel()))
            device.addView(ios.hairline())
            device.addView(ios.listRow("スヌーズ間隔", "${s.snoozeIntervalMin ?: "-"}分"))
            device.addView(ios.hairline())
            device.addView(ios.listRow("アラーム鳴動", "${s.alarmSoundSec ?: "-"}秒"))
            device.addView(ios.hairline())
            device.addView(ios.listRow("スッキリ幅", "${s.sukkiriWindowMin ?: "-"}分"))
        }
        root.addView(device)
        state.lastReadMillis?.let {
            val label = SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.JAPAN).format(Date(it))
            root.addView(ios.sectionFooter("最後の読み取り: $label"))
        }

        root.addView(ios.sectionHeader("書き出し"))
        val export = ios.groupedList()
        if (state.recordsNewestFirst.isEmpty()) {
            export.addView(ios.subhead("書き出せる記録がまだありません。").apply {
                setPadding(dp(16), dp(12), dp(16), dp(12))
            })
        } else {
            export.addView(ios.listRow("CSVで書き出す", chevron = true) {
                shareFile(
                    "sleep-oc-records.csv", "text/csv",
                    SleepRecords.recordsCsv(state.recordsNewestFirst)
                )
            })
            export.addView(ios.hairline())
            export.addView(ios.listRow("JSONで書き出す", chevron = true) {
                shareFile(
                    "sleep-oc-records.json", "application/json",
                    SleepRecords.recordsJson(state.recordsNewestFirst, state.setting)
                )
            })
        }
        root.addView(export)

        val about = ios.groupedList()
        about.addView(ios.listRow("このアプリについて", chevron = true) { showAbout() })
        root.addView(about)
        root.addView(ios.sectionFooter(
            "記録はこの端末にのみ保存され、サーバには送信されません"
        ))

        screen(root, UiLogic.Tab.SETTINGS)
    }

    private fun showAbout() {
        val root = ios.column()
        root.addView(ios.textButton("‹ 設定") { showSettings() })
        root.addView(ios.text("このアプリについて", 22f, 700).apply {
            setPadding(0, dp(4), 0, dp(16))
        })
        val list = ios.groupedList()
        list.addView(ios.listRow("バージョン", "27.3"))
        list.addView(ios.hairline())
        list.addView(ios.listRow("保存中の記録", "${state.recordsNewestFirst.size}晩"))
        list.addView(ios.hairline())
        list.addView(ios.listRow("権限", "NFC / VIBRATE のみ"))
        root.addView(list)
        root.addView(ios.subhead(
            "Sleep-OCは、オムロン ねむり時間計 HSL-002C の" +
                "非公式アプリです。メーカーのサーバには一切接続しません" +
                "（INTERNET権限自体がありません）。\n\n" +
                "通信はNFC-Fのみで、機器メモリは読み取り専用です。" +
                "記録はこの端末の中だけに保存され、本体の保持件数" +
                "（14晩）を超えて蓄積できます。\n\n" +
                "画面は寝起きの眩しさを避けるため、常にダーク表示です。"
        ).apply { setPadding(dp(16), dp(8), dp(16), 0) })
        screen(root, UiLogic.Tab.SETTINGS)
        showingAbout = true
    }

    // ---- export sharing -----------------------------------------------------

    private fun shareFile(name: String, type: String, content: String) {
        runCatching {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, name)
            file.writeText(content)
            val uri = Uri.parse("content://dev.nemurilink.practical.share/${file.name}")
            val intent = Intent(Intent.ACTION_SEND).apply {
                this.type = type
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, name))
        }.onFailure {
            Toast.makeText(this, "共有できませんでした", Toast.LENGTH_LONG).show()
        }
    }
}
