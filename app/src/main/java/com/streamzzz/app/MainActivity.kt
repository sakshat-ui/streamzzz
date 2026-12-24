package com.streamzzz.app

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    // Colours
    private val BG = 0xFF0E1117.toInt()
    private val CARD = 0xFF181C25.toInt()
    private val FIELD = 0xFF222836.toInt()
    private val TEXT = 0xFFE8EAF0.toInt()
    private val MUTED = 0xFF8A93A6.toInt()
    private val ACCENT = 0xFF7C6CFF.toInt()
    private val LIVE_RED = 0xFFFF4D6D.toInt()

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // Options
    private val qualities = listOf(360, 480, 720, 1080, 1440)
    private val fpsOptions = listOf(30, 60, 90, 120, 144)
    private val orientationNames = listOf("Landscape", "Portrait", "Auto")
    private val audioNames = listOf("Mic + Game audio", "Game audio only", "Mic only")
    private val audioKeys = listOf("mix", "game", "mic")
    private val modeNames = listOf("Normal", "Advanced")

    private lateinit var prefs: SharedPreferences
    private lateinit var urlInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var bitrateInput: EditText
    private lateinit var statusView: TextView
    private lateinit var startBtn: Button
    private var ready = false

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) {
                askScreenCapture()
            } else {
                setStatusText("Microphone permission is needed to stream audio.")
            }
        }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val data = r.data
            if (r.resultCode == RESULT_OK && data != null) {
                launchService(r.resultCode, data)
            } else {
                setStatusText("Screen capture was not allowed.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("streamzzz", MODE_PRIVATE)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        applyOrientation(prefs.getInt("orientation", 0))
        setContentView(buildUi())
        window.decorView.post { ready = true }
    }

    override fun onResume() {
        super.onResume()
        StreamService.listener = { runOnUiThread { render() } }
        render()
    }

    override fun onPause() {
        saveText()
        StreamService.listener = null
        super.onPause()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply { setBackgroundColor(BG) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))

        col.addView(TextView(this).apply {
            text = "Streamzzz"
            setTextColor(TEXT)
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
        })
        col.addView(TextView(this).apply {
            text = "Lag-free Free Fire live streaming"
            setTextColor(MUTED)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(16))
        })

        // STREAM
        urlInput = input(
            "rtmp://a.rtmp.youtube.com/live2",
            prefs.getString("url", "rtmp://a.rtmp.youtube.com/live2") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        keyInput = input(
            "Stream key",
            prefs.getString("key", "") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        col.addView(
            card(
                "STREAM",
                field("Stream URL", urlInput),
                field("Stream key", keyInput),
                hint("In YouTube Studio, open Go live, then Stream, and copy the stream URL and key.")
            )
        )

        // VIDEO
        val qualityBox = spinner(qualities.map { "${it}p" }, prefs.getInt("q", 2)) { pos ->
            prefs.edit().putInt("q", pos).apply()
            if (ready) autoBitrate()
        }
        val fpsBox = spinner(fpsOptions.map { "$it fps" }, prefs.getInt("fps", 1)) { pos ->
            prefs.edit().putInt("fps", pos).apply()
            if (ready) autoBitrate()
        }
        bitrateInput = input(
            "Bitrate in kbps",
            prefs.getString("kbps", null) ?: suggestKbps(qualities[prefs.getInt("q", 2)], fpsOptions[prefs.getInt("fps", 1)]).toString(),
            InputType.TYPE_CLASS_NUMBER
        )
        val orientationBox = spinner(orientationNames, prefs.getInt("orientation", 0)) { pos ->
            prefs.edit().putInt("orientation", pos).apply()
            if (ready) applyOrientation(pos)
        }
        col.addView(
            card(
                "VIDEO",
                field("Quality", qualityBox),
                field("Frame rate", fpsBox),
                hint("YouTube usually plays live streams at up to 60 fps. Your real fps is also limited by your screen refresh rate."),
                field("Bitrate (kbps)", bitrateInput),
                field("Screen orientation", orientationBox)
            )
        )

        // AUDIO
        val audioBox = spinner(audioNames, prefs.getInt("audio", 0)) { pos ->
            prefs.edit().putInt("audio", pos).apply()
        }
        col.addView(card("AUDIO", field("Audio source", audioBox)))

        // MODE
        val modeBox = spinner(modeNames, prefs.getInt("mode", 0)) { pos ->
            prefs.edit().putInt("mode", pos).apply()
        }
        col.addView(
            card(
                "MODE",
                field("Performance mode", modeBox),
                hint("Advanced keeps the CPU and Wi-Fi at full speed. It can make the phone warm.")
            )
        )

        // STATUS + BUTTON
        statusView = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(12))
        }
        startBtn = Button(this).apply {
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { onStartClicked() }
        }
        col.addView(statusView, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(startBtn, LinearLayout.LayoutParams(MATCH, WRAP))

        return scroll
    }

    private fun render() {
        statusView.text = StreamService.statusText
        statusView.setTextColor(if (StreamService.live) LIVE_RED else MUTED)
        if (StreamService.active) {
            startBtn.text = "Stop stream"
            startBtn.background = rounded(LIVE_RED, 16)
        } else {
            startBtn.text = "Go live"
            startBtn.background = rounded(ACCENT, 16)
        }
    }

    private fun setStatusText(text: String) {
        statusView.text = text
        statusView.setTextColor(MUTED)
    }

    // ------------------------------------------------------------ actions

    private fun onStartClicked() {
        if (StreamService.active) {
            startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
            return
        }
        val url = urlInput.text.toString().trim()
        val key = keyInput.text.toString().trim()
        val kbps = bitrateInput.text.toString().trim().toIntOrNull()
        if (url.isEmpty() || key.isEmpty()) {
            setStatusText("Enter the stream URL and the stream key first.")
            return
        }
        if (kbps == null || kbps < 300) {
            setStatusText("Bitrate must be at least 300 kbps.")
            return
        }
        saveText()

        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) askScreenCapture() else permLauncher.launch(missing.toTypedArray())
    }

    private fun askScreenCapture() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        captureLauncher.launch(intent)
    }

    private fun launchService(code: Int, data: Intent) {
        val q = qualities[prefs.getInt("q", 2)]
        val fps = fpsOptions[prefs.getInt("fps", 1)]
        val (w, h) = streamSize(q, prefs.getInt("orientation", 0))
        val base = urlInput.text.toString().trim().trimEnd('/')
        val key = keyInput.text.toString().trim()
        val kbps = bitrateInput.text.toString().trim().toIntOrNull() ?: suggestKbps(q, fps)

        val i = Intent(this, StreamService::class.java)
            .setAction(StreamService.ACTION_START)
            .putExtra(StreamService.EXTRA_CODE, code)
            .putExtra(StreamService.EXTRA_DATA, data)
            .putExtra(StreamService.EXTRA_URL, "$base/$key")
            .putExtra(StreamService.EXTRA_W, w)
            .putExtra(StreamService.EXTRA_H, h)
            .putExtra(StreamService.EXTRA_FPS, fps)
            .putExtra(StreamService.EXTRA_KBPS, kbps)
            .putExtra(StreamService.EXTRA_AUDIO, audioKeys[prefs.getInt("audio", 0)])
            .putExtra(StreamService.EXTRA_ADVANCED, prefs.getInt("mode", 0) == 1)
        ContextCompat.startForegroundService(this, i)
        setStatusText("Starting...")
    }

    // ------------------------------------------------------------ helpers

    private fun hasMic() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun saveText() {
        if (!::urlInput.isInitialized) return
        prefs.edit()
            .putString("url", urlInput.text.toString().trim())
            .putString("key", keyInput.text.toString().trim())
            .putString("kbps", bitrateInput.text.toString().trim())
            .apply()
    }

    private fun autoBitrate() {
        val q = qualities[prefs.getInt("q", 2)]
        val fps = fpsOptions[prefs.getInt("fps", 1)]
        bitrateInput.setText(suggestKbps(q, fps).toString())
    }

    private fun suggestKbps(q: Int, fps: Int): Int {
        val base = when (q) {
            360 -> 800
            480 -> 1500
            720 -> 3500
            1080 -> 6000
            else -> 12000
        }
        return if (fps > 30) base * 3 / 2 else base
    }

    private fun applyOrientation(idx: Int) {
        requestedOrientation = when (idx) {
            0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Output size follows the real screen shape so the picture is never stretched.
    private fun streamSize(quality: Int, orientationIdx: Int): Pair<Int, Int> {
        val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val longSide = maxOf(b.width(), b.height()).toDouble()
        val shortSide = minOf(b.width(), b.height()).toDouble()
        val longOut = (Math.round(quality * longSide / shortSide / 8.0) * 8).toInt()
        val landscape = when (orientationIdx) {
            0 -> true
            1 -> false
            else -> resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        return if (landscape) Pair(longOut, quality) else Pair(quality, longOut)
    }

    // ------------------------------------------------------- view builders

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun card(title: String, vararg views: View): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 20)
            setPadding(dp(16), dp(14), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        }
        box.addView(TextView(this).apply {
            text = title
            setTextColor(ACCENT)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(10))
        })
        views.forEach { box.addView(it) }
        return box
    }

    private fun field(label: String, view: View): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
        }
        box.addView(TextView(this).apply {
            text = label
            setTextColor(MUTED)
            textSize = 12f
            setPadding(dp(2), 0, 0, dp(4))
        })
        box.addView(view, LinearLayout.LayoutParams(MATCH, WRAP))
        return box
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(MUTED)
        textSize = 11f
        setPadding(dp(2), 0, 0, dp(10))
    }

    private fun input(hint: String, value: String, type: Int) = EditText(this).apply {
        setText(value)
        this.hint = hint
        inputType = type
        setSingleLine(true)
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        textSize = 15f
        background = rounded(FIELD, 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val sp = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                items
            )
            setSelection(selected)
            background = null
            setPadding(dp(8), dp(10), dp(30), dp(10))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    onPick(pos)
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        return FrameLayout(this).apply {
            background = rounded(FIELD, 12)
            addView(sp, FrameLayout.LayoutParams(MATCH, WRAP))
            addView(
                TextView(context).apply {
                    text = "\u25BE"
                    setTextColor(MUTED)
                    textSize = 16f
                },
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = dp(14)
                }
            )
        }
    }
}
