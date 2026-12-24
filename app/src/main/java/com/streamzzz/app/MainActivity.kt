package com.streamzzz.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import androidx.core.app.NotificationManagerCompat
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
    private val YELLOW = 0xFFFFC933.toInt()

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // Options
    private val methodNames = listOf("YouTube account (no stream key)", "Stream key")
    private val qualities = listOf(360, 480, 720, 1080, 1440)
    private val fpsOptions = listOf(30, 60, 90, 120, 144)
    private val bitrateModes = listOf("Auto (recommended)", "Custom")
    private val orientationNames = listOf("Landscape", "Portrait", "Auto")
    private val audioNames = listOf("Mic + Game audio", "Game audio only", "Mic only")
    private val audioKeys = listOf("mix", "game", "mic")
    private val modeNames = listOf("Normal", "Advanced")
    private val overlayNames = listOf("On", "Off")
    private val privacyNames = listOf("Public", "Unlisted", "Private")
    private val privacyKeys = listOf("public", "unlisted", "private")

    private lateinit var prefs: SharedPreferences
    private lateinit var urlInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var bitrateInput: EditText
    private lateinit var clientIdInput: EditText
    private lateinit var clientSecretInput: EditText
    private lateinit var titleInput: EditText
    private lateinit var descInput: EditText
    private lateinit var statusView: TextView
    private lateinit var codeView: TextView
    private lateinit var channelView: TextView
    private lateinit var startBtn: Button
    private lateinit var connectBtn: Button
    private lateinit var keyBox: LinearLayout
    private lateinit var accountBox: LinearLayout
    private lateinit var setupBox: LinearLayout
    private lateinit var connectedBox: LinearLayout
    private lateinit var customBitrateBox: LinearLayout
    private var ready = false
    private var connecting = false
    private var resumed = false
    private var pollInFlight = false

    private val handler = Handler(Looper.getMainLooper())
    private val pollRunnable = Runnable { pollOnce() }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) {
                afterPermissions()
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
        refreshAccountUi()
        updateBitrateUi()
        window.decorView.post { ready = true }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        StreamService.listener = { runOnUiThread { render() } }
        render()

        // Coming back from the Google page: check right away if the code was approved.
        if (!YouTubeApi.isConnected(prefs) && hasPendingCode()) {
            connecting = true
            connectBtn.text = "Waiting for Google..."
            codeView.text = prefs.getString("dc_user", "") ?: ""
            codeView.visibility = View.VISIBLE
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(pollRunnable)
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

        // GO LIVE (method, stream key box, YouTube account box)
        val methodBox = spinner(methodNames, prefs.getInt("method", 0)) { pos ->
            prefs.edit().putInt("method", pos).apply()
            if (ready) refreshAccountUi()
        }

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
        keyBox = column(
            field("Stream URL", urlInput),
            field("Stream key", keyInput),
            hint("In YouTube Studio, open Go live, then Stream, and copy the stream URL and key.")
        )

        clientIdInput = input(
            "Google client ID",
            prefs.getString("g_id", "") ?: "",
            InputType.TYPE_CLASS_TEXT
        )
        clientSecretInput = input(
            "Google client secret",
            prefs.getString("g_secret", "") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        connectBtn = smallButton("Connect YouTube", ACCENT) { connectYouTube() }
        codeView = TextView(this).apply {
            setTextColor(YELLOW)
            textSize = 24f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
            visibility = View.GONE
        }
        setupBox = column(
            field("Google client ID", clientIdInput),
            field("Google client secret", clientSecretInput),
            hint("Create an OAuth client of type TVs and Limited Input devices in Google Cloud Console and paste its ID and secret here."),
            connectBtn,
            codeView
        )

        channelView = TextView(this).apply {
            setTextColor(YELLOW)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2), 0, 0, dp(10))
        }
        titleInput = input(
            "Stream title",
            prefs.getString("title", "Free Fire Live") ?: "",
            InputType.TYPE_CLASS_TEXT
        )
        descInput = input(
            "Description",
            prefs.getString("desc", "") ?: "",
            InputType.TYPE_CLASS_TEXT
        )
        val privacyBox = spinner(privacyNames, prefs.getInt("privacy", 0)) { pos ->
            prefs.edit().putInt("privacy", pos).apply()
        }
        val disconnectBtn = smallButton("Disconnect YouTube", FIELD) {
            YouTubeApi.disconnect(prefs)
            refreshAccountUi()
            setStatusText("YouTube disconnected.")
        }
        connectedBox = column(
            channelView,
            field("Stream title", titleInput),
            field("Description", descInput),
            field("Privacy", privacyBox),
            disconnectBtn
        )
        accountBox = column(setupBox, connectedBox)

        col.addView(card("GO LIVE", field("Go live with", methodBox), keyBox, accountBox))

        // VIDEO
        val qualityBox = spinner(qualities.map { "${it}p" }, prefs.getInt("q", 2)) { pos ->
            prefs.edit().putInt("q", pos).apply()
        }
        val fpsBox = spinner(fpsOptions.map { "$it fps" }, prefs.getInt("fps", 1)) { pos ->
            prefs.edit().putInt("fps", pos).apply()
        }
        val bitrateModeBox = spinner(bitrateModes, prefs.getInt("bmode", 0)) { pos ->
            prefs.edit().putInt("bmode", pos).apply()
            if (ready) updateBitrateUi()
        }
        bitrateInput = input(
            "Bitrate in kbps",
            prefs.getString("kbps", null)
                ?: autoKbps(qualities[prefs.getInt("q", 2)], fpsOptions[prefs.getInt("fps", 1)]).toString(),
            InputType.TYPE_CLASS_NUMBER
        )
        customBitrateBox = field("Custom bitrate (kbps)", bitrateInput)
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
                field("Bitrate", bitrateModeBox),
                customBitrateBox,
                hint("Auto picks a safe bitrate and lowers it by itself if your internet gets slow."),
                field("Screen orientation", orientationBox)
            )
        )

        // AUDIO
        val audioBox = spinner(audioNames, prefs.getInt("audio", 0)) { pos ->
            prefs.edit().putInt("audio", pos).apply()
        }
        col.addView(card("AUDIO", field("Audio source", audioBox)))

        // MODE + OVERLAY
        val modeBox = spinner(modeNames, prefs.getInt("mode", 0)) { pos ->
            prefs.edit().putInt("mode", pos).apply()
        }
        val overlayBox = spinner(overlayNames, prefs.getInt("overlay", 0)) { pos ->
            prefs.edit().putInt("overlay", pos).apply()
        }
        col.addView(
            card(
                "MODE",
                field("Performance mode", modeBox),
                hint("Advanced keeps the CPU and Wi-Fi at full speed. It can make the phone warm."),
                field("Chat overlay", overlayBox),
                hint("Shows a small chat button over your game. It needs the Display over other apps permission.")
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

    private fun refreshAccountUi() {
        val account = accountMode()
        accountBox.visibility = if (account) View.VISIBLE else View.GONE
        keyBox.visibility = if (account) View.GONE else View.VISIBLE
        val connected = YouTubeApi.isConnected(prefs)
        setupBox.visibility = if (connected) View.GONE else View.VISIBLE
        connectedBox.visibility = if (connected) View.VISIBLE else View.GONE
        val name = prefs.getString("yt_channel", "") ?: ""
        channelView.text = if (name.isEmpty()) "YouTube connected" else "Connected as $name"
    }

    private fun updateBitrateUi() {
        customBitrateBox.visibility = if (autoBitrate()) View.GONE else View.VISIBLE
    }

    private fun render() {
        if (StreamService.active || StreamService.statusText != "Ready") {
            statusView.text = StreamService.statusText
            statusView.setTextColor(if (StreamService.live) LIVE_RED else MUTED)
        }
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

    // ------------------------------------------------------- YouTube sign-in

    private fun accountMode() = prefs.getInt("method", 0) == 0
    private fun autoBitrate() = prefs.getInt("bmode", 0) == 0
    private fun overlayOn() = prefs.getInt("overlay", 0) == 0

    private fun hasPendingCode() =
        prefs.getString("dc_code", null) != null &&
            System.currentTimeMillis() < prefs.getLong("dc_expiry", 0L)

    private fun clearPendingCode() {
        prefs.edit().remove("dc_code").remove("dc_expiry").remove("dc_user").remove("dc_wait").apply()
    }

    private fun connectYouTube() {
        if (connecting) return
        val cid = clientIdInput.text.toString().trim()
        val secret = clientSecretInput.text.toString().trim()
        if (cid.isEmpty() || secret.isEmpty()) {
            setStatusText("Paste your Google client ID and client secret first.")
            return
        }
        saveText()
        connecting = true
        connectBtn.text = "Waiting for Google..."
        setStatusText("Contacting Google...")

        Thread {
            try {
                val dc = YouTubeApi.startDeviceFlow(cid)
                prefs.edit()
                    .putString("dc_code", dc.deviceCode)
                    .putString("dc_user", dc.userCode)
                    .putLong("dc_expiry", System.currentTimeMillis() + dc.expiresSec * 1000L)
                    .putInt("dc_wait", dc.intervalSec + 1)
                    .apply()
                runOnUiThread {
                    codeView.text = dc.userCode
                    codeView.visibility = View.VISIBLE
                    setStatusText("Enter this code on the Google page, approve, then come back to this app.")
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("code", dc.userCode))
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dc.url)))
                    } catch (ignored: Exception) {
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { finishConnect(e.message ?: "Sign-in failed.") }
            }
        }.start()
    }

    // Asks Google once if the code was approved. Keeps repeating while the app is open.
    private fun pollOnce() {
        if (pollInFlight) return
        if (!hasPendingCode()) {
            if (connecting) finishConnect("The code expired. Tap Connect YouTube again.")
            return
        }
        pollInFlight = true
        val cid = prefs.getString("g_id", "") ?: ""
        val secret = prefs.getString("g_secret", "") ?: ""
        val device = prefs.getString("dc_code", "") ?: ""
        val waitMs = prefs.getInt("dc_wait", 6) * 1000L

        Thread {
            var tokens: YouTubeApi.Tokens? = null
            var fatal: String? = null
            try {
                tokens = YouTubeApi.pollDeviceToken(cid, secret, device)
            } catch (e: YouTubeApi.ApiException) {
                fatal = e.message ?: "Sign-in failed."
            } catch (e: Exception) {
                // Network hiccup: keep waiting and try again.
            }

            var channel: String? = null
            if (tokens != null) {
                try {
                    YouTubeApi.saveTokens(prefs, tokens)
                    channel = YouTubeApi.channelName(tokens.access)
                    prefs.edit().putString("yt_channel", channel).apply()
                } catch (e: Exception) {
                    YouTubeApi.disconnect(prefs)
                    fatal = e.message ?: "Could not read your YouTube channel."
                }
            }

            runOnUiThread {
                pollInFlight = false
                if (channel != null) {
                    clearPendingCode()
                    finishConnect("YouTube connected as $channel.")
                } else if (fatal != null) {
                    clearPendingCode()
                    finishConnect(fatal)
                } else if (resumed) {
                    handler.postDelayed(pollRunnable, waitMs)
                }
            }
        }.start()
    }

    private fun finishConnect(message: String) {
        connecting = false
        connectBtn.text = "Connect YouTube"
        codeView.visibility = View.GONE
        refreshAccountUi()
        setStatusText(message)
    }

    // ------------------------------------------------------------ go live

    private fun onStartClicked() {
        if (StreamService.active) {
            startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
            return
        }
        if (connecting) {
            setStatusText("Finish the YouTube sign-in first.")
            return
        }
        if (!autoBitrate()) {
            val kbps = bitrateInput.text.toString().trim().toIntOrNull()
            if (kbps == null || kbps < 300) {
                setStatusText("Custom bitrate must be at least 300 kbps.")
                return
            }
        }
        if (accountMode()) {
            if (!YouTubeApi.isConnected(prefs)) {
                setStatusText("Connect your YouTube account first.")
                return
            }
            if (titleInput.text.toString().isBlank()) {
                setStatusText("Enter a title for your live stream.")
                return
            }
        } else {
            if (urlInput.text.toString().isBlank() || keyInput.text.toString().isBlank()) {
                setStatusText("Enter the stream URL and the stream key first.")
                return
            }
        }
        saveText()

        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) afterPermissions() else permLauncher.launch(missing.toTypedArray())
    }

    private fun afterPermissions() {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            setStatusText("Turn on notifications for Streamzzz so you can control the stream from the notification, then tap Go live again.")
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            return
        }
        if (overlayOn() && !Settings.canDrawOverlays(this)) {
            setStatusText("Allow Display over other apps for Streamzzz, then tap Go live again.")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        askScreenCapture()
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
        if (!accountMode()) {
            prefs.edit().remove("last_chat_id").apply()
            val base = urlInput.text.toString().trim().trimEnd('/')
            val key = keyInput.text.toString().trim()
            startServiceWith(code, data, "$base/$key")
            return
        }

        setStatusText("Creating your live stream on YouTube...")
        val title = titleInput.text.toString().trim().take(100)
        val desc = descInput.text.toString().trim()
        val privacy = privacyKeys[prefs.getInt("privacy", 0)]
        Thread {
            try {
                val token = YouTubeApi.validAccessToken(prefs)
                val info = YouTubeApi.createLive(token, title, desc, privacy)
                prefs.edit()
                    .putString("last_chat_id", info.liveChatId)
                    .putString("last_broadcast", info.broadcastId)
                    .apply()
                runOnUiThread { startServiceWith(code, data, info.rtmpUrl) }
            } catch (e: Exception) {
                runOnUiThread { setStatusText(e.message ?: "Could not create the live stream.") }
            }
        }.start()
    }

    private fun startServiceWith(code: Int, data: Intent, url: String) {
        val q = qualities[prefs.getInt("q", 2)]
        val fps = fpsOptions[prefs.getInt("fps", 1)]
        val (w, h) = streamSize(q, prefs.getInt("orientation", 0))
        val auto = autoBitrate()
        val kbps = if (auto) {
            autoKbps(q, fps)
        } else {
            bitrateInput.text.toString().trim().toIntOrNull() ?: autoKbps(q, fps)
        }

        val i = Intent(this, StreamService::class.java)
            .setAction(StreamService.ACTION_START)
            .putExtra(StreamService.EXTRA_CODE, code)
            .putExtra(StreamService.EXTRA_DATA, data)
            .putExtra(StreamService.EXTRA_URL, url)
            .putExtra(StreamService.EXTRA_W, w)
            .putExtra(StreamService.EXTRA_H, h)
            .putExtra(StreamService.EXTRA_FPS, fps)
            .putExtra(StreamService.EXTRA_KBPS, kbps)
            .putExtra(StreamService.EXTRA_ADAPTIVE, auto)
            .putExtra(StreamService.EXTRA_OVERLAY, overlayOn())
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
            .putString("g_id", clientIdInput.text.toString().trim())
            .putString("g_secret", clientSecretInput.text.toString().trim())
            .putString("title", titleInput.text.toString())
            .putString("desc", descInput.text.toString())
            .apply()
    }

    // Safe starting bitrate. The stream lowers it by itself if the internet is slow.
    private fun autoKbps(q: Int, fps: Int): Int {
        val base = when (q) {
            360 -> 700
            480 -> 1000
            720 -> 2200
            1080 -> 4000
            else -> 7000
        }
        val mult = when {
            fps <= 30 -> 1.0
            fps <= 60 -> 1.35
            else -> 1.6
        }
        return (Math.round(base * mult / 100.0) * 100).toInt()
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

    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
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

    private fun smallButton(text: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        background = rounded(color, 12)
        setPadding(0, dp(10), 0, dp(10))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
        setOnClickListener { onClick() }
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
