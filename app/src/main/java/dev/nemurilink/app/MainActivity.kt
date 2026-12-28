package dev.nemurilink.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.TextureView
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Single-activity Japanese UI. Framework Views only (no AndroidX).
 * Screens: home / history / session detail / settings / log.
 */
class MainActivity : Activity(), NfcAdapter.ReaderCallback {

    private lateinit var store: SessionStore
    private var nfcAdapter: NfcAdapter? = null
    @Volatile private var busy = false
    private var statusView: TextView? = null
    private var scanner: CameraScanner? = null
    private var scanMode = "omr" // "omr" | "qr"
    @Volatile private var scanBusy = false
    private var lastQrAttemptMs = 0L
    private var liveLogView: TextView? = null
    private val liveLog = StringBuilder()
    private lateinit var m3: M3
    private var currentTab = UiLogic.Tab.HOME
    private var progressView: WavyProgressView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SessionStore(File(filesDir, "sessions"))
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        m3 = M3(this, M3Theme.from(this))
        window.statusBarColor = m3.theme.surface
        window.navigationBarColor = m3.theme.surfaceContainer
        showHome()
        handleIntent(intent)
    }

    @Deprecated("framework back")
    override fun onBackPressed() {
        if (currentTab != UiLogic.Tab.HOME) showHome() else super.onBackPressed()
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
        scanner?.stop()
        scanner = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                showScanner(scanMode)
            } else {
                Toast.makeText(
                    this, "カメラ権限がないため撮影できません。写真から読むか手入力を使ってください",
                    Toast.LENGTH_LONG
                ).show()
                showHome()
            }
        }
    }

    @Deprecated("framework activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            handlePickedImage(uri)
        }
    }

    companion object {
        private const val REQ_CAMERA = 41
        private const val REQ_PICK_IMAGE = 42
    }

    override fun onTagDiscovered(tag: Tag?) {
        if (tag == null || busy) return
        busy = true
        runOnUiThread {
            showHome()
            progressView?.active = true
            progressView?.fraction = 0.02f
            setStatus("機器を検出しました。通信中は離さないでください…")
            liveLog.clear()
            appendLiveLog("tag discovered")
        }
        Thread {
            try {
                val reader = DeviceReader(
                    settings = loadSettings(),
                    log = { line -> runOnUiThread { appendLiveLog(line) } },
                    progress = { msg ->
                        runOnUiThread {
                            setStatus(msg)
                            UiLogic.progressFraction(msg)?.let { f ->
                                progressView?.fraction = f
                            }
                        }
                    }
                )
                val read = reader.read(tag)
                val pending = loadPendingKnownAnswers()
                val session = if (pending.isEmpty) read
                    else read.copy(knownAnswers = pending)
                val previous = store.list()
                    .filter { !it.synthetic }
                    .maxByOrNull { it.timestampMillis }
                store.save(session)
                if (!pending.isEmpty) clearPendingKnownAnswers()
                vibrate()
                runOnUiThread {
                    progressView?.fraction = 1f
                    progressView?.active = false
                    showMorningResult(session, previous)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setStatus("エラー: ${e.message}")
                    appendLiveLog("ERROR ${e.javaClass.simpleName}: ${e.message}")
                    Toast.makeText(this, "読み取り失敗: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                busy = false
            }
        }.start()
    }

    // ---- settings -------------------------------------------------------

    private fun loadSettings(): DumpSettings {
        val p = getSharedPreferences("settings", Context.MODE_PRIVATE)
        // v1.6.0 migration: old defaults (4096 bytes / 32 chunk)
        // made a read take ~15 min. Reset range+chunk once to the
        // fast plan (1280 bytes / 128 chunk); user can re-select
        // the full 2048 dump in settings afterwards.
        val v16 = p.contains("settingsV16")
        val chunk = if (v16) p.getInt("chunkSize", ReadPlan.DEFAULT_CHUNK)
            else ReadPlan.DEFAULT_CHUNK
        return DumpSettings(
            startAddress = p.getInt("startAddress", 0),
            totalBytes = if (v16) p.getInt("totalBytes", ReadPlan.FAST_TOTAL_BYTES)
                else ReadPlan.FAST_TOTAL_BYTES,
            chunkSize = chunk,
            wordSize = p.getInt("wordSize", 1),
            headerSize = p.getInt("headerSize", 6),
            sendEndOk = p.getBoolean("sendEndOk", true)
        )
    }

    private fun saveSettings(s: DumpSettings) {
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("startAddress", s.startAddress)
            .putInt("totalBytes", s.totalBytes)
            .putInt("chunkSize", s.chunkSize)
            .putInt("wordSize", s.wordSize)
            .putInt("headerSize", s.headerSize)
            .putBoolean("sendEndOk", s.sendEndOk)
            .putBoolean("settingsV14", true)
            .putBoolean("settingsV16", true)
            .apply()
    }

    // ---- known answers / local config -----------------------------------

    private fun loadPendingKnownAnswers(): KnownAnswers {
        val p = getSharedPreferences("knownAnswers", Context.MODE_PRIVATE)
        return KnownAnswers.fromJson(p.getString("pending", "") ?: "")
    }

    private fun savePendingKnownAnswers(ka: KnownAnswers) {
        getSharedPreferences("knownAnswers", Context.MODE_PRIVATE).edit()
            .putString("pending", ka.toJson()).apply()
    }

    private fun clearPendingKnownAnswers() {
        getSharedPreferences("knownAnswers", Context.MODE_PRIVATE).edit()
            .remove("pending").apply()
    }

    private fun loadLocalConfigJson(): String {
        val p = getSharedPreferences("localConfig", Context.MODE_PRIVATE)
        val saved = p.getString("configJson", null) ?: return LocalParser.DEFAULT_CONFIG_JSON
        // v1.5.0 migration: a saved copy of the old UNCALIBRATED
        // default must not mask the calibrated layout. A genuinely
        // customised config (any calibrated/address-bearing one) is kept.
        val status = runCatching { LocalParser.parseConfig(saved).status }.getOrNull()
        return if (status == LocalParser.STATUS_UNCALIBRATED) LocalParser.DEFAULT_CONFIG_JSON else saved
    }

    private fun saveLocalConfigJson(json: String) {
        getSharedPreferences("localConfig", Context.MODE_PRIVATE).edit()
            .putString("configJson", json).apply()
    }

    // ---- UI helpers -----------------------------------------------------

    private fun dp(v: Int): Int = m3.dp(v)

    private fun text(s: String, size: Float = 15f, bold: Boolean = false, mono: Boolean = false): TextView =
        m3.text(s, size, bold, mono = mono).apply {
            setPadding(dp(4), dp(3), dp(4), dp(3))
        }

    private fun button(label: String, onClick: () -> Unit): Button =
        m3.tonalButton(label, onClick)

    private fun filledButton(label: String, onClick: () -> Unit): Button =
        m3.filledButton(label, onClick)

    private fun outlinedButton(label: String, onClick: () -> Unit): Button =
        m3.outlinedButton(label, onClick)

    /**
     * Screen scaffold: scrollable content + M3 bottom navigation bar.
     * [tab] highlights the owning tab for sub-screens.
     */
    private fun screen(content: LinearLayout, tab: UiLogic.Tab = currentTab) {
        currentTab = tab
        val scroll = ScrollView(this).apply {
            setBackgroundColor(m3.theme.surface)
            isFillViewport = true
        }
        content.setPadding(dp(20), dp(20), dp(20), dp(28))
        scroll.addView(content)
        val scaffold = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(m3.theme.surface)
        }
        scaffold.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        scaffold.addView(m3.bottomNav(tab) { selected ->
            if (!busy) when (selected) {
                UiLogic.Tab.HOME -> showHome()
                UiLogic.Tab.RECORDS -> showHistory()
                UiLogic.Tab.PAPER -> showPaperHub()
                UiLogic.Tab.SETTINGS -> showSettingsHub()
            }
        })
        setContentView(scaffold)
        m3.enter(content)
    }

    private fun column(): LinearLayout =
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    /** Latest parsed records across saved sessions (newest session first). */
    private fun latestParsed(): Pair<Session, SleepRecords.Parsed>? {
        for (session in store.list().sortedByDescending { it.timestampMillis }) {
            val parsed = SleepRecords.parse(
                session.dumpBytes(), session.validArray(), session.dumpBaseAddress
            )
            if (parsed.recordsNewestFirst.isNotEmpty()) return session to parsed
        }
        return null
    }

    private fun recordCard(
        r: SleepRecords.SleepRecord,
        fill: Int,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val t = m3.theme
        val card = m3.card(
            fill,
            radii = floatArrayOf(32f, 16f, 32f, 16f),
            paddingDp = 18
        )
        val top = m3.row()
        top.addView(m3.text(
            "${r.bedIn.year}/${UiLogic.dateLabelShort(r.bedIn)}",
            15f, bold = true
        ))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(m3.chip(
            SleepRecords.formatMinutes(r.sleepingMinutes),
            t.primaryContainer, t.onPrimaryContainer
        ))
        card.addView(top)
        card.addView(m3.body(
            "就床 ${UiLogic.timeLabel(r.bedIn)} → 入眠 ${UiLogic.timeLabel(r.sleep)}" +
                " → 起床 ${UiLogic.timeLabel(r.wakeup)} → 離床 ${UiLogic.timeLabel(r.bedOut)}",
            14f, color = t.onSurface
        ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) })
        card.addView(m3.body(
            "アラーム ${r.alarmLabel()}（${r.alarmKindLabel()}）" +
                " ・ スヌーズ ${r.snoozeCount ?: "-"}回" +
                " ・ 入眠まで ${SleepRecords.formatMinutes(r.bedInToSleepMinutes)}",
            13f
        ).apply { setPadding(dp(4), dp(2), dp(4), dp(6)) })
        card.addView(HourlyMovementChartView(this, m3, r.hourlyMovement(), compact = true))
        if (onClick != null) {
            card.isClickable = true
            card.isFocusable = true
            card.setOnClickListener { onClick() }
        }
        return card
    }

    private fun setStatus(msg: String) {
        statusView?.text = msg
    }

    private fun appendLiveLog(line: String) {
        liveLog.append(line).append("\n")
        liveLogView?.text = liveLog.toString()
    }

    private fun vibrate() {
        runCatching {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun copyToClipboard(label: String, content: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, content))
        Toast.makeText(this, "コピーしました", Toast.LENGTH_SHORT).show()
    }

    private fun shareText(subject: String, content: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, content)
        }
        startActivity(Intent.createChooser(intent, subject))
    }

    // ---- screens --------------------------------------------------------

    private fun showHome() {
        currentTab = UiLogic.Tab.HOME
        val t = m3.theme
        val root = column()

        // App bar: expressive title + moon mark
        val header = m3.row()
        header.addView(NavIconView(this, m3, UiLogic.Tab.RECORDS, t.primary, false))
        val titles = column().apply { setPadding(dp(10), 0, 0, 0) }
        titles.addView(m3.title("ねむりリンク", 26f))
        titles.addView(m3.body("HSL-002C 非公式 ・ サーバ接続なし", 13f))
        header.addView(titles)
        root.addView(header)
        root.addView(m3.spacer(14))

        // Hero: latest night
        val latest = latestParsed()
        val hero = m3.card(
            t.primaryContainer,
            radii = floatArrayOf(40f, 20f, 40f, 20f),
            paddingDp = 24
        )
        if (latest != null) {
            val (session, parsed) = latest
            val r = parsed.recordsNewestFirst.first()
            val prev = parsed.recordsNewestFirst.getOrNull(1)
            hero.addView(m3.text(
                "最新の夜 ・ ${r.bedIn.year}/${UiLogic.dateLabelShort(r.bedIn)}" +
                    if (session.synthetic) "（合成サンプル）" else "",
                14f, bold = true, color = t.onPrimaryContainer
            ))
            val (big, small) = UiLogic.heroDuration(r.sleepingMinutes)
            val durationRow = m3.row().apply { setPadding(0, dp(6), 0, dp(2)) }
            durationRow.addView(m3.display(big, 64f, t.onPrimaryContainer))
            if (small.isNotEmpty()) {
                durationRow.addView(m3.display(small, 34f, t.onPrimaryContainer).apply {
                    setPadding(dp(6), dp(18), 0, 0)
                })
            }
            hero.addView(durationRow)
            UiLogic.diffLabel(r.sleepingMinutes, prev?.sleepingMinutes)?.let { diff ->
                hero.addView(m3.chip(diff, t.tertiaryContainer, t.onTertiaryContainer).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(4), 0, dp(10)) }
                })
            }
            val times = m3.row()
            fun timeCell(label: String, value: String): LinearLayout {
                val cell = column()
                cell.addView(m3.body(label, 12f, color = t.onPrimaryContainer))
                cell.addView(m3.text(value, 19f, bold = true, color = t.onPrimaryContainer))
                cell.layoutParams = LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                return cell
            }
            times.addView(timeCell("就床", UiLogic.timeLabel(r.bedIn)))
            times.addView(timeCell("入眠", UiLogic.timeLabel(r.sleep)))
            times.addView(timeCell("起床", UiLogic.timeLabel(r.wakeup)))
            times.addView(timeCell("離床", UiLogic.timeLabel(r.bedOut)))
            hero.addView(times)
            hero.addView(m3.body(
                "アラーム ${r.alarmLabel()}（${r.alarmKindLabel()}）" +
                " ・ スヌーズ ${r.snoozeCount ?: "-"}回" +
                    (parsed.setting?.let { " ・ 本体アラーム ${it.alarmLabel()}" } ?: ""),
                13f, color = t.onPrimaryContainer
            ).apply { setPadding(dp(2), dp(10), dp(2), 0) })
            hero.isClickable = true
            hero.isFocusable = true
            hero.setOnClickListener { showRecordDetail(session, r) }
        } else {
            hero.addView(m3.text("まだ記録がありません", 18f, bold = true,
                color = t.onPrimaryContainer))
            hero.addView(m3.body(
                "下のボタンから本体をかざして読み取ると、ここに最新の夜が表示されます。",
                14f, color = t.onPrimaryContainer
            ).apply { setPadding(dp(2), dp(8), dp(2), 0) })
        }
        root.addView(hero)
        m3.enter(hero, 60)

        // Chart card
        if (latest != null) {
            val records = latest.second.recordsNewestFirst.reversed()
            val chartCard = m3.card(
                t.surfaceContainer,
                radii = floatArrayOf(20f, 36f, 20f, 36f),
                paddingDp = 20
            )
            chartCard.addView(m3.text(
                "睡眠時間の推移（直近${minOf(records.size, 14)}晩）", 16f, bold = true
            ))
            chartCard.addView(SleepChartView(this, m3, records))
            val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
            chartCard.addView(m3.body(
                "平均 ${SleepRecords.formatMinutes(avg)} ・ 棒＝睡眠時間（離床−入眠）" +
                    " ・ 下段は就床／離床時刻の推移",
                12f
            ))
            root.addView(chartCard)
            m3.enter(chartCard, 140)
        }

        // Read action card
        val readCard = m3.card(
            t.surfaceContainer,
            radii = floatArrayOf(36f, 36f, 20f, 20f),
            paddingDp = 20
        )
        val nfcState = when {
            nfcAdapter == null -> "NFC非対応の端末です"
            !nfcAdapter!!.isEnabled -> "NFCが無効です。端末設定で有効にしてください"
            else -> "NFC待機中"
        }
        readCard.addView(m3.row().apply {
            addView(m3.text("本体をかざして読み取る", 18f, bold = true))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(m3.chip(nfcState, t.secondaryContainer, t.onSecondaryContainer))
        })
        readCard.addView(m3.body(
            "スマホ背面のNFC位置に本体を密着させ、完了まで離さないでください。" +
                "通常読み取りは目安20秒ほどです。",
            13f
        ).apply { setPadding(dp(2), dp(8), dp(2), dp(4)) })
        val wavy = WavyProgressView(this, m3)
        wavy.fraction = if (busy) 0.05f else 0f
        wavy.active = busy
        progressView = wavy
        readCard.addView(wavy)
        statusView = m3.text(
            if (busy) "通信中…" else "待機中：機器をかざしてください",
            15f, bold = true, color = t.primary
        ).apply { setPadding(dp(2), dp(6), dp(2), dp(2)) }
        readCard.addView(statusView)
        root.addView(readCard)
        m3.enter(readCard, 220)

        // Morning / paper quick actions
        val pending = loadPendingKnownAnswers()
        root.addView(m3.sectionTitle("朝のルーティン"))
        root.addView(m3.tertiaryButton("紙シートを読み取る（カメラ撮影）") { startScan("omr") })
        root.addView(button("紙シートから手入力する") { showPaperTargetChooser() })
        root.addView(button(
            if (pending.isEmpty) "正解・メモを入力（ウェアラブル時刻など）"
            else "正解・メモ入力済み（次の読み取りに添付）— 編集"
        ) { showKnownAnswersForm(pending) { ka -> savePendingKnownAnswers(ka); showHome() } })
        if (!pending.isEmpty) {
            root.addView(m3.body(pending.summaryLines().joinToString("\n"), 13f)
                .apply { setPadding(dp(8), dp(6), dp(8), dp(6)) })
        }
        root.addView(outlinedButton("記録をすべて見る") { showHistory() })

        root.addView(m3.sectionTitle("このアプリについて"))
        root.addView(m3.body(
            "メーカー（オムロン／ウェルネスリンク）のサーバには一切接続しません" +
                "（INTERNET権限自体がありません）。通信はNFC-Fのみ、" +
                "機器メモリは読み取り専用です。",
            13f
        ).apply { setPadding(dp(8), 0, dp(8), dp(4)) })

        screen(root, UiLogic.Tab.HOME)
    }

    /** Morning result: new record + diff + next-step prompts. */
    private fun showMorningResult(session: Session, previous: Session?) {
        val t = m3.theme
        val root = column()
        root.addView(m3.title("おはようございます", 28f))
        root.addView(m3.body(
            "読み取り完了（${session.durationMs / 1000}秒）。履歴に保存しました。", 14f
        ).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) })

        val parsed = SleepRecords.parse(
            session.dumpBytes(), session.validArray(), session.dumpBaseAddress
        )
        val newest = parsed.recordsNewestFirst.firstOrNull()
        val prevNewest = previous?.let {
            SleepRecords.parse(it.dumpBytes(), it.validArray(), it.dumpBaseAddress)
                .recordsNewestFirst.firstOrNull()
        }
        if (newest != null) {
            val isNewNight = prevNewest == null || newest.bedIn != prevNewest.bedIn
            val hero = m3.card(
                t.primaryContainer,
                radii = floatArrayOf(40f, 20f, 40f, 20f),
                paddingDp = 24
            )
            hero.addView(m3.text(
                if (isNewNight) "新しい夜の記録" else "最新の夜（前回と同じ記録）",
                14f, bold = true, color = t.onPrimaryContainer
            ))
            val (big, small) = UiLogic.heroDuration(newest.sleepingMinutes)
            val row = m3.row().apply { setPadding(0, dp(6), 0, dp(2)) }
            row.addView(m3.display(big, 64f, t.onPrimaryContainer))
            if (small.isNotEmpty()) {
                row.addView(m3.display(small, 34f, t.onPrimaryContainer).apply {
                    setPadding(dp(6), dp(18), 0, 0)
                })
            }
            hero.addView(row)
            val diffBase = if (isNewNight) prevNewest?.sleepingMinutes
                else parsed.recordsNewestFirst.getOrNull(1)?.sleepingMinutes
            UiLogic.diffLabel(newest.sleepingMinutes, diffBase)?.let { diff ->
                hero.addView(m3.chip(diff, t.tertiaryContainer, t.onTertiaryContainer).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(4), 0, dp(10)) }
                })
            }
            hero.addView(m3.body(
                "就床 ${UiLogic.timeLabel(newest.bedIn)} ・ 入眠 ${UiLogic.timeLabel(newest.sleep)}" +
                    " ・ 起床 ${UiLogic.timeLabel(newest.wakeup)} ・ 離床 ${UiLogic.timeLabel(newest.bedOut)}" +
                    "\nアラーム ${newest.alarmLabel()} ・ スヌーズ ${newest.snoozeCount ?: "-"}回",
                14f, color = t.onPrimaryContainer
            ))
            root.addView(hero)
            m3.enter(hero, 60)
        } else {
            root.addView(m3.body("校正済みレイアウトで記録が見つかりませんでした。詳細を確認してください。"))
        }

        root.addView(m3.sectionTitle("次にやること（任意）"))
        root.addView(m3.tertiaryButton("紙シートを読み取る") { startScan("omr") })
        root.addView(button("紙シートから手入力する") {
            showPaperEntryForm(session.knownAnswers, "paper-manual", null) { ka ->
                val updated = session.copy(knownAnswers = ka)
                store.save(updated)
                showDetail(updated)
            }
        })
        root.addView(button("ウェアラブルの時刻をメモする") {
            showKnownAnswersForm(session.knownAnswers) { ka ->
                val updated = session.copy(knownAnswers = ka)
                store.save(updated)
                showDetail(updated)
            }
        })
        root.addView(filledButton("記録の詳細を見る") { showDetail(session) })
        root.addView(outlinedButton("ホームへ") { showHome() })
        screen(root, UiLogic.Tab.RECORDS)
    }

    private fun showPaperHub() {
        val t = m3.theme
        val root = column()
        root.addView(m3.title("紙シート", 28f))
        root.addView(m3.body(
            "寝る前はスマホなしで紙のマスを塗り、翌日に撮影・手入力・QRで取り込みます。" +
                "カメラ権限は読み取りボタンを押したときだけ要求します。",
            14f
        ).apply { setPadding(dp(4), dp(6), dp(4), dp(12)) })
        val pending = loadPendingKnownAnswers()
        root.addView(m3.tertiaryButton("紙シートを読み取る（カメラ撮影）") { startScan("omr") })
        root.addView(button("紙シートから入力（手入力・翌日）") { showPaperTargetChooser() })
        root.addView(button("QRコードを読み取る（カメラ）") { startScan("qr") })
        root.addView(button("写真から読み取る（シート／QR）") { pickImage() })
        root.addView(m3.sectionTitle("シートを用意する"))
        root.addView(button("紙シートPDFを印刷（A4・100%）") { printPaperSheet() })
        root.addView(button("紙シートPDFを共有") { sharePaperSheet() })
        if (!pending.isEmpty) {
            root.addView(m3.sectionTitle("入力済みの正解"))
            root.addView(m3.body(pending.summaryLines().joinToString("\n"), 13f)
                .apply { setPadding(dp(8), dp(4), dp(8), dp(6)) })
            root.addView(button("正解をQRで表示・共有") { showQrExport(pending) })
        }
        root.addView(m3.card(t.surfaceContainer, paddingDp = 18).apply {
            addView(m3.text("書き方のコツ", 16f, bold = true))
            addView(m3.body(
                "・わからない項目は「不明」マスを塗る（空欄と区別できます）\n" +
                    "・就床時刻はSLEEP表示の時刻、起床は測定終了の時刻\n" +
                    "・読み取れなくても翌日の手入力で取り込めます",
                13f
            ).apply { setPadding(dp(2), dp(8), dp(2), 0) })
        })
        screen(root, UiLogic.Tab.PAPER)
    }

    private fun showSettingsHub() {
        val root = column()
        root.addView(m3.title("設定", 28f))
        root.addView(m3.spacer(10))
        val pending = loadPendingKnownAnswers()
        root.addView(button(
            if (pending.isEmpty) "既知の正解を入力（校正用）"
            else "既知の正解を入力済み — 編集"
        ) { showKnownAnswersForm(pending) { ka -> savePendingKnownAnswers(ka); showSettingsHub() } })
        root.addView(button("ダンプ設定（範囲・チャンク）") { showSettings() })
        root.addView(button("ローカル解析設定（設定駆動パーサ）") { showLocalConfig() })
        root.addView(button("サンプルデータで表示確認（合成データ）") {
            val s = DeviceReader.syntheticSession()
            store.save(s)
            showDetail(s)
        })
        root.addView(m3.sectionTitle("通信ログ"))
        liveLogView = text(liveLog.toString().ifEmpty { "（まだログがありません）" }, 11f, mono = true)
        root.addView(m3.card(m3.theme.surfaceContainer, paddingDp = 16).apply {
            addView(liveLogView)
        })
        root.addView(button("ログをコピー") { copyToClipboard("NemuriLink log", liveLog.toString()) })
        root.addView(button("ログを共有") { shareText("NemuriLink log", liveLog.toString()) })
        root.addView(m3.sectionTitle("バージョン"))
        root.addView(m3.body(
            "ねむりリンク v1.8.0（Material 3 Expressive）\n" +
                "権限: NFC / VIBRATE / CAMERA のみ（INTERNETなし）",
            13f
        ).apply { setPadding(dp(8), 0, dp(8), 0) })
        screen(root, UiLogic.Tab.SETTINGS)
    }

    private fun showHistory() {
        val t = m3.theme
        val root = column()
        root.addView(m3.title("睡眠記録", 28f))
        val latest = latestParsed()
        if (latest == null) {
            root.addView(m3.body(
                "まだ読み取り履歴がありません。ホームで機器をかざしてください。", 14f
            ).apply { setPadding(dp(4), dp(10), dp(4), dp(10)) })
        } else {
            val (session, parsed) = latest
            val records = parsed.recordsNewestFirst
            val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
            root.addView(m3.body(
                "${records.size}晩 ・ 平均 ${SleepRecords.formatMinutes(avg)}" +
                    " ・ 最終読み取り ${session.dateLabel()}",
                14f
            ).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) })
            val chartCard = m3.card(
                t.surfaceContainer,
                radii = floatArrayOf(20f, 36f, 20f, 36f),
                paddingDp = 20
            )
            chartCard.addView(SleepChartView(this, m3, records.reversed()))
            root.addView(chartCard)
            records.forEachIndexed { i, r ->
                val fill = when (i % 3) {
                    0 -> t.surfaceContainer
                    1 -> t.secondaryContainer
                    else -> t.tertiaryContainer
                }
                val card = recordCard(r, fill) { showRecordDetail(session, r) }
                root.addView(card)
                m3.enter(card, (i * 50).toLong().coerceAtMost(400))
            }
            root.addView(m3.spacer(8))
            root.addView(button("睡眠記録CSVを共有") {
                shareText("NemuriLink ${session.id}-records.csv", SleepRecords.recordsCsv(parsed))
            })
            root.addView(button("睡眠記録JSONを共有") {
                shareText("NemuriLink ${session.id}-records.json", SleepRecords.recordsJson(parsed))
            })
        }
        root.addView(m3.sectionTitle("読み取り履歴（セッション）"))
        val sessions = store.list()
        if (sessions.isEmpty()) {
            root.addView(m3.body("まだありません。", 14f))
        }
        for (s in sessions) {
            val parsedCount = SleepRecords.parse(
                s.dumpBytes(), s.validArray(), s.dumpBaseAddress
            ).recordsNewestFirst.size
            root.addView(outlinedButton(
                s.dateLabel() + if (s.synthetic) " [合成サンプル]" else "" +
                    "\n記録 ${parsedCount}晩 ・ ダンプ ${s.dumpBytes().size} bytes" +
                    (s.productIndexHex?.let { "\n機器ID: $it" } ?: "")
            ) { showDetail(s) })
        }
        screen(root, UiLogic.Tab.RECORDS)
    }


    /** Single-night detail: hero duration, timeline, movement strip. */
    private fun showRecordDetail(session: Session, r: SleepRecords.SleepRecord) {
        val t = m3.theme
        val root = column()
        root.addView(m3.title(
            "${r.bedIn.year}/${UiLogic.dateLabelShort(r.bedIn)} の夜", 28f
        ))
        root.addView(m3.spacer(10))

        val hero = m3.card(
            t.primaryContainer,
            radii = floatArrayOf(40f, 20f, 40f, 20f),
            paddingDp = 24
        )
        hero.addView(m3.text("睡眠時間（離床−入眠）", 14f, bold = true,
            color = t.onPrimaryContainer))
        val (big, small) = UiLogic.heroDuration(r.sleepingMinutes)
        val row = m3.row().apply { setPadding(0, dp(6), 0, dp(4)) }
        row.addView(m3.display(big, 64f, t.onPrimaryContainer))
        if (small.isNotEmpty()) {
            row.addView(m3.display(small, 34f, t.onPrimaryContainer).apply {
                setPadding(dp(6), dp(18), 0, 0)
            })
        }
        hero.addView(row)
        hero.addView(m3.body(
            "入眠まで ${SleepRecords.formatMinutes(r.bedInToSleepMinutes)}" +
                " ・ 起床まで ${SleepRecords.formatMinutes(r.sleepToWakeMinutes)}" +
                " ・ 起床後 ${SleepRecords.formatMinutes(r.wakeToBedOutMinutes)}",
            13f, color = t.onPrimaryContainer
        ))
        root.addView(hero)
        m3.enter(hero, 60)

        val timeline = m3.card(t.surfaceContainer, paddingDp = 20)
        timeline.addView(m3.text("タイムライン", 16f, bold = true))
        fun event(label: String, dt: java.time.LocalDateTime?, note: String) {
            val line = m3.row().apply { setPadding(dp(2), dp(10), dp(2), dp(2)) }
            line.addView(m3.text("●", 14f, bold = true, color = t.primary))
            line.addView(m3.text(
                "  ${UiLogic.timeLabel(dt)}  $label", 17f, bold = true
            ))
            line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            line.addView(m3.body(note, 13f))
            timeline.addView(line)
        }
        event("就床", r.bedIn, "SLEEP開始")
        event("入眠", r.sleep, "就床+${r.bedInToSleepMinutes ?: "-"}分")
        event("起床", r.wakeup, if (r.wakeup == null) "アラーム前に終了" else "最初の目覚め")
        event("離床・測定終了", r.bedOut, "スヌーズ ${r.snoozeCount ?: "-"}回")
        root.addView(timeline)

        val movement = m3.card(
            t.tertiaryContainer,
            radii = floatArrayOf(20f, 36f, 20f, 36f),
            paddingDp = 20
        )
        movement.addView(m3.text("時間ごとの体動カウント", 16f, bold = true,
            color = t.onTertiaryContainer))
        movement.addView(m3.spacer(10))
        movement.addView(HourlyMovementChartView(this, m3, r.hourlyMovement()))
        movement.addView(m3.body(
            "時刻（時）ごとのカウントです（2026-12-28 昼寝実験で確定）。" +
                "カウントの単位は未確定のため、寝返り回数ではありません。",
            12f, color = t.onTertiaryContainer
        ).apply { setPadding(dp(2), dp(10), dp(2), 0) })
        root.addView(movement)

        val setting = m3.card(t.secondaryContainer, paddingDp = 20)
        setting.addView(m3.text("この夜の設定", 16f, bold = true,
            color = t.onSecondaryContainer))
        setting.addView(m3.body(
            "アラーム ${r.alarmLabel()}（${r.alarmKindLabel()}）" +
                "\n鳴動候補 ${r.alarmSoundSec ?: "-"}秒" +
                " ・ スヌーズ間隔候補 ${r.snoozeIntervalMin ?: "-"}分" +
                " ・ スッキリ幅候補 ${r.sukkiriWindowMin ?: "-"}分",
            14f, color = t.onSecondaryContainer
        ).apply { setPadding(dp(2), dp(8), dp(2), 0) })
        root.addView(setting)

        root.addView(m3.spacer(8))
        root.addView(filledButton("記録一覧へ戻る") { showHistory() })
        root.addView(button("この読み取りの詳細（ダンプ・共有）") { showDetail(session) })
        root.addView(outlinedButton("ホームへ") { showHome() })
        screen(root, UiLogic.Tab.RECORDS)
    }

    private fun showDetail(session: Session) {
        val root = column()
        root.addView(m3.title("読み取り詳細", 28f))
        root.addView(m3.spacer(8))
        root.addView(button("記録へ戻る") { showHistory() })
        root.addView(outlinedButton("ホームへ戻る") { showHome() })
        root.addView(text(
            "日時: ${session.dateLabel()}\n" +
                "合成データ: ${if (session.synthetic) "はい（実機データではありません）" else "いいえ"}\n" +
                "システムコード: ${session.systemCode?.let { "0x%04X".format(it) } ?: "-"}\n" +
                "IDm: ${session.idmHex ?: "-"}\n" +
                "機器ID（product index）: ${session.productIndexHex ?: "-"}\n" +
                "ダンプ: ${session.dumpBytes().size} bytes (base 0x${session.dumpBaseAddress.toString(16)})",
            14f
        ))

        // Calibrated HSL-002C records (v1.5.0, see SleepRecords.kt).
        val parsed = SleepRecords.parse(session.dumpBytes(), session.validArray(), session.dumpBaseAddress)
        root.addView(text("睡眠記録（校正済み解析）", 17f, bold = true))
        parsed.setting?.let { st ->
            root.addView(text(
                "本体設定: アラーム ${st.alarmLabel()}" +
                    " / 設定日時候補 ${SleepRecords.formatDateTime(st.settingDatetime)}" +
                    " / 状態日時候補 ${SleepRecords.formatDateTime(st.statusDatetime)}" +
                    "\nアラーム種類 ${st.alarmKindLabel()} / 鳴動候補 ${st.alarmSoundSec ?: "-"}秒" +
                    " / スヌーズ間隔候補 ${st.snoozeIntervalMin ?: "-"}分" +
                    " / スッキリ幅候補 ${st.sukkiriWindowMin ?: "-"}分",
                13f
            ))
        }
        for (w in parsed.warnings) root.addView(text("・$w", 12f))
        if (parsed.recordsNewestFirst.isEmpty()) {
            root.addView(text("校正済みレイアウトで記録が見つかりませんでした。", 13f))
        }
        parsed.recordsNewestFirst.forEachIndexed { i, r ->
            val fill = when (i % 3) {
                0 -> m3.theme.surfaceContainer
                1 -> m3.theme.secondaryContainer
                else -> m3.theme.tertiaryContainer
            }
            val card = recordCard(r, fill)
            card.addView(m3.body(
                "睡眠時間 ${SleepRecords.formatMinutes(r.sleepingMinutes)}" +
                    "（入眠まで ${SleepRecords.formatMinutes(r.bedInToSleepMinutes)}" +
                    " / 起床まで ${SleepRecords.formatMinutes(r.sleepToWakeMinutes)}" +
                    " / 起床後 ${SleepRecords.formatMinutes(r.wakeToBedOutMinutes)}）" +
                    "\nスッキリ幅候補 ${r.sukkiriWindowMin ?: "-"}分" +
                    " ・ 上のグラフは時間ごとの体動カウント（単位未確定）",
                12f
            ).apply { setPadding(dp(4), dp(8), dp(4), 0) })
            root.addView(card)
        }
        if (parsed.recordsNewestFirst.isNotEmpty()) {
            root.addView(button("睡眠記録CSVを共有") {
                shareText("NemuriLink ${session.id}-records.csv", SleepRecords.recordsCsv(parsed))
            })
            root.addView(button("睡眠記録JSONを共有") {
                shareText("NemuriLink ${session.id}-records.json", SleepRecords.recordsJson(parsed))
            })
        }

        root.addView(text("推定された睡眠記録候補（未検証）", 17f, bold = true))
        val candidates = session.candidates()
        if (candidates.isEmpty()) {
            root.addView(text(
                "日時らしい並びが見つかりませんでした。ダンプとログを共有してもらえれば解析を進められます。"
            ))
        }
        for ((index, c) in candidates.withIndex()) {
            root.addView(text(
                "候補${index + 1}（offset ${c.offset}, ${c.encoding}）\n" +
                    "  開始候補: ${c.start?.format() ?: "-"}\n" +
                    "  終了候補: ${c.end?.format() ?: "-"}\n" +
                    "  間隔: ${c.durationMinutes?.let { "${it / 60}時間${it % 60}分" } ?: "-"}\n" +
                    "  ${c.note}\n" +
                    "  周辺hex: ${c.contextHex}",
                13f, mono = true
            ))
        }
        val runs = HeuristicParser.smallValueRuns(session.dumpBytes(), session.validArray())
        if (runs.isNotEmpty()) {
            root.addView(text(
                "小さい値の連続領域（寝返り等の区間データ候補）: " +
                    runs.joinToString(", ") { "offset ${it.first}..${it.last} (${it.last - it.first + 1} bytes)" },
                13f
            ))
        }

        root.addView(text("既知の正解（校正用）", 17f, bold = true))
        if (session.knownAnswers.isEmpty) {
            root.addView(text("未入力です。本体表示の睡眠時間・アラーム時刻などを入れると、ダンプ解析の校正に使えます。", 13f))
        } else {
            root.addView(text(session.knownAnswers.summaryLines().joinToString("\n"), 13f))
        }
        root.addView(button("既知の正解を入力・編集") {
            showKnownAnswersForm(session.knownAnswers) { ka ->
                val updated = session.copy(knownAnswers = ka)
                store.save(updated)
                showDetail(updated)
            }
        })
        root.addView(button("紙シートから入力・編集（このダンプに添付）") {
            showPaperEntryForm(session.knownAnswers, "paper-manual", null) { ka ->
                val updated = session.copy(knownAnswers = ka)
                store.save(updated)
                showDetail(updated)
            }
        })
        if (!session.knownAnswers.isEmpty) {
            root.addView(button("この正解をQRで表示・共有") {
                showQrExport(session.knownAnswers)
            })
        }

        root.addView(text("ローカル解析（設定駆動パーサ）", 17f, bold = true))
        val localResult = runCatching { session.localParse(loadLocalConfigJson()) }
        localResult.onSuccess { r ->
            root.addView(text("設定ステータス: ${r.status}", 13f, bold = true))
            for (w in r.warnings) root.addView(text("・$w", 12f))
            for (rec in r.records) {
                root.addView(text(
                    "記録${rec.recordIndex} (addr ${rec.address}): " +
                        rec.values.entries.joinToString(", ") { "${it.key}=${it.value}" },
                    12f, mono = true
                ))
            }
        }.onFailure { e ->
            root.addView(text("ローカル解析設定エラー: ${e.message}", 13f))
        }
        root.addView(button("ローカル解析設定を開く") { showLocalConfig() })

        val previous = store.list().filter { it.id != session.id && it.timestampMillis < session.timestampMillis }
            .maxByOrNull { it.timestampMillis }
        if (previous != null) {
            root.addView(button("前回のダンプと比較（差分）") { showDiff(previous, session) })
        }

        root.addView(button("JSONを共有") { shareText("NemuriLink ${session.id}.json", session.toJson(loadLocalConfigJson())) })
        root.addView(button("JSONをコピー") { copyToClipboard("NemuriLink json", session.toJson(loadLocalConfigJson())) })
        root.addView(button("推定候補CSVを共有") { shareText("NemuriLink ${session.id}.csv", session.candidatesCsv()) })
        root.addView(button("ログを共有") { shareText("NemuriLink log ${session.id}", session.log) })
        root.addView(button("ログをコピー") { copyToClipboard("NemuriLink log", session.log) })
        root.addView(button("この履歴を削除") {
            store.delete(session.id)
            Toast.makeText(this, "削除しました", Toast.LENGTH_SHORT).show()
            showHistory()
        })

        root.addView(text("メモリダンプ（hex）", 16f, bold = true))
        root.addView(text(
            Hex.dump(session.dumpBytes(), session.validArray(), session.dumpBaseAddress),
            10f, mono = true
        ))
        root.addView(text("通信ログ", 16f, bold = true))
        root.addView(text(session.log, 10f, mono = true))
        screen(root, UiLogic.Tab.RECORDS)
    }

    private fun showKnownAnswersForm(initial: KnownAnswers, onSave: (KnownAnswers) -> Unit) {
        val root = column()
        root.addView(m3.title("既知の正解（校正用）", 26f))
        root.addView(text(
            "本体の表示や分かっている値をそのまま書いてください（空欄可）。" +
                "わからない項目は「不明」にチェックしてください（空欄＝未入力と区別します）。" +
                "かざす前に入力しておくと、次の読み取りダンプに自動で添付されます。" +
                "この「正解」とダンプを突き合わせて、記録形式を確定します。",
            13f
        ))
        val unknownChecks = mutableMapOf<String, CheckBox>()
        fun field(
            label: String, value: String, hint: String, key: String? = null
        ): EditText {
            root.addView(text(label, 14f, bold = true))
            val e = EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 15f
            }
            root.addView(e)
            if (key != null) {
                val cb = CheckBox(this).apply {
                    text = "不明（わからない）"
                    isChecked = initial.isUnknown(key)
                }
                unknownChecks[key] = cb
                root.addView(cb)
            }
            return e
        }
        val clock = field("本体表示の現在時刻", initial.deviceClock, "例: 17:05", "deviceClock")
        val duration = field("本体表示の直近の睡眠時間", initial.latestSleepDuration, "例: 6:42", "latestSleepDuration")
        val alarm = field("アラーム時刻", initial.alarmTime, "例: 7:00", "alarmTime")
        val bed = field("就床時刻", initial.bedtime, "例: 12/26 23:40", "bedtime")
        val wake = field("起床時刻", initial.wakeTime, "例: 12/27 6:50", "wakeTime")
        val nights = field("記録されている夜の数", initial.nightsStored, "例: 3", "nightsStored")
        val battery = field("電池交換日", initial.batteryChangeDate, "例: 2026-12-20", "batteryChangeDate")
        val notes = field("その他メモ", initial.notes, "例: 昨夜はスッキリアラームで起床")
        root.addView(button("保存") {
            fun v(e: EditText, key: String) =
                if (unknownChecks[key]?.isChecked == true) "" else e.text.toString()
            // keep unknown flags for fields not shown in this form
            val kept = initial.unknownFields.filter { it !in unknownChecks.keys }
            onSave(
                KnownAnswers.stamped(
                    v(clock, "deviceClock"), v(duration, "latestSleepDuration"),
                    v(alarm, "alarmTime"), v(bed, "bedtime"), v(wake, "wakeTime"),
                    v(nights, "nightsStored"), v(battery, "batteryChangeDate"),
                    notes.text.toString(),
                    sheetDate = initial.sheetDate, alarmType = initial.alarmType,
                    morningSleepDuration = initial.morningSleepDuration,
                    snoozeCount = initial.snoozeCount,
                    placement = initial.placement, source = initial.source,
                    unknownFields = kept + unknownChecks
                        .filterValues { it.isChecked }.keys
                )
            )
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
        })
        root.addView(button("戻る（保存しない）") { showHome() })
        screen(root)
    }

    private fun showLocalConfig() {
        val root = column()
        root.addView(m3.title("ローカル解析設定", 26f))
        root.addView(text(
            "メーカーサーバが配っていた product_info / protocol_conf とサーバ側解析を、" +
                "アプリ内の設定駆動パーサで置き換えるための設定です（サーバ通信なし）。\n" +
                "現在の HSL-002C 設定は UNCALIBRATED（未校正）で、アドレス等はプレースホルダ（null）です。" +
                "実機ダンプで確定したら CALIBRATED にして値を入れます。形式の説明は LocalParser.kt / SERVER_PROTOCOL.md 参照。",
            13f
        ))
        val status = runCatching { LocalParser.parseConfig(loadLocalConfigJson()).status }
            .getOrElse { "エラー: ${it.message}" }
        root.addView(text("現在のステータス: $status", 14f, bold = true))
        val editor = EditText(this).apply {
            setText(loadLocalConfigJson())
            textSize = 11f
            typeface = Typeface.MONOSPACE
            minLines = 18
        }
        root.addView(editor)
        root.addView(button("保存（検証してから）") {
            val json = editor.text.toString()
            runCatching { LocalParser.parseConfig(json) }
                .onSuccess {
                    saveLocalConfigJson(json)
                    Toast.makeText(this, "保存しました（${it.status}）", Toast.LENGTH_SHORT).show()
                    showLocalConfig()
                }
                .onFailure {
                    Toast.makeText(this, "設定エラー: ${it.message}", Toast.LENGTH_LONG).show()
                }
        })
        root.addView(button("初期値（UNCALIBRATED）に戻す") {
            saveLocalConfigJson(LocalParser.DEFAULT_CONFIG_JSON)
            showLocalConfig()
        })
        root.addView(button("設定をコピー") { copyToClipboard("NemuriLink local config", editor.text.toString()) })
        root.addView(button("戻る") { showHome() })
        screen(root)
    }

    private fun showDiff(older: Session, newer: Session) {
        val root = column()
        root.addView(m3.title("ダンプ差分", 26f))
        root.addView(text("旧: ${older.dateLabel()}\n新: ${newer.dateLabel()}", 13f))
        root.addView(text(
            "校正の使い方: かざす → 本体で1つだけ変える（または1晩寝る）→ もう一度かざす → " +
                "ここで変化したバイト領域を見る。",
            13f
        ))
        val result = DumpDiff.diff(older, newer)
        val summary = result.summary()
        root.addView(text(summary, 11f, mono = true))
        root.addView(button("差分を共有") { shareText("NemuriLink diff", summary) })
        root.addView(button("差分をコピー") { copyToClipboard("NemuriLink diff", summary) })
        root.addView(button("詳細へ戻る") { showDetail(newer) })
        screen(root)
    }

    private fun showSettings() {
        val s = loadSettings()
        val root = column()
        root.addView(m3.title("ダンプ設定", 26f))
        root.addView(text(
            "通常読み取り=1280バイト（記録・設定に必要な範囲、高速）。" +
                "フルダンプ=2048バイト（全メモリ、差分・校正用）。" +
                "総バイト数に 1280 か 2048 を入れて切り替えます。",
            13f
        ))

        fun field(label: String, value: String): EditText {
            root.addView(text(label, 14f, bold = true))
            val e = EditText(this).apply {
                setText(value)
                textSize = 15f
            }
            root.addView(e)
            return e
        }
        val startField = field("開始アドレス（16進）", s.startAddress.toString(16))
        val totalField = field("読み取り総バイト数（通常1280／フル2048）", s.totalBytes.toString())
        val chunkField = field("読み取りチャンク（16〜128、失敗時は自動縮小）", s.chunkSize.toString())
        val wordField = field("ワードサイズ（アドレス進み方の除数：1/2/4）", s.wordSize.toString())
        val headerField = field("応答ヘッダサイズ（通常6）", s.headerSize.toString())
        val endCheck = CheckBox(this).apply {
            text = "終了時に END OK フレームを送信する"
            isChecked = s.sendEndOk
        }
        root.addView(endCheck)

        root.addView(button("保存") {
            val newSettings = DumpSettings(
                startAddress = startField.text.toString().trim().toIntOrNull(16) ?: 0,
                totalBytes = (totalField.text.toString().trim().toIntOrNull() ?: ReadPlan.FAST_TOTAL_BYTES).coerceIn(16, 16384),
                chunkSize = (chunkField.text.toString().trim().toIntOrNull() ?: ReadPlan.DEFAULT_CHUNK).coerceIn(16, 128),
                wordSize = (wordField.text.toString().trim().toIntOrNull() ?: 1).coerceIn(1, 4),
                headerSize = (headerField.text.toString().trim().toIntOrNull() ?: 6).coerceIn(2, 32),
                sendEndOk = endCheck.isChecked
            )
            saveSettings(newSettings)
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
            showHome()
        })
        root.addView(button("初期値に戻す") {
            saveSettings(DumpSettings())
            showSettings()
        })
        root.addView(button("戻る") { showHome() })
        screen(root)
    }

    // ---- paper sheet / QR (v1.2.0, sheet v2 「不明」 in v1.3.0) ----------

    private fun startScan(mode: String) {
        scanMode = mode
        if (checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            showScanner(mode)
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    private fun stopScanner() {
        scanner?.stop()
        scanner = null
    }

    private fun showScanner(mode: String) {
        val root = column()
        root.addView(text(
            if (mode == "omr") "紙シートを読み取る" else "QRコードを読み取る",
            22f, bold = true
        ))
        root.addView(text(
            if (mode == "omr")
                "シート全体が入るよう、4隅のQRが全部見える位置で撮影してください。" +
                    "影を避け、まっすぐ写すと読み取りやすくなります。"
            else "QRコードを画面に入れてください。自動で読み取ります。",
            13f
        ))
        val texture = TextureView(this)
        texture.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(420)
        )
        root.addView(texture)
        val scanStatus = text("カメラ起動中…", 14f, bold = true)
        root.addView(scanStatus)
        scanBusy = false
        val cam = CameraScanner(
            this, texture,
            onFrame = { frame ->
                if (mode == "qr" && !scanBusy) {
                    val now = System.currentTimeMillis()
                    if (now - lastQrAttemptMs > 350) {
                        lastQrAttemptMs = now
                        val text = SheetOmr.decodeSingleQr(frame)
                        if (text != null) {
                            scanBusy = true
                            runOnUiThread {
                                stopScanner()
                                handleQrText(text)
                            }
                        }
                    }
                }
            },
            onError = { msg ->
                runOnUiThread { scanStatus.text = msg }
            }
        )
        scanner = cam
        if (mode == "omr") {
            root.addView(button("撮影して読み取る") {
                val frame = cam.latestFrame
                if (frame == null) {
                    scanStatus.text = "まだ映像が来ていません。少し待ってください"
                } else {
                    scanStatus.text = "読み取り中…"
                    Thread {
                        val result = SheetOmr.decode(frame)
                        runOnUiThread {
                            stopScanner()
                            if (result != null) {
                                showOmrResult(result)
                            } else {
                                showScanFailure(
                                    "4隅のQRが全部見つかりませんでした。" +
                                        "シート全体と4隅QRが入るよう、影を避けて撮り直してください。"
                                )
                            }
                        }
                    }.start()
                }
            })
        }
        root.addView(button("写真から読み取る") { stopScanner(); pickImage() })
        root.addView(button("手入力する（紙シートから入力）") {
            stopScanner(); showPaperTargetChooser()
        })
        root.addView(button("戻る") { stopScanner(); showHome() })
        screen(root)
        cam.start()
        scanStatus.text = if (mode == "omr") "シートを写して「撮影して読み取る」"
            else "QRを写してください（自動読み取り）"
    }

    private fun showScanFailure(message: String) {
        val root = column()
        root.addView(m3.title("読み取れませんでした", 26f))
        root.addView(text(message, 14f))
        root.addView(button("もう一度撮影する") { startScan(scanMode) })
        root.addView(button("写真から読み取る") { pickImage() })
        root.addView(button("手入力する（紙シートから入力）") {
            showPaperTargetChooser()
        })
        root.addView(button("ホームへ戻る") { showHome() })
        screen(root)
    }

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        runCatching { startActivityForResult(intent, REQ_PICK_IMAGE) }
            .onFailure {
                Toast.makeText(this, "写真ピッカーを開けません", Toast.LENGTH_LONG).show()
            }
    }

    private fun handlePickedImage(uri: Uri) {
        Thread {
            val gray = runCatching { loadGrayImage(uri) }.getOrNull()
            runOnUiThread {
                if (gray == null) {
                    showScanFailure("写真を読み込めませんでした。別の写真を選んでください。")
                    return@runOnUiThread
                }
                Thread {
                    val omr = SheetOmr.decode(gray)
                    val qrText = if (omr == null) SheetOmr.decodeSingleQr(gray) else null
                    runOnUiThread {
                        when {
                            omr != null -> showOmrResult(omr)
                            qrText != null -> handleQrText(qrText)
                            else -> showScanFailure(
                                "シートの4隅QRもQRコードも見つかりませんでした。" +
                                    "シート全体が写った、影の少ない写真を選んでください。"
                            )
                        }
                    }
                }.start()
            }
        }.start()
    }

    private fun loadGrayImage(uri: Uri): GrayImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: throw IllegalStateException("decode failed")
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return GrayImage.fromArgb(bitmap.width, bitmap.height, pixels)
    }

    private fun handleQrText(text: String) {
        when (val payload = QrPayloads.parse(text)) {
            is QrPayload.SheetTemplate -> {
                Toast.makeText(
                    this, "紙シート（${payload.sheet}）のQRです。入力画面を開きます",
                    Toast.LENGTH_LONG
                ).show()
                showPaperTargetChooser()
            }
            is QrPayload.Corner -> {
                Toast.makeText(
                    this, "シート隅（${payload.corner}）のQRです。シート全体を撮影してください",
                    Toast.LENGTH_LONG
                ).show()
                startScan("omr")
            }
            is QrPayload.KnownAnswersPayload -> {
                // Never auto-attach: show values for confirmation first.
                showPaperEntryForm(payload.answers, "qr", null) { ka ->
                    savePendingKnownAnswers(ka)
                    Toast.makeText(
                        this, "次の読み取りダンプに添付するよう保存しました",
                        Toast.LENGTH_LONG
                    ).show()
                    showHome()
                }
            }
            is QrPayload.Foreign -> showScanFailure(
                "ねむりリンク用のQRではありませんでした。紙シートのQR、またはPCで生成した正解QRを読んでください。"
            )
        }
    }

    private fun showOmrResult(result: OmrResult) {
        val root = column()
        root.addView(m3.title("紙シート読み取り結果", 26f))
        root.addView(text(
            "4隅QRを検出して読み取りました（シートv${result.sheetVersion}）。" +
                "「不明」は明示された不明、（空欄）は未記入です。" +
                "⚠の項目は自信が低い／値と不明が両方塗られているので、" +
                "紙と見比べて次の画面で直してください。自動では保存しません。",
            13f
        ))
        for (f in result.fields) {
            val conf = when {
                f.unknownConflict -> "値と不明の両方 ⚠"
                f.unknown -> "不明（濃度 ${(f.unknownDarkness * 100).toInt()}%）"
                f.digits.isNotEmpty() -> {
                    val filled = f.digits.filter { it.digit != null }
                    if (filled.isEmpty()) "空欄"
                    else "信頼度 " + filled.joinToString("/") {
                        "${(it.confidence * 100).toInt()}%"
                    }
                }
                else -> "信頼度 " + f.choiceConfidence.joinToString("/") {
                    "${(it * 100).toInt()}%"
                }
            }
            root.addView(text(
                "${if (f.needsCheck) "⚠ " else ""}${f.label}: " +
                    "${f.formatted().ifEmpty { "（空欄）" }}  [$conf]",
                14f, bold = f.needsCheck
            ))
        }
        root.addView(button("確認・修正して保存へ") {
            showPaperEntryForm(result.toKnownAnswers(), "paper-omr", result) { ka ->
                savePendingKnownAnswers(ka)
                Toast.makeText(
                    this, "次の読み取りダンプに添付するよう保存しました",
                    Toast.LENGTH_LONG
                ).show()
                showHome()
            }
        })
        root.addView(button("撮り直す") { startScan("omr") })
        root.addView(button("手入力する") { showPaperTargetChooser() })
        root.addView(button("ホームへ戻る") { showHome() })
        screen(root)
    }

    private fun showPaperTargetChooser() {
        val root = column()
        root.addView(m3.title("紙シートから入力", 26f))
        root.addView(text("入力した正解をどこに添付しますか？", 14f))
        root.addView(button("次の読み取りダンプに添付") {
            showPaperEntryForm(loadPendingKnownAnswers(), "paper-manual", null) { ka ->
                savePendingKnownAnswers(ka)
                Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
                showHome()
            }
        })
        val sessions = store.list()
        if (sessions.isNotEmpty()) {
            root.addView(text("履歴のダンプに添付・編集:", 14f, bold = true))
            for (s in sessions.take(10)) {
                root.addView(button(s.dateLabel() + if (s.synthetic) " [合成]" else "") {
                    showPaperEntryForm(s.knownAnswers, "paper-manual", null) { ka ->
                        val updated = s.copy(knownAnswers = ka)
                        store.save(updated)
                        showDetail(updated)
                    }
                })
            }
        }
        root.addView(button("戻る") { showHome() })
        screen(root)
    }

    /**
     * Manual transcription form mirroring the paper sheet order/labels
     * exactly (1 日付 … 11 メモ). Also used to confirm/correct OMR and
     * QR-imported values before saving.
     */
    private fun showPaperEntryForm(
        initial: KnownAnswers,
        source: String,
        omr: OmrResult?,
        onSave: (KnownAnswers) -> Unit
    ) {
        val root = column()
        root.addView(m3.title("紙シートから入力", 26f))
        root.addView(text(
            "紙シートと同じ順番です。上から転記してください（空欄可）。" +
                "紙で「不明」マスが塗られていた項目は「不明」にチェック" +
                "（空欄＝未記入と区別します）。" +
                if (omr != null) "⚠は読み取りの自信が低い項目です。紙と見比べてください。" else "",
            13f
        ))
        fun warn(key: String): String =
            if (omr?.field(key)?.needsCheck == true) " ⚠要確認" else ""
        val unknownChecks = mutableMapOf<String, CheckBox>()
        fun unknownCheck(key: String): CheckBox {
            val cb = CheckBox(this).apply {
                text = "不明（わからない）"
                isChecked = initial.isUnknown(key)
            }
            unknownChecks[key] = cb
            root.addView(cb)
            return cb
        }
        fun field(
            label: String, value: String, hint: String, key: String? = null
        ): EditText {
            root.addView(text(label, 14f, bold = true))
            val e = EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 16f
            }
            root.addView(e)
            if (key != null) unknownCheck(key)
            return e
        }
        val date = field("1 日付（月/日）" + warn("date"), initial.sheetDate, "例: 12/27", "date")
        val clock = field("2 本体表示の現在時刻" + warn("deviceClock"),
            initial.deviceClock, "例: 23:05", "deviceClock")
        val alarm = field("3 アラーム時刻" + warn("alarmTime"),
            initial.alarmTime, "例: 6:37", "alarmTime")
        root.addView(text("4 アラーム種類" + warn("alarmType"), 14f, bold = true))
        val alarmTypeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val radioNormal = RadioButton(this).apply {
            text = "通常"; isChecked = initial.alarmType == "通常"
        }
        val radioSukkiri = RadioButton(this).apply {
            text = "スッキリ"; isChecked = initial.alarmType == "スッキリ"
        }
        alarmTypeGroup.addView(radioNormal)
        alarmTypeGroup.addView(radioSukkiri)
        root.addView(alarmTypeGroup)
        unknownCheck("alarmType")
        val lastSleep = field("5 前回の睡眠時間（本体表示）" + warn("latestSleepDuration"),
            initial.latestSleepDuration, "例: 6:42", "latestSleepDuration")
        val bed = field("6 就床時刻（SLEEP表示）" + warn("bedtime"),
            initial.bedtime, "例: 23:40", "bedtime")
        root.addView(text("7 置き場所" + warn("placement"), 14f, bold = true))
        val placementOptions = listOf("50cm以内", "枕の下に入れない", "扇風機OFF")
        val placementChecks = placementOptions.map { opt ->
            CheckBox(this).apply {
                text = opt
                isChecked = initial.placement.split(",").contains(opt)
            }.also { root.addView(it) }
        }
        unknownCheck("placement")
        val wake = field("8 起床・測定終了時刻" + warn("wakeTime"),
            initial.wakeTime, "例: 6:37", "wakeTime")
        val morningSleep = field("9 今回の睡眠時間（本体表示）" + warn("morningSleepDuration"),
            initial.morningSleepDuration, "例: 5:58", "morningSleepDuration")
        val snooze = field("10 スヌーズ回数" + warn("snoozeCount"),
            initial.snoozeCount, "例: 2（なしは0）", "snoozeCount")
        val notes = field("11 メモ（手書き）", initial.notes, "紙のメモを転記")
        val nights = field("任意： 記録されている夜の数", initial.nightsStored, "例: 3", "nightsStored")
        val battery = field("任意： 電池交換日", initial.batteryChangeDate, "例: 2026-12-20", "batteryChangeDate")
        root.addView(button("保存") {
            fun unk(key: String) = unknownChecks[key]?.isChecked == true
            fun v(e: EditText, key: String) = if (unk(key)) "" else e.text.toString()
            val alarmType = when {
                unk("alarmType") -> ""
                radioNormal.isChecked -> "通常"
                radioSukkiri.isChecked -> "スッキリ"
                else -> ""
            }
            val placement = if (unk("placement")) "" else
                placementOptions.filterIndexed { i, _ ->
                    placementChecks[i].isChecked
                }.joinToString(",")
            onSave(
                KnownAnswers.stamped(
                    deviceClock = v(clock, "deviceClock"),
                    latestSleepDuration = v(lastSleep, "latestSleepDuration"),
                    alarmTime = v(alarm, "alarmTime"),
                    bedtime = v(bed, "bedtime"),
                    wakeTime = v(wake, "wakeTime"),
                    nightsStored = v(nights, "nightsStored"),
                    batteryChangeDate = v(battery, "batteryChangeDate"),
                    notes = notes.text.toString(),
                    sheetDate = v(date, "date"),
                    alarmType = alarmType,
                    morningSleepDuration = v(morningSleep, "morningSleepDuration"),
                    snoozeCount = v(snooze, "snoozeCount"),
                    placement = placement,
                    source = source,
                    unknownFields = unknownChecks.filterValues { it.isChecked }.keys.toList()
                )
            )
        })
        root.addView(button("戻る（保存しない）") { showHome() })
        screen(root)
    }

    private fun showQrExport(ka: KnownAnswers) {
        val root = column()
        root.addView(m3.title("正解QR", 26f))
        val payload = QrPayloads.encodeKnownAnswers(ka)
        if (payload == null) {
            root.addView(text(
                "内容が長すぎてQRに収まりません（メモを短くしてください）。" +
                    "JSON共有を使ってください。",
                14f
            ))
        } else {
            root.addView(text(
                "別の端末のねむりリンクで「QRコードを読み取る」から読めます。" +
                    "読み取り側では内容を確認してから保存されます。",
                13f
            ))
            val matrix = QrCodec.encodeMatrix(payload, 720)
            if (matrix != null) {
                val bitmap = matrixToBitmap(matrix)
                val image = ImageView(this).apply {
                    setImageBitmap(bitmap)
                    layoutParams = LinearLayout.LayoutParams(dp(300), dp(300))
                }
                root.addView(image)
                root.addView(button("QR画像を共有") { shareBitmapPng(bitmap, "nemurilink-qr.png") })
            }
            root.addView(text(payload, 10f, mono = true))
            root.addView(button("QR内容をコピー") { copyToClipboard("NemuriLink QR", payload) })
        }
        root.addView(button("戻る") { showHome() })
        screen(root)
    }

    private fun matrixToBitmap(matrix: Array<BooleanArray>): Bitmap {
        val h = matrix.size
        val w = matrix[0].size
        val pixels = IntArray(w * h) { i ->
            if (matrix[i / w][i % w]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun sharedFile(name: String): java.io.File {
        val dir = java.io.File(cacheDir, "shared").apply { mkdirs() }
        return java.io.File(dir, name)
    }

    private fun shareBitmapPng(bitmap: Bitmap, name: String) {
        val file = sharedFile(name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shareFile(file, "image/png", "ねむりリンク QR")
    }

    private fun shareFile(file: java.io.File, type: String, subject: String) {
        val uri = Uri.parse("content://dev.nemurilink.app.share/${file.name}")
        val intent = Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, subject))
    }

    private fun paperSheetFile(): java.io.File {
        val file = sharedFile("NemuriLink-paper-sheet-A4-1night.pdf")
        assets.open("paper_sheet.pdf").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return file
    }

    private fun sharePaperSheet() {
        runCatching {
            shareFile(paperSheetFile(), "application/pdf", "ねむりリンク 紙シート（A4）")
        }.onFailure {
            Toast.makeText(this, "PDFを共有できません: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun printPaperSheet() {
        val file = runCatching { paperSheetFile() }.getOrElse {
            Toast.makeText(this, "PDFを開けません: ${it.message}", Toast.LENGTH_LONG).show()
            return
        }
        val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: Bundle?
            ) {
                val info = PrintDocumentInfo.Builder(file.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build()
                callback?.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: android.os.ParcelFileDescriptor?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: WriteResultCallback?
            ) {
                try {
                    file.inputStream().use { input ->
                        java.io.FileOutputStream(destination!!.fileDescriptor).use {
                            input.copyTo(it)
                        }
                    }
                    callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback?.onWriteFailed(e.message)
                }
            }
        }
        printManager.print(
            "ねむりリンク 紙シート（A4・100%で印刷）", adapter,
            PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .build()
        )
    }

}
