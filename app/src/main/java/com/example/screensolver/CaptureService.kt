package com.example.screensolver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vdisplay: VirtualDisplay? = null

    private var button: View? = null
    private var buttonLp: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelText: TextView? = null

    private var screenW = 0
    private var screenH = 0
    private var dpi = 0
    private var busy = false

    // Avtomatik dövr vəziyyəti
    private var running = false
    private var loopId = 0
    private var stepCount = 0
    private var phase = PH_SOLVE
    private var failCount = 0
    private var scrollCount = 0
    private var contTries = 0
    private var transientCount = 0

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun prefs() = getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
    private fun loopMode() = prefs().getBoolean(MainActivity.P_LOOP, true)
    private fun delayMs(): Long =
        (prefs().getInt(MainActivity.P_DELAY, MainActivity.DEFAULT_DELAY).coerceIn(1, 60) * 1000).toLong()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        startAsForeground()

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = readData(intent)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        projection = mp
        // Android 14+: callback createVirtualDisplay-dən əvvəl qeydiyyatdan keçməlidir
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                handler.post { stopSelf() }
            }
        }, handler)

        setupDisplay(mp)
        buildPanel()
        buildButton()

        if (loopMode()) {
            showPanel("6 saniyədən sonra avtomatik başlayır.\nHədəf proqrama keçin.\nDayandırmaq üçün ■ düyməsinə basın.")
            val id = loopId
            handler.postDelayed({ if (!running && id == loopId) startLoop() }, 6000)
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readData(intent: Intent?): Intent? =
        if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else
            intent?.getParcelableExtra(EXTRA_DATA)

    @Suppress("DEPRECATION")
    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen Solver", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Screen Solver işləyir")
            .setContentText("Üzən düymə: başlat / dayandır")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(Notification.Action.Builder(0, "Dayandır", stopPi).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun setupDisplay(mp: MediaProjection) {
        val m = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(m)
        screenW = m.widthPixels
        screenH = m.heightPixels
        dpi = m.densityDpi

        val r = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        reader = r
        vdisplay = mp.createVirtualDisplay(
            "solver", screenW, screenH, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        )
    }

    // ---------- Üzən düymə ----------
    private fun buildButton() {
        val size = dp(56)
        val tv = TextView(this).apply {
            text = "AI"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE61A73E8.toInt())
            }
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = screenH / 3
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = e.rawX; touchY = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        lp.x = startX + dx
                        lp.y = startY + dy
                        wm.updateViewLayout(v, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap()
                    true
                }
                else -> false
            }
        }
        wm.addView(tv, lp)
        button = tv
        buttonLp = lp
    }

    private fun setButtonLabel() {
        (button as? TextView)?.text = if (running) "■" else "AI"
    }

    // ---------- Alt panel ----------
    private fun buildPanel() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF2202124.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Cavab"
            setTextColor(0xFF8AB4F8.toInt())
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val off = TextView(this).apply {
            text = "Söndür"
            setTextColor(0xFFF28B82.toInt())
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { stopSelf() }
        }
        val close = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(dp(12), dp(8), dp(4), dp(8))
            setOnClickListener { panel?.visibility = View.GONE }
        }
        header.addView(off)
        header.addView(close)

        val text = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setLineSpacing(0f, 1.15f)
        }
        panelText = text
        val scroll = ScrollView(this).apply { addView(text) }

        root.addView(header)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (screenH * 0.30).toInt())
        )
        root.visibility = View.GONE

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }
        wm.addView(root, lp)
        panel = root
    }

    private fun showPanel(msg: String) {
        panelText?.text = msg
        panel?.visibility = View.VISIBLE
    }

    private fun setButtonTouchable(touchable: Boolean) {
        val b = button ?: return
        val lp = buttonLp ?: return
        lp.flags = if (touchable) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(b, lp) } catch (_: Exception) {}
    }

    // ---------- Düyməyə toxunuş: başlat / dayandır (və ya tək həll) ----------
    private fun onTap() {
        if (loopMode()) {
            if (running) stopLoop("Dayandırıldı.") else startLoop()
            return
        }
        if (busy) return
        if (prefs().getString(MainActivity.P_KEY, "").isNullOrBlank()) {
            showPanel("API açarı yoxdur. Proqramı açıb daxil edin.")
            return
        }
        busy = true
        button?.visibility = View.INVISIBLE
        panel?.visibility = View.GONE
        handler.postDelayed({ grab(0) }, 350)
    }

    private fun stillRunning(id: Int) = running && id == loopId

    private fun startLoop() {
        if (prefs().getString(MainActivity.P_KEY, "").isNullOrBlank()) {
            showPanel("API açarı yoxdur. Proqramı açıb daxil edin.")
            return
        }
        if (TapService.instance == null) {
            showPanel("Əlçatımlılıq xidməti aktiv deyil. Settings → Accessibility → Screen Solver Toxunma.")
            return
        }
        running = true
        loopId++
        stepCount = 0
        phase = PH_SOLVE
        failCount = 0
        scrollCount = 0
        contTries = 0
        setButtonLabel()
        runStep()
    }

    private fun stopLoop(msg: String) {
        running = false
        loopId++
        busy = false
        setButtonTouchable(true)
        button?.visibility = View.VISIBLE
        setButtonLabel()
        showPanel(msg)
    }

    private fun runStepLater(ms: Long) {
        val id = loopId
        handler.postDelayed({ if (stillRunning(id)) runStep() }, ms)
    }

    private fun runStep() {
        if (!running) return
        if (stepCount >= MAX_STEPS) {
            stopLoop("$MAX_STEPS addım tamamlandı, təhlükəsizlik üçün dayandı.")
            return
        }
        stepCount++
        val id = loopId

        // Continue fazası: əvvəlcə Chrome-un öz elementləri arasında düyməni axtar
        if (phase == PH_CONT) {
            val svc = TapService.instance
            val c = svc?.findCenter(CONT_LABELS)
            if (c != null) {
                busy = true
                executeTap(c.first, c.second, id, true) { ok ->
                    phase = PH_SOLVE
                    contTries = 0
                    failCount = 0
                    showPanel(if (ok) "✓ Continue basıldı" else "⚠ Toxunma alınmadı")
                    runStepLater(3000)
                }
                return
            }
            val k = svc?.findCenter(CHECK_LABELS)
            if (k != null) {
                busy = true
                executeTap(k.first, k.second, id, true) { ok ->
                    showPanel(if (ok) "✓ Check basıldı" else "⚠ Toxunma alınmadı")
                    runStepLater(2000)
                }
                return
            }
        }

        busy = true
        // Düymə və panel şəkilə düşməsin deyə gizlədirik
        button?.visibility = View.INVISIBLE
        panel?.visibility = View.GONE
        handler.postDelayed({ grab(0) }, 350)
    }

    /** Panel/düyməni toxunuşdan qoruyub verilən nöqtəyə toxunur. */
    private fun executeTap(px: Float, py: Float, id: Int, loop: Boolean, next: (Boolean) -> Unit) {
        val svc = TapService.instance
        if (svc == null) {
            if (loop) stopLoop("⚠ Əlçatımlılıq xidməti aktiv deyil.") else finishWith("⚠ Əlçatımlılıq xidməti aktiv deyil.")
            return
        }
        panel?.visibility = View.GONE
        setButtonTouchable(false)
        handler.postDelayed({
            svc.tap(px, py) { ok ->
                handler.postDelayed({
                    setButtonTouchable(true)
                    if (!loop || stillRunning(id)) next(ok)
                }, 500)
            }
        }, 200)
    }

    private fun swipeUp(id: Int, next: () -> Unit) {
        val svc = TapService.instance ?: return
        panel?.visibility = View.GONE
        setButtonTouchable(false)
        svc.swipe(screenW / 2f, screenH * 0.75f, screenW / 2f, screenH * 0.35f) {
            handler.postDelayed({
                setButtonTouchable(true)
                if (stillRunning(id)) next()
            }, 600)
        }
    }

    // ---------- Ekran şəkli ----------
    private fun grab(attempt: Int) {
        val id = loopId
        if (loopMode() && !stillRunning(id)) return
        val img = reader?.acquireLatestImage()
        if (img == null) {
            if (attempt < 10) {
                handler.postDelayed({ grab(attempt + 1) }, 150)
            } else if (running) {
                stopLoop("Ekran şəkli alınmadı.")
            } else {
                button?.visibility = View.VISIBLE
                showPanel("Ekran şəkli alınmadı. Yenidən cəhd edin.")
                busy = false
            }
            return
        }
        val bmp = try {
            toBitmap(img)
        } finally {
            img.close()
        }
        button?.visibility = View.VISIBLE
        showPanel(if (running) "Addım $stepCount: həll edilir…" else "Həll edilir…")

        val ph = if (loopMode()) phase else PH_GENERIC
        Thread {
            val result = try {
                askGemini(bmp, ph)
            } catch (e: Exception) {
                Solved("Xəta: ${e.message}", null, null, "none", true)
            }
            handler.post { onSolved(result, id, ph) }
        }.start()
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * img.width
        val full = Bitmap.createBitmap(
            img.width + rowPadding / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888
        )
        full.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        val scale = min(1f, 1600f / max(cropped.width, cropped.height))
        return if (scale < 1f) {
            Bitmap.createScaledBitmap(
                cropped, (cropped.width * scale).toInt(), (cropped.height * scale).toInt(), true
            )
        } else cropped
    }

    // ---------- Nəticənin işlənməsi ----------
    private class Solved(
        val text: String,
        val x: Int?,
        val y: Int?,
        val action: String = "answer",
        val error: Boolean = false
    )

    private fun onSolved(r: Solved, id: Int, ph: Int) {
        if (loopMode()) onLoopSolved(r, id, ph) else onSingleSolved(r)
    }

    private fun onSingleSolved(r: Solved) {
        if (r.error || r.x == null || r.y == null || r.action == "none") {
            finishWith(r.text)
            return
        }
        val px = r.x / 1000f * screenW
        val py = r.y / 1000f * screenH
        executeTap(px, py, loopId, false) { ok ->
            finishWith(r.text + "\n\n" + if (ok) "✓ Toxunuldu (${r.action})" else "⚠ Toxunma alınmadı")
        }
    }

    private fun onLoopSolved(r: Solved, id: Int, ph: Int) {
        if (!stillRunning(id)) return

        if (r.error) {
            if ((r.text.contains("(429)") || isTransient(r.text)) && ++transientCount <= 8) {
                showPanel("Gemini məşğuldur və ya limit dolub, 20 saniyə gözləyirəm ($transientCount/8)…\n\n" + r.text)
                runStepLater(20000)
            } else {
                stopLoop(r.text)
            }
            return
        }
        transientCount = 0

        val hasTap = r.x != null && r.y != null
        val px = if (hasTap) r.x!! / 1000f * screenW else 0f
        val py = if (hasTap) r.y!! / 1000f * screenH else 0f

        if (ph == PH_SOLVE) {
            if (r.action == "scroll" && scrollCount < 5) {
                scrollCount++
                showPanel("Addım $stepCount: variantlar aşağıdadır, sürüşdürürəm…")
                swipeUp(id) { runStepLater(800) }
                return
            }
            if (hasTap && r.action == "answer") {
                failCount = 0
                scrollCount = 0
                executeTap(px, py, id, true) { _ ->
                    phase = PH_CONT
                    contTries = 0
                    // Panel gizli qalır; ayarlanan müddət gözləyib Continue-ya basır
                    panel?.visibility = View.GONE
                    runStepLater(delayMs())
                }
                return
            }
            // Sual tapılmadı: bəlkə Continue düyməsi gözləyir
            scrollCount = 0
            failCount++
            phase = PH_CONT
            if (failCount >= 6) {
                stopLoop("Toxunulacaq bir şey tapılmadı, dayandı.\n\n" + r.text)
            } else {
                showPanel("Addım $stepCount: sual tapılmadı, Continue axtarıram…\n\n" + r.text)
                runStepLater(2500)
            }
            return
        }

        // PH_CONT
        if (hasTap && (r.action == "continue" || r.action == "check")) {
            failCount = 0
            executeTap(px, py, id, true) { ok ->
                if (r.action == "continue") {
                    phase = PH_SOLVE
                    contTries = 0
                }
                showPanel(if (ok) "✓ ${r.action} basıldı" else "⚠ Toxunma alınmadı")
                runStepLater(if (r.action == "continue") 3000L else 2000L)
            }
            return
        }
        contTries++
        failCount++
        if (contTries >= 3) {
            phase = PH_SOLVE
            contTries = 0
        }
        if (failCount >= 6) {
            stopLoop("Toxunulacaq bir şey tapılmadı, dayandı.\n\n" + r.text)
        } else {
            showPanel("Addım $stepCount: Continue tapılmadı…\n\n" + r.text)
            runStepLater(3000)
        }
    }

    private fun finishWith(t: String) {
        showPanel(t)
        busy = false
    }

    // ---------- Gemini ----------
    private fun isTransient(t: String) =
        listOf("(503)", "(500)", "(502)", "(504)").any { t.contains(it) }

    /** 5xx xətalarında 3 dəfəyədək avtomatik təkrar cəhd edir. */
    private fun askGemini(bmp: Bitmap, ph: Int): Solved {
        var r = askGeminiOnce(bmp, ph)
        var n = 0
        while (r.error && isTransient(r.text) && n < 3) {
            n++
            Thread.sleep(2000L * n)
            r = askGeminiOnce(bmp, ph)
        }
        return r
    }

    private fun askGeminiOnce(bmp: Bitmap, ph: Int): Solved {
        val p = prefs()
        val key = p.getString(MainActivity.P_KEY, "") ?: ""
        var model = p.getString(MainActivity.P_MODEL, MainActivity.DEFAULT_MODEL)
            ?: MainActivity.DEFAULT_MODEL
        if (model in MainActivity.OLD_MODELS) model = MainActivity.DEFAULT_MODEL
        val basePrompt = p.getString(MainActivity.P_PROMPT, MainActivity.DEFAULT_PROMPT)
            ?: MainActivity.DEFAULT_PROMPT
        val autoTap = p.getBoolean(MainActivity.P_AUTOTAP, true) || loopMode()

        val coordRule = "Koordinatlar 0-1000 şkalasındadır: x soldan sağa, y yuxarıdan aşağı, " +
            "şəklin eninə və hündürlüyünə nisbətən. Həmişə düymənin və ya variantın MƏRKƏZİNİ göstər."
        val prompt = when {
            !autoTap -> basePrompt
            ph == PH_SOLVE -> basePrompt +
                "\n\nYalnız JSON qaytar: {\"answer\": \"qısa cavab və izah\", " +
                "\"action\": \"answer\" | \"scroll\" | \"none\", " +
                "\"tap\": {\"x\": int, \"y\": int} və ya null}. " +
                "Ekranda sual və cavab variantları varsa: sualı həll et və düzgün variantı seç " +
                "(action=answer, tap=həmin variantın mərkəzi). " +
                "Sual görünür, amma cavab variantları ekranın altında kəsilibsə action=scroll, tap=null. " +
                "Sual yoxdursa action=none, tap=null. " + coordRule
            ph == PH_CONT -> "Bu ekran şəklində davam etdirmə düyməsini tap. " +
                "Yalnız JSON qaytar: {\"answer\": \"nə gördüyün qısa\", " +
                "\"action\": \"continue\" | \"check\" | \"none\", " +
                "\"tap\": {\"x\": int, \"y\": int} və ya null}. " +
                "'Continue / Davam / Next / Növbəti' düyməsi varsa action=continue. " +
                "Yalnız 'Check / Submit / Yoxla' düyməsi varsa action=check. " +
                "Heç biri yoxdursa action=none, tap=null. " + coordRule
            else -> basePrompt +
                "\n\nYalnız JSON qaytar: {\"answer\": \"qısa cavab və izah\", " +
                "\"action\": \"answer\" | \"check\" | \"continue\" | \"none\", " +
                "\"tap\": {\"x\": int, \"y\": int} və ya null}. " +
                "Cavablandırılmamış sual varsa düzgün variantı seç (action=answer). " +
                "Variant seçilibsə və Check düyməsi varsa ona bas (action=check). " +
                "Nəticə göstərilibsə və Continue düyməsi varsa ona bas (action=continue). " +
                "Heç nə yoxdursa action=none, tap=null. " + coordRule
        }

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)

        val body = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray()
                        .put(JSONObject().put("text", prompt))
                        .put(
                            JSONObject().put(
                                "inline_data",
                                JSONObject().put("mime_type", "image/jpeg").put("data", b64)
                            )
                        )
                )
            )
        )
        if (autoTap) {
            body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        }

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20000
            conn.readTimeout = 120000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                val msg = try {
                    JSONObject(text).getJSONObject("error").getString("message")
                } catch (e: Exception) {
                    text.take(300)
                }
                return Solved("Gemini xətası ($code): $msg", null, null, "none", true)
            }

            val cands = JSONObject(text).optJSONArray("candidates")
            if (cands == null || cands.length() == 0) {
                return Solved("Gemini cavab qaytarmadı (məzmun bloklanmış ola bilər).", null, null, "none", true)
            }
            val parts = cands.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.getJSONObject(i).optString("text"))
                }
            }
            val raw = sb.toString().trim()
            if (raw.isEmpty()) return Solved("Boş cavab gəldi.", null, null, "none", true)
            if (!autoTap) return Solved(raw, null, null)

            return try {
                val clean = raw.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val obj = JSONObject(clean)
                val answer = obj.optString("answer").ifEmpty { raw }
                val action = obj.optString("action", "answer")
                val tap = obj.optJSONObject("tap")
                val x = tap?.optInt("x", -1) ?: -1
                val y = tap?.optInt("y", -1) ?: -1
                if (action != "none" && x in 0..1000 && y in 0..1000) Solved(answer, x, y, action)
                else Solved(
                    answer + "\n\n[model: action=$action, tap=${tap ?: "null"}]",
                    null, null, if (action == "scroll") "scroll" else "none"
                )
            } catch (e: Exception) {
                Solved(raw, null, null, "none")
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun onDestroy() {
        running = false
        loopId++
        handler.removeCallbacksAndMessages(null)
        try { button?.let { wm.removeView(it) } } catch (_: Exception) {}
        try { panel?.let { wm.removeView(it) } } catch (_: Exception) {}
        button = null
        panel = null
        vdisplay?.release()
        reader?.close()
        projection?.stop()
        projection = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.screensolver.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "solver_channel"
        private const val MAX_STEPS = 500
        private const val PH_SOLVE = 0
        private const val PH_CONT = 1
        private const val PH_GENERIC = 2
        private val CONT_LABELS = listOf(
            "continue", "next", "davam", "davam et", "növbəti", "devam", "devam et"
        )
        private val CHECK_LABELS = listOf("check", "submit", "yoxla", "təsdiq et", "təsdiqlə")
    }
}
