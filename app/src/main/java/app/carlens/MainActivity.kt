package app.carlens

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import app.carlens.core.Fmt
import app.carlens.core.GarageEntry

/** One screen: key + settings, start/stop, and the garage. Built in code so there are no layout files to keep in sync. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var secure: SecureStore
    private lateinit var store: GarageStore
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var content: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var keyStatus: TextView
    private lateinit var consent: CheckBox
    private lateinit var startBtn: Button
    private lateinit var statusView: TextView
    private lateinit var garageHeader: TextView
    private lateinit var garageList: LinearLayout

    private var askedNotifications = false
    private var garageSignature = ""
    private var keyStatusDirty = true

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 2_500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        secure = SecureStore(this)
        store = GarageStore(this)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(BG)
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        build()
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets(insets)
            insets
        }
        scroll.requestApplyInsets()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        ui.postDelayed(tick, 2_500L)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    // ---------------------------------------------------------------- UI

    private fun build() {
        content.setPadding(dp(16), dp(16), dp(16), dp(24))

        content.addView(text("CarLens", 28f, AMBER, bold = true))
        content.addView(
            text(
                "Reads your screen while you scan, spots cars, and floats an estimated price over each one. " +
                    "Found cars go in your garage.",
                14f, MUTED,
            ),
        )

        content.addView(section("Claude API key"))
        keyInput = EditText(this)
        keyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyInput.setSingleLine(true)
        keyInput.hint = "Paste your key"
        keyInput.setTextColor(FG)
        keyInput.setHintTextColor(MUTED)
        content.addView(keyInput)
        keyStatus = text("", 13f, MUTED)
        content.addView(keyStatus)
        val saveKey = Button(this)
        saveKey.text = "Save key"
        saveKey.setOnClickListener { saveKeyClicked() }
        content.addView(saveKey)
        content.addView(
            text(
                "Stored encrypted on this phone. It is only sent to api.anthropic.com. " +
                    "Every scan is billed to your account.",
                12f, MUTED,
            ),
        )

        content.addView(section("Scanning"))
        content.addView(text("Model", 13f, MUTED))
        content.addView(
            spinner(Prefs.MODELS.map { it.second }, Prefs.MODELS.indexOfFirst { it.first == prefs.model }) {
                prefs.model = Prefs.MODELS[it].first
            },
        )
        content.addView(text("Scan at most once every", 13f, MUTED))
        content.addView(
            spinner(
                Prefs.INTERVALS.map { "$it seconds" },
                Prefs.INTERVALS.indexOf(prefs.minIntervalSec).coerceAtLeast(0),
            ) { prefs.minIntervalSec = Prefs.INTERVALS[it] },
        )
        content.addView(text("Stop after this many scans (a cost limit)", 13f, MUTED))
        content.addView(
            spinner(
                Prefs.CAPS.map { "$it scans" },
                Prefs.CAPS.indexOf(prefs.maxCalls).coerceAtLeast(0),
            ) { prefs.maxCalls = Prefs.CAPS[it] },
        )
        val hide = CheckBox(this)
        hide.text = "Hide tags for a moment while a frame is grabbed, so the model never reads its own tags"
        hide.setTextColor(FG)
        hide.isChecked = prefs.hideTags
        hide.setOnCheckedChangeListener { _, checked -> prefs.hideTags = checked }
        content.addView(hide)
        content.addView(
            text(
                "A scan only happens when the screen has changed, nothing is already being scanned, " +
                    "and the minimum gap has passed.",
                12f, MUTED,
            ),
        )

        content.addView(section("Before you start"))
        content.addView(
            text(
                "While scanning, screenshots of everything on your screen are sent to Anthropic's API using your key. " +
                    "That includes messages, passwords or banking if they are visible. Scan while a camera, video or game is on screen, " +
                    "and use Pause or Stop in the notification when it is not.",
                13f, FG,
            ),
        )
        consent = CheckBox(this)
        consent.text = "I understand screenshots of my screen are sent to Anthropic while scanning"
        consent.setTextColor(FG)
        consent.isChecked = prefs.consented
        consent.setOnCheckedChangeListener { _, checked -> prefs.consented = checked }
        content.addView(consent)

        startBtn = Button(this)
        startBtn.setOnClickListener { startClicked() }
        content.addView(startBtn)
        statusView = text("", 13f, MUTED)
        content.addView(statusView)

        garageHeader = section("Garage")
        content.addView(garageHeader)
        garageList = LinearLayout(this)
        garageList.orientation = LinearLayout.VERTICAL
        content.addView(garageList)
    }

    private fun refresh() {
        startBtn.text = if (ScanService.running) "Stop scanning" else "Start scanning"
        if (keyStatusDirty) {
            keyStatusDirty = false
            val hint = if (secure.hasKey()) secure.hint() else null
            keyStatus.text = when {
                !secure.hasKey() -> "No key saved yet."
                hint != null -> "Key saved ($hint). Paste a new one above to replace it."
                else -> "Key saved. Paste a new one above to replace it."
            }
        }
        if (ScanService.running) {
            statusView.text = ScanService.statusLine
        } else if (statusView.text.isNullOrEmpty()) {
            statusView.text = "Tap Start, allow screen capture, then open your camera, a video or a game."
        }
        refreshGarage()
    }

    private fun refreshGarage() {
        val entries = store.load().entries
        val sig = entries.joinToString("|") { it.key + ":" + it.seen + ":" + it.lastSeenMs + ":" + it.thumb }
        if (sig == garageSignature) return
        garageSignature = sig

        garageHeader.text = "GARAGE (${entries.size})"
        garageList.removeAllViews()
        if (entries.isEmpty()) {
            garageList.addView(text("Nothing here yet. Start scanning and point at some cars.", 13f, MUTED))
            return
        }
        garageList.addView(text("Long-press a car to remove it.", 12f, MUTED))
        for (e in entries) garageList.addView(garageRow(e))
    }

    private fun garageRow(e: GarageEntry): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(10), dp(10), dp(10), dp(10))
        row.background = rounded(CARD)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(8)
        row.layoutParams = lp

        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.layoutParams = LinearLayout.LayoutParams(dp(96), dp(64))
        img.contentDescription = Fmt.title(e.make, e.model, e.trim)
        val name = e.thumb
        if (name != null) {
            val f = store.thumbFile(name)
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { img.setImageBitmap(it) }
        }
        row.addView(img)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val colLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        colLp.leftMargin = dp(12)
        col.layoutParams = colLp
        col.addView(text(Fmt.title(e.make, e.model, e.trim), 15f, FG, bold = true))
        val sub = listOf(
            Fmt.years(e.yearFrom, e.yearTo),
            if (e.price != null) "~" + Fmt.money(e.price) else "",
        ).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        if (sub.isNotEmpty()) col.addView(text(sub, 13f, AMBER))
        val range = Fmt.range(e.priceLow, e.priceHigh)
        col.addView(text((if (range.isNotEmpty()) "Range $range \u00b7 " else "") + "seen ${e.seen}\u00d7", 12f, MUTED))
        row.addView(col)

        row.setOnLongClickListener {
            confirmRemove(e)
            true
        }
        return row
    }

    private fun confirmRemove(e: GarageEntry) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${Fmt.title(e.make, e.model, e.trim)}?")
            .setPositiveButton("Remove") { _, _ ->
                val book = store.load()
                book.remove(e.key)
                store.save(book)
                store.deleteThumb(e.thumb)
                garageSignature = ""
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------------------------------------------------------- start / stop

    private fun saveKeyClicked() {
        val typed = keyInput.text.toString()
        if (typed.isBlank()) {
            toast("Paste your key first.")
            return
        }
        keyStatusDirty = true
        if (secure.saveKey(typed)) {
            keyInput.setText("")
            toast("Key saved.")
        } else {
            toast("Could not save the key on this phone.")
        }
        refresh()
    }

    private fun startClicked() {
        if (ScanService.running) {
            startService(Intent(this, ScanService::class.java).setAction(ScanService.ACTION_STOP))
            statusView.text = "Stopped."
            return
        }
        if (!secure.hasKey()) {
            toast("Save your API key first.")
            return
        }
        if (!consent.isChecked) {
            toast("Tick the box to confirm first.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            statusView.text = "Allow \u201cDisplay over other apps\u201d for CarLens, then come back and tap Start again."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifications = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            return
        }
        requestProjection()
    }

    private fun requestProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Whole screen only: the camera, a game or any other app must be visible, not just one app.
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PROJECTION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATIONS) requestProjection() // scanning works without notifications too
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode != RESULT_OK || data == null) {
            statusView.text = "Screen capture was not allowed, so nothing started."
            return
        }
        val svc = Intent(this, ScanService::class.java)
            .setAction(ScanService.ACTION_START)
            .putExtra(ScanService.EXTRA_CODE, resultCode)
            .putExtra(ScanService.EXTRA_DATA, data)
        startForegroundService(svc)
        statusView.text = "Scanning. Switch to your camera, a video or a game. Pause or Stop from the notification."
        moveTaskToBack(true)
    }

    // ---------------------------------------------------------------- view helpers

    private fun applyInsets(insets: WindowInsets) {
        val i = if (Build.VERSION.SDK_INT >= 30) {
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            intArrayOf(b.left, b.top, b.right, b.bottom)
        } else {
            legacyInsets(insets)
        }
        content.setPadding(dp(16) + i[0], dp(16) + i[1], dp(16) + i[2], dp(24) + i[3])
    }

    @Suppress("DEPRECATION")
    private fun legacyInsets(insets: WindowInsets): IntArray = intArrayOf(
        insets.systemWindowInsetLeft,
        insets.systemWindowInsetTop,
        insets.systemWindowInsetRight,
        insets.systemWindowInsetBottom,
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = sizeSp
        t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.setPadding(0, dp(4), 0, dp(4))
        return t
    }

    private fun section(title: String): TextView {
        val t = text(title.uppercase(), 12f, AMBER, bold = true)
        t.setPadding(0, dp(22), 0, dp(4))
        return t
    }

    private fun rounded(color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(10).toFloat()
        return d
    }

    private fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit): Spinner {
        val s = Spinner(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        s.adapter = adapter
        s.setSelection(selected.coerceIn(0, items.size - 1))
        s.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onPick(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return s
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val REQ_PROJECTION = 1001
        const val REQ_NOTIFICATIONS = 1002
        const val BG = 0xFF0E1116.toInt()
        const val CARD = 0xFF171C24.toInt()
        const val FG = 0xFFE8EAF0.toInt()
        const val MUTED = 0xFF9AA3B2.toInt()
        const val AMBER = 0xFFFFB000.toInt()
    }
}
