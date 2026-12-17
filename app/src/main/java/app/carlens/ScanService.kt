package app.carlens

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import app.carlens.core.Box
import app.carlens.core.CarParseException
import app.carlens.core.CarParser
import app.carlens.core.CarPrompt
import app.carlens.core.ChangeDetector
import app.carlens.core.Crop
import app.carlens.core.Decision
import app.carlens.core.Detection
import app.carlens.core.Fmt
import app.carlens.core.GarageBook
import app.carlens.core.Outcome
import app.carlens.core.ScanPolicy
import app.carlens.core.Signature
import app.carlens.core.Status
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The scanning loop. Runs as a foreground service (type mediaProjection):
 *
 *   screen -> ScreenCapturer (a few signatures per second, cheap)
 *          -> ScanPolicy says "worth a call?" (changed, idle, under the cap)
 *          -> grab one frame (tags hidden for a moment so the model cannot read them)
 *          -> ClaudeClient -> CarParser -> GarageBook + thumbnails -> TagOverlayView
 */
class ScanService : Service() {

    private val main = Handler(Looper.getMainLooper())

    private lateinit var prefs: Prefs
    private lateinit var store: GarageStore
    private var policy = ScanPolicy(3_000L, 150)

    private var projection: MediaProjection? = null
    private var capturer: ScreenCapturer? = null
    private var worker: HandlerThread? = null
    private var executor: ExecutorService? = null
    private var client: ClaudeClient? = null

    private var windowManager: WindowManager? = null
    private var overlay: TagOverlayView? = null
    private var screenOffReceiver: BroadcastReceiver? = null

