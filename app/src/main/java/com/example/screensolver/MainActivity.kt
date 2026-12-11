package com.example.screensolver

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {

    private val reqCapture = 100
    private val reqOverlay = 101

    private lateinit var keyEt: EditText
    private lateinit var modelEt: EditText
    private lateinit var promptEt: EditText
    private lateinit var autoSw: Switch
    private lateinit var loopSw: Switch
    private lateinit var delayEt: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(20))
        }

        fun label(t: String) = TextView(this).apply {
            text = t
            textSize = 14f
            setPadding(0, dp(16), 0, dp(4))
        }

        root.addView(TextView(this).apply {
            text = "Screen Solver"
            textSize = 26f
        })
        root.addView(TextView(this).apply {
            text = "Ekrandakı tapşırığı Gemini ilə həll edir, cavabı altda göstərir."
            textSize = 14f
            setPadding(0, dp(6), 0, 0)
        })

        root.addView(label("Gemini API açarı (aistudio.google.com/apikey)"))
        keyEt = EditText(this).apply {
            setSingleLine(true)
            setText(prefs.getString(P_KEY, ""))
        }
        root.addView(keyEt, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        root.addView(label("Model"))
        modelEt = EditText(this).apply {
            setSingleLine(true)
            setText(prefs.getString(P_MODEL, DEFAULT_MODEL).let { if (it == null || it in OLD_MODELS) DEFAULT_MODEL else it })
        }
        root.addView(modelEt, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        root.addView(label("Təlimat (prompt)"))
        promptEt = EditText(this).apply {
            setText(prefs.getString(P_PROMPT, DEFAULT_PROMPT))
            minLines = 3
        }
        root.addView(promptEt, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        autoSw = Switch(this).apply {
            text = "Cavaba avtomatik toxun (Əlçatımlılıq xidməti lazımdır)"
            isChecked = prefs.getBoolean(P_AUTOTAP, true)
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(autoSw, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        loopSw = Switch(this).apply {
            text = "Tam avtomatik rejim: özü həll edir, gözləyir, \"Davam\"a basır, təkrarlayır"
            isChecked = prefs.getBoolean(P_LOOP, true)
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(loopSw, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        root.addView(label("Cavabdan sonra gözləmə, panel gizli (saniyə)"))
        delayEt = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(prefs.getInt(P_DELAY, DEFAULT_DELAY).toString())
        }
        root.addView(delayEt, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        val start = Button(this).apply {
            text = "Başlat"
            setOnClickListener { startFlow() }
        }
        root.addView(start, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(24) })

        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun startFlow() {
        val key = keyEt.text.toString().trim()
        if (key.isEmpty()) {
            Toast.makeText(this, "API açarını daxil edin", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(P_KEY, key)
            .putString(P_MODEL, modelEt.text.toString().trim().ifEmpty { DEFAULT_MODEL })
            .putBoolean(P_AUTOTAP, autoSw.isChecked || loopSw.isChecked)
            .putBoolean(P_LOOP, loopSw.isChecked)
            .putInt(P_DELAY, (delayEt.text.toString().toIntOrNull() ?: DEFAULT_DELAY).coerceIn(1, 60))
            .putString(P_PROMPT, promptEt.text.toString().trim().ifEmpty { DEFAULT_PROMPT })
            .apply()

        if ((autoSw.isChecked || loopSw.isChecked) && TapService.instance == null) {
            Toast.makeText(
                this,
                "Əlçatımlılıqda \"Screen Solver Toxunma\" xidmətini aktiv edin, sonra geri qayıdıb yenidən Başlat basın",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "\"Digər proqramların üstündə göstər\" icazəsini verin", Toast.LENGTH_LONG).show()
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                reqOverlay
            )
            return
        }
        requestCapture()
    }

    private fun requestCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), reqCapture)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            reqOverlay -> {
                if (Settings.canDrawOverlays(this)) requestCapture()
                else Toast.makeText(this, "İcazə verilmədi", Toast.LENGTH_SHORT).show()
            }
            reqCapture -> {
                if (resultCode == RESULT_OK && data != null) {
                    val i = Intent(this, CaptureService::class.java)
                        .putExtra(CaptureService.EXTRA_CODE, resultCode)
                        .putExtra(CaptureService.EXTRA_DATA, data)
                    startForegroundService(i)
                    Toast.makeText(this, "Üzən \"AI\" düyməsi aktivdir", Toast.LENGTH_LONG).show()
                    moveTaskToBack(true)
                } else {
                    Toast.makeText(this, "Ekran yazma icazəsi verilmədi", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        const val PREFS = "solver_prefs"
        const val P_KEY = "api_key"
        const val P_MODEL = "model"
        const val P_PROMPT = "prompt"
        const val P_AUTOTAP = "autotap"
        const val P_LOOP = "loop"
        const val P_DELAY = "wait_seconds"
        const val DEFAULT_DELAY = 8
        const val DEFAULT_MODEL = "gemini-3.5-flash"
        val OLD_MODELS = setOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")
        const val DEFAULT_PROMPT =
            "Bu ekran şəklindəki bütün sual, tapşırıq və ya məsələləri həll et. " +
            "Əvvəlcə qısa cavabı yaz, sonra lazım olsa qısa izah ver. " +
            "Cavabı ekrandakı dildə yaz."
    }
}