    private var baseline: Signature? = null
    private var lastScanAt: Long? = null
    private var busy = false
    private var paused = false
    private var destroyed = false
    private var calls = 0
    private var errors = 0
    private var backoffUntil = 0L
    private var garageCount = 0
    private var lastError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_START && intent != null) {
            if (!running) begin(intent) else if (!destroyed) updateNotification()
        } else if (action == ACTION_TOGGLE_PAUSE) {
            if (running) togglePause()
        } else {
            stopSelf() // ACTION_STOP, or a restart with no intent
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- startup

    private fun begin(intent: Intent) {
        createChannel()
        // Must come first: a mediaProjection service has a few seconds to show its notification.
        startInForeground(buildNotification("Starting\u2026"))

        val code = intent.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
        val apiKey = SecureStore(this).loadKey()
        if (data == null || apiKey.isNullOrBlank()) {
            stopSelf()
            return
        }

        prefs = Prefs(this)
        store = GarageStore(this)
        policy = ScanPolicy(prefs.minIntervalSec * 1000L, prefs.maxCalls)
        client = ClaudeClient(apiKey, prefs.model)
        garageCount = store.load().size

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = try {
            mpm.getMediaProjection(code, data)
        } catch (e: Exception) {
            null
        }
        if (proj == null) {
            stopSelf()
            return
        }
        projection = proj
        // Android 14+ requires a callback to be registered before the virtual display is created.
        proj.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { stopSelf() }
                }
            },
            main,
        )

        val (cw, ch) = captureSize()
        val wt = HandlerThread("carlens-capture")
        wt.start()
        worker = wt
        executor = Executors.newSingleThreadExecutor()

        try {
            addOverlay()
        } catch (e: Exception) {
            stopSelf()
            return
        }

        val cap = ScreenCapturer(
            proj, cw, ch, resources.displayMetrics.densityDpi, Handler(wt.looper), SIG_COLS, SIG_ROWS,
        ) { sig -> main.post { onSignature(sig) } }
        capturer = cap
        try {
            cap.start()
        } catch (e: Exception) {
            stopSelf()
            return
        }
        registerScreenOff()
        running = true
        updateNotification()
    }

    private fun displaySize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            return Pair(b.width(), b.height())
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    /** Capture size: the screen scaled so its long side is at most [CAPTURE_LONG_SIDE], with even dimensions. */
    private fun captureSize(): Pair<Int, Int> {
        val (w, h) = displaySize()
        val scale = minOf(1f, CAPTURE_LONG_SIDE.toFloat() / maxOf(w, h))
        return Pair(maxOf(2, (w * scale).toInt() and 1.inv()), maxOf(2, (h * scale).toInt() and 1.inv()))
    }

    private fun addOverlay() {
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val ctx: Context = if (Build.VERSION.SDK_INT >= 30) {
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else {
            this
        }
        val wm = ctx.getSystemService(WindowManager::class.java)
        val view = TagOverlayView(ctx)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 31) {
            // Keeps taps flowing through to the app underneath on Android 12+.
            val im = getSystemService(InputManager::class.java)
            lp.alpha = minOf(1f, im.maximumObscuringOpacityForTouch)
        }
        wm.addView(view, lp)
        windowManager = wm
        overlay = view
    }

    private fun registerScreenOff() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                main.post { stopSelf() }
            }
        }
        screenOffReceiver = r
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(r, filter)
        }
    }

    // ---------------------------------------------------------------- scan loop (main thread)

    private fun onSignature(sig: Signature) {
        if (!running || paused || destroyed) return
        val now = SystemClock.elapsedRealtime()
        val changed = ChangeDetector.diff(baseline, sig, overlay?.ignoreMask(SIG_COLS, SIG_ROWS))

        if (!busy && overlay?.hasTags() == true && policy.tagsStale(changed)) overlay?.clear()

        when (policy.decide(now, lastScanAt, busy, changed, calls, backoffUntil)) {
            Decision.SCAN -> beginScan()
            Decision.CAP_REACHED -> pauseForCap()
            Decision.WAIT -> Unit
        }
    }

    private fun beginScan() {
        val cap = capturer ?: return
        busy = true
        val hide = prefs.hideTags && overlay?.hasTags() == true
        val armedAt = SystemClock.elapsedRealtime()
        if (hide) {
            overlay?.setHidden(true)
            cap.setCopyEveryFrame(true)
        }
        main.postDelayed({
            if (destroyed) return@postDelayed
            // With tags hidden, only accept a frame copied after the hide took effect.
            val notBefore = if (hide) armedAt + 40L else 0L
            cap.requestSnapshot(notBefore, SNAPSHOT_TIMEOUT_MS) { snap ->
                main.post { onSnapshot(snap, hide) }
            }
        }, if (hide) HIDE_SETTLE_MS else 0L)
    }

    private fun onSnapshot(snap: Snapshot?, wasHidden: Boolean) {
        capturer?.setCopyEveryFrame(false)
        if (wasHidden) overlay?.setHidden(false)
        if (destroyed || paused) {
            snap?.bitmap?.recycle()
            busy = false
            return
        }
        if (snap == null) {
            busy = false
            backoffUntil = SystemClock.elapsedRealtime() + 1_500L
            return
        }
        baseline = snap.signature
        lastScanAt = SystemClock.elapsedRealtime()
        calls++
        updateNotification()
        val c = client
        val ex = executor
        if (c == null || ex == null) {
            snap.bitmap.recycle()
            busy = false
            return
        }
        ex.execute { runScan(c, snap) }
    }

    private fun pauseForCap() {
        paused = true
        overlay?.clear()
        updateNotification()
    }

    private fun togglePause() {
        paused = !paused
        if (paused) {
            overlay?.clear()
        } else {
            baseline = null
            lastScanAt = null
            if (calls >= policy.maxCalls) calls = 0
            errors = 0
            backoffUntil = 0L
            lastError = null
        }
        updateNotification()
    }

    // ---------------------------------------------------------------- one scan (background thread)

    private fun runScan(c: ClaudeClient, snap: Snapshot) {
        val result = c.scan(snap.jpeg, CarPrompt.text)
        var found: List<Detection>? = null
        var parseError: String? = null
        val text = result.text
        if (text != null) {
            try {
                found = CarParser.parse(text)
            } catch (e: CarParseException) {
                parseError = e.message
            }
        }

        var outcomes: List<Outcome> = emptyList()
        var garageSize = -1
        if (found != null) {
            try {
                val book = store.load()
                outcomes = book.recordScan(found, System.currentTimeMillis())
                for (o in outcomes) {
                    if (!o.needsThumb) continue
                    val name = GarageBook.thumbName(o.key)
                    if (writeThumb(snap.bitmap, o.detection.box, name)) book.setThumb(o.key, name)
                }
                store.save(book)
                garageSize = book.size
            } catch (e: Exception) {
                // Could not write the garage; tags are still shown from the detections.
            }
        }
        snap.bitmap.recycle()
        val f = found
        val outs = outcomes
        val size = garageSize
        main.post { onResult(result, f, parseError, outs, size) }
    }

    private fun writeThumb(src: Bitmap, box: Box, name: String): Boolean {
        return try {
            val r = Crop.rect(box, src.width, src.height)
            val crop = Bitmap.createBitmap(src, r.x, r.y, r.w, r.h)
            val longSide = maxOf(r.w, r.h)
            val out = if (longSide > THUMB_LONG_SIDE) {
                val s = THUMB_LONG_SIDE.toFloat() / longSide
                Bitmap.createScaledBitmap(crop, maxOf(1, (r.w * s).toInt()), maxOf(1, (r.h * s).toInt()), true)
            } else {
                crop
            }
            store.saveThumb(name, out)
            if (out !== crop) out.recycle()
            if (crop !== src) crop.recycle()
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------------------------------------------------------------- results (main thread)

    private fun onResult(
        result: ApiResult,
        found: List<Detection>?,
        parseError: String?,
        outcomes: List<Outcome>,
        garageSize: Int,
    ) {
        busy = false
        if (destroyed) return

        if (result.error != null) {
            errors++
            backoffUntil = SystemClock.elapsedRealtime() + ScanPolicy.backoffMs(errors)
            lastError = result.error
            if (result.fatal) {
                paused = true
                overlay?.clear()
                lastError = "The API key was rejected (${result.error}). Stop, fix the key in CarLens, then start again."
            }
            updateNotification()
            return
        }
        if (found == null) {
            errors++
            backoffUntil = SystemClock.elapsedRealtime() + ScanPolicy.backoffMs(errors)
            lastError = parseError ?: "Could not read the reply"
            updateNotification()
            return
        }

        errors = 0
        lastError = null
        if (garageSize >= 0) garageCount = garageSize
        if (paused) {
            updateNotification()
            return
        }
        val isNew = outcomes.filter { it.status == Status.NEW }.map { it.key }.toSet()
        val tags = found
            .filter { it.conf >= GarageBook.MIN_CONF }
            .map { TagOverlayView.Tag(it.box, Fmt.title(it), Fmt.subtitle(it), it.key in isNew) }
        overlay?.setTags(tags)
        updateNotification()
    }

    // ---------------------------------------------------------------- rotation

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!running || destroyed) return
        main.postDelayed({ resizeCapture() }, 400L)
    }

    private fun resizeCapture() {
        if (destroyed) return
        val cap = capturer ?: return
        val (cw, ch) = captureSize()
        if (cw == cap.width && ch == cap.height) return
        try {
            cap.resize(cw, ch)
            overlay?.clear()
            baseline = null
        } catch (e: Exception) {
            stopSelf()
        }
    }

    // ---------------------------------------------------------------- notification

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Scanning", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun statusText(): String = when {
        lastError != null -> "Problem: $lastError"
        paused && calls >= policy.maxCalls ->
            "Reached the limit of ${policy.maxCalls} scans. Resume for another ${policy.maxCalls}, or Stop."
        paused -> "Paused. Nothing is being sent."
        else -> "Scanning \u00b7 $calls/${policy.maxCalls} scans \u00b7 $garageCount in garage"
    }

    private fun updateNotification() {
        val text = statusText()
        statusLine = text
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScanService::class.java).setAction(ACTION_STOP), flags,
        )
        val pause = PendingIntent.getService(
            this, 2, Intent(this, ScanService::class.java).setAction(ACTION_TOGGLE_PAUSE), flags,
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_stat_car)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_car)
            .setContentTitle("CarLens")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(icon, if (paused) "Resume" else "Pause", pause).build())
            .addAction(Notification.Action.Builder(icon, "Stop", stop).build())
            .build()
    }

    // ---------------------------------------------------------------- shutdown

    override fun onDestroy() {
        destroyed = true
        running = false
        statusLine = ""
        main.removeCallbacksAndMessages(null)
        screenOffReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // already gone
            }
        }
        screenOffReceiver = null
        capturer?.stop()
        capturer = null
        try {
            projection?.stop()
        } catch (e: Exception) {
            // already stopped
        }
        projection = null
        val v = overlay
        if (v != null) {
            try {
                windowManager?.removeView(v)
            } catch (e: Exception) {
                // window already gone
            }
        }
        overlay = null
        executor?.shutdownNow()
        executor = null
        worker?.quitSafely()
        worker = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.carlens.START"
        const val ACTION_STOP = "app.carlens.STOP"
        const val ACTION_TOGGLE_PAUSE = "app.carlens.TOGGLE_PAUSE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"

        /** Long side, in pixels, of the frames captured and sent. Bigger reads small cars better and costs more. */
        const val CAPTURE_LONG_SIDE = 1280
        const val SIG_COLS = 24
        const val SIG_ROWS = 48
        private const val THUMB_LONG_SIDE = 320
        private const val HIDE_SETTLE_MS = 160L
        private const val SNAPSHOT_TIMEOUT_MS = 800L
        private const val CHANNEL = "scan"
        private const val NOTIF_ID = 1

        @Volatile
        var running = false

        /** Latest status line, for the main screen. */
        @Volatile
        var statusLine = ""
    }
}
