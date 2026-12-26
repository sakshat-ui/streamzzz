package com.streamzzz.app

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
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
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlin.math.min

class MainActivity : ComponentActivity() {

    // Colours
    private val BG1 = 0xFF0E0A15.toInt()
    private val BG2 = 0xFF050407.toInt()
    private val SURFACE = 0xFF14101B.toInt()
    private val BORDER = 0xFF251F2E.toInt()
    private val FIELD = 0xFF1D1726.toInt()
    private val TINT = 0xFF2A1626.toInt()
    private val TEXT = 0xFFF4EEF7.toInt()
    private val SOFT = 0xFFCFC6D6.toInt()
    private val MUTED = 0xFF8E8499.toInt()
    private val ACCENT = 0xFFFF4FA3.toInt()
    private val ACCENT2 = 0xFFFF86C2.toInt()
    private val LIVE = 0xFFFF3B6B.toInt()
    private val AMBER = 0xFFFFC933.toInt()

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // Options
    private val methodNames = listOf("YouTube account", "Stream key")
    private val qualities = listOf(360, 480, 720, 1080, 1440)
    private val fpsOptions = listOf(30, 60, 90, 120, 144)
    private val orientationNames = listOf("Landscape", "Portrait", "Auto")
    private val audioNames = listOf("Mic + Game audio", "Game audio only", "Mic only")
    private val audioKeys = listOf("mix", "game", "mic")
    private val voiceNames = listOf("Original", "Deep", "Low", "High", "Chipmunk", "Robot")
    private val modeNames = listOf("Normal", "Advanced")
    private val privacyNames = listOf("Public", "Unlisted", "Private")
    private val privacyKeys = listOf("public", "unlisted", "private")
    private val defaultUrl = "rtmp://a.rtmp.youtube.com/live2"

    private lateinit var prefs: SharedPreferences
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var statusLine: TextView
    private lateinit var goBtn: TextView
    private lateinit var chipText: TextView
    private lateinit var chipDot: View
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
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
        window.statusBarColor = BG1
        window.navigationBarColor = BG2
        setContentView(buildRoot())
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        StreamService.listener = { runOnUiThread { render() } }
        render()

        // Coming back from the Google page: check right away if the code was approved.
        if (!YouTubeApi.isConnected(prefs) && hasPendingCode() && !pollInFlight) {
            connecting = true
            rebuild()
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(pollRunnable)
        StreamService.listener = null
        super.onPause()
    }

    // ---------------------------------------------------------------- layout

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(BG1, BG2))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(6))
        }
        header.addView(
            TextView(this).apply {
                text = "\u25B6\uFE0E"
                setTextColor(Color.BLACK)
                textSize = 16f
                gravity = Gravity.CENTER
                background = rounded(Color.WHITE, 11)
            },
            LinearLayout.LayoutParams(dp(38), dp(38))
        )
        header.addView(
            TextView(this).apply {
                text = "Streamzzz"
                setTextColor(TEXT)
                textSize = 26f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        chipDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(MUTED)
            }
        }
        chipText = TextView(this).apply {
            setTextColor(TEXT)
            textSize = 13f
            setPadding(dp(8), 0, 0, 0)
        }
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(SURFACE)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), BORDER)
            }
            setPadding(dp(12), dp(7), dp(14), dp(7))
        }
        chip.addView(chipDot, LinearLayout.LayoutParams(dp(8), dp(8)))
        chip.addView(chipText)
        header.addView(chip)
        root.addView(header)

        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(20))
        }
        scroll.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val r = dp(26).toFloat()
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF0F0C14.toInt())
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), BORDER)
            }
            setPadding(dp(18), dp(12), dp(18), dp(16))
        }
        statusLine = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }
        goBtn = TextView(this).apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnClickListener { onStartClicked() }
        }
        dock.addView(statusLine, LinearLayout.LayoutParams(MATCH, WRAP))
        dock.addView(goBtn, LinearLayout.LayoutParams(MATCH, dp(56)))
        root.addView(dock)
        return root
    }

    private fun rebuild() {
        val y = scroll.scrollY
        content.removeAllViews()
        buildContent()
        scroll.post { scroll.scrollTo(0, y) }
        render()
    }

    private fun buildContent() {
        val account = accountMode()
        val connected = YouTubeApi.isConnected(prefs)
        val q = prefs.getInt("q", 2)
        val f = prefs.getInt("fps", 1)

        hero()
        CropEditor.addCard(this, content, prefs) { rebuild() }
        section("GO LIVE")
        card(
            row("\uD83D\uDCE1", "Go live with", null, methodNames[prefs.getInt("method", 0)]) {
                choose("Go live with", methodNames, prefs.getInt("method", 0)) { putInt("method", it) }
            }
        )

        if (account) {
            section("YOUTUBE ACCOUNT")
            val rows = ArrayList<View>()
            if (connected) {
                val name = prefs.getString("yt_channel", "") ?: ""
                rows.add(row("\uD83D\uDCFA", "Channel", "Connected", name.ifEmpty { "YouTube" }))
                rows.add(row("\u270F\uFE0F", "Stream title", null, prefs.getString("title", "Free Fire Live")) {
                    textSheet("Stream title", "Title", prefs.getString("title", "") ?: "", false, false) {
                        putString("title", it)
                    }
                })
                rows.add(row("\uD83D\uDCDD", "Description", null, shorten(prefs.getString("desc", "") ?: "", "None")) {
                    textSheet("Description", "Description", prefs.getString("desc", "") ?: "", false, false) {
                        putString("desc", it)
                    }
                })
                rows.add(row("\uD83D\uDD12", "Privacy", null, privacyNames[prefs.getInt("privacy", 0)]) {
                    choose("Privacy", privacyNames, prefs.getInt("privacy", 0)) { putInt("privacy", it) }
                })
                rows.add(row("\uD83D\uDEAA", "Disconnect YouTube", "Sign out of this channel", null, LIVE) {
                    confirmSheet("Disconnect YouTube?", "You can connect again any time.", "Disconnect") {
                        YouTubeApi.disconnect(prefs)
                        rebuild()
                        setStatusText("YouTube disconnected.")
                    }
                })
            } else {
                val idSet = (prefs.getString("g_id", "") ?: "").isNotEmpty()
                val secretSet = (prefs.getString("g_secret", "") ?: "").isNotEmpty()
                rows.add(row("\uD83C\uDD94", "Google client ID", null, if (idSet) "Set" else "Not set") {
                    textSheet("Google client ID", "Client ID", prefs.getString("g_id", "") ?: "", false, false) {
                        putString("g_id", it)
                    }
                })
                rows.add(row("\uD83D\uDD11", "Google client secret", null, if (secretSet) "Set" else "Not set") {
                    textSheet("Google client secret", "Client secret", prefs.getString("g_secret", "") ?: "", true, false) {
                        putString("g_secret", it)
                    }
                })
                if (hasPendingCode()) rows.add(codeRow())
                rows.add(
                    row(
                        "\uD83D\uDD17",
                        if (connecting) "Waiting for Google..." else "Connect YouTube",
                        "Sign in with a short code. Your password never enters this app.",
                        null, ACCENT
                    ) { connectYouTube() }
                )
            }
            card(*rows.toTypedArray())
            if (!connected) {
                note("Create an OAuth client of type TVs and Limited Input devices in Google Cloud Console, then set its ID and secret above.")
            }
        } else {
            section("STREAM KEY")
            card(
                row("\uD83C\uDF10", "Stream URL", null, shorten(prefs.getString("url", defaultUrl) ?: defaultUrl, defaultUrl)) {
                    textSheet("Stream URL", defaultUrl, prefs.getString("url", defaultUrl) ?: "", false, false) {
                        putString("url", it)
                    }
                },
                row(
                    "\uD83D\uDD11", "Stream key", "From YouTube Studio, Go live, Stream",
                    if ((prefs.getString("key", "") ?: "").isEmpty()) "Not set" else "\u2022\u2022\u2022\u2022\u2022\u2022"
                ) {
                    textSheet("Stream key", "Stream key", prefs.getString("key", "") ?: "", true, false) {
                        putString("key", it)
                    }
                }
            )
        }

        section("VIDEO")
        card(
            row("\uD83D\uDDA5\uFE0F", "Resolution", null, "${qualities[q]}p") {
                choose("Resolution", qualities.map { "${it}p" }, q) { putInt("q", it) }
            },
            row(
                "\uD83C\uDF9E\uFE0F", "Frame rate",
                "YouTube usually plays live at up to 60 fps. Your screen refresh rate also limits it.",
                "${fpsOptions[f]} fps"
            ) {
                choose("Frame rate", fpsOptions.map { "$it fps" }, f) { putInt("fps", it) }
            },
            row("\uD83D\uDCF6", "Bitrate", "Auto lowers it by itself if your internet slows down", bitrateLabel()) {
                chooseBitrate()
            },
            row(
                "\uD83D\uDD04", "Stream orientation", "Only the live video changes, not the app",
                orientationNames[prefs.getInt("orientation", 0)]
            ) {
                choose("Stream orientation", orientationNames, prefs.getInt("orientation", 0)) {
                    putInt("orientation", it)
                }
            }
        )

        section("AUDIO")
        card(
            row("\uD83C\uDFA7", "Audio source", null, audioNames[prefs.getInt("audio", 0)]) {
                choose("Audio source", audioNames, prefs.getInt("audio", 0)) { putInt("audio", it) }
            },
            row("\uD83C\uDFA4", "Voice changer", "Only changes your mic, not the game sound", voiceNames[prefs.getInt("voice", 0)]) {
                choose("Voice changer", voiceNames, prefs.getInt("voice", 0)) {
                    VoiceState.preset = it
                    putInt("voice", it)
                }
            },
            row("\uD83C\uDF99\uFE0F", "Mic volume", null, "${prefs.getInt("vol_mic", 100)}%") {
                volumeSheet("Mic volume", "vol_mic")
            },
            row("\uD83C\uDFAE", "Game volume", null, "${prefs.getInt("vol_game", 100)}%") {
                volumeSheet("Game volume", "vol_game")
            }
        )

        section("OVERLAY AND PERFORMANCE")
        card(
            switchRow(
                "\uD83D\uDCAC", "Chat overlay",
                "A small chat button over your game. Needs Display over other apps.",
                overlayOn()
            ) { prefs.edit().putInt("overlay", if (it) 0 else 1).apply() },
            row(
                "\u26A1", "Performance mode",
                "Advanced keeps CPU and Wi-Fi at full speed. The phone can get warm.",
                modeNames[prefs.getInt("mode", 0)]
            ) {
                choose("Performance mode", modeNames, prefs.getInt("mode", 0)) { putInt("mode", it) }
            }
        )

        section("STABILITY")
        card(
            row("\uD83D\uDD0B", "Keep running in background", "Stops Android from closing long streams", null) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: Exception) {
                    toast("Open Settings, Battery, and set Streamzzz to Unrestricted.")
                }
            }
        )
        note("Tip: turn on Do Not Disturb before you go live, so notifications do not show on your stream.")
    }

    private fun hero() {
        val q = prefs.getInt("q", 2)
        val f = prefs.getInt("fps", 1)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF2B1431.toInt(), 0xFF150F1D.toInt())
            ).apply {
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), 0x55FF4FA3)
            }
            setPadding(dp(20), dp(18), dp(20), dp(16))
        }
        heroTitle = TextView(this).apply {
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT)
        }
        heroSub = TextView(this).apply {
            textSize = 13f
            setTextColor(MUTED)
            setPadding(0, dp(2), 0, dp(14))
        }
        box.addView(heroTitle)
        box.addView(heroSub)

        val audioShort = listOf("Mic + Game", "Game only", "Mic only")[prefs.getInt("audio", 0)]
        val voice = prefs.getInt("voice", 0)
        val items = ArrayList<String>()
        items.add("${qualities[q]}p")
        items.add("${fpsOptions[f]} fps")
        items.add(if (autoBitrate()) "Auto bitrate" else bitrateLabel())
        items.add(if (voice == 0) audioShort else audioShort + " \u2022 " + voiceNames[voice])
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach {
            chips.addView(pill(it), LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        hs.addView(chips)
        box.addView(hs)

        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        updateHero()
    }

    private fun pill(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(0xFFE9DFF0.toInt())
        textSize = 12f
        background = rounded(0xFF2A2036.toInt(), 14)
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }

    private fun updateHero() {
        if (!::heroTitle.isInitialized) return
        val live = StreamService.live
        val active = StreamService.active
        heroTitle.text = when {
            live -> "You are live"
            active -> "Going live..."
            else -> "Ready to go live"
        }
        heroSub.text = if (accountMode()) {
            if (YouTubeApi.isConnected(prefs)) {
                val n = prefs.getString("yt_channel", "") ?: ""
                if (n.isEmpty()) "Streaming to your YouTube channel" else "Streaming to $n"
            } else {
                "Connect YouTube below to stream without a key"
            }
        } else {
            "Using your stream key"
        }
    }

    private fun render() {
        val active = StreamService.active
        val live = StreamService.live
        chipText.text = when {
            live -> "LIVE"
            active -> "Connecting"
            else -> "Ready"
        }
        (chipDot.background as GradientDrawable).setColor(
            when {
                live -> LIVE
                active -> AMBER
                else -> MUTED
            }
        )
        updateHero()
        if (active || StreamService.statusText != "Ready") {
            statusLine.text = StreamService.statusText
            statusLine.setTextColor(if (live) ACCENT else MUTED)
        }
        goBtn.text = if (active) "\u25A0   Stop stream" else "\u25B6\uFE0E   Go live"
        goBtn.background = if (active) gradient(LIVE, 0xFFFF7A8C.toInt(), 28) else gradient(ACCENT, ACCENT2, 28)
    }

    private fun setStatusText(text: String) {
        statusLine.text = text
        statusLine.setTextColor(MUTED)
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

    private fun codeRow(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        box.addView(TextView(this).apply {
            text = prefs.getString("dc_user", "") ?: ""
            setTextColor(ACCENT)
            textSize = 30f
            typeface = Typeface.MONOSPACE
            letterSpacing = 0.1f
            gravity = Gravity.CENTER
        })
        box.addView(TextView(this).apply {
            text = "Enter this code on the Google page, approve, then come back to this app."
            setTextColor(MUTED)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        return box
    }

    private fun connectYouTube() {
        if (connecting) return
        val cid = prefs.getString("g_id", "") ?: ""
        val secret = prefs.getString("g_secret", "") ?: ""
        if (cid.isEmpty() || secret.isEmpty()) {
            setStatusText("Set your Google client ID and client secret first.")
            return
        }
        connecting = true
        rebuild()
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
                    rebuild()
                    setStatusText("Enter the code on the Google page. It is already copied.")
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
        rebuild()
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
            val kbps = prefs.getString("kbps", "")?.toIntOrNull()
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
            if ((prefs.getString("title", "") ?: "").isBlank()) {
                setStatusText("Enter a title for your live stream.")
                return
            }
        } else {
            if ((prefs.getString("url", defaultUrl) ?: "").isBlank() ||
                (prefs.getString("key", "") ?: "").isBlank()
            ) {
                setStatusText("Set the stream URL and the stream key first.")
                return
            }
        }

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
            val base = (prefs.getString("url", defaultUrl) ?: defaultUrl).trim().trimEnd('/')
            val key = (prefs.getString("key", "") ?: "").trim()
            startServiceWith(code, data, "$base/$key")
            return
        }

        setStatusText("Creating your live stream on YouTube...")
        val title = (prefs.getString("title", "") ?: "").trim().take(100)
        val desc = (prefs.getString("desc", "") ?: "").trim()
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
            prefs.getString("kbps", "")?.toIntOrNull() ?: autoKbps(q, fps)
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
            .putExtra(StreamService.EXTRA_VOICE, prefs.getInt("voice", 0))
            .putExtra(StreamService.EXTRA_MIC_VOL, prefs.getInt("vol_mic", 100))
            .putExtra(StreamService.EXTRA_GAME_VOL, prefs.getInt("vol_game", 100))
        ContextCompat.startForegroundService(this, i)
        setStatusText("Starting...")
    }

    // ------------------------------------------------------------ helpers

    private fun hasMic() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun putInt(key: String, v: Int) {
        prefs.edit().putInt(key, v).apply()
        rebuild()
    }

    private fun putString(key: String, v: String) {
        prefs.edit().putString(key, v).apply()
        rebuild()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun shorten(s: String, empty: String): String {
        val t = s.trim()
        if (t.isEmpty()) return empty
        return if (t.length > 22) t.take(20) + "..." else t
    }

    private fun bitrateLabel(): String {
        if (autoBitrate()) return "Auto"
        return (prefs.getString("kbps", "") ?: "") + " kbps"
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

    // ------------------------------------------------------------ sheets

    private fun sheet(keyboard: Boolean, build: (LinearLayout, Dialog) -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = dp(28).toFloat()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF15111C.toInt())
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), BORDER)
            }
            setPadding(dp(20), dp(10), dp(20), dp(24))
        }
        box.addView(
            View(this).apply { background = rounded(0xFF3A3342.toInt(), 3) },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
        )
        build(box, d)
        d.setContentView(box)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(min(resources.displayMetrics.widthPixels, dp(520)), WRAP)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.65f)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            setSoftInputMode(
                if (keyboard) {
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }
            )
        }
        d.show()
    }

    private fun sheetTitle(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(TEXT)
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(4), 0, 0, dp(12))
    }

    private fun pillButton(text: String, filled: Boolean, color: Int = ACCENT, onClick: () -> Unit) =
        TextView(this).apply {
            this.text = text
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (filled) Color.WHITE else SOFT)
            background = if (filled) gradient(color, ACCENT2.takeIf { color == ACCENT } ?: color, 22) else rounded(FIELD, 22)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener { onClick() }
        }

    private fun choose(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        sheet(false) { box, d ->
            box.addView(sheetTitle(title))
            options.forEachIndexed { i, label ->
                val on = i == selected
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                }
                if (on) r.background = rounded(0x22FF4FA3, 16) else r.makeSelectable()
                r.addView(
                    TextView(this).apply {
                        text = label
                        setTextColor(if (on) TEXT else SOFT)
                        textSize = 16f
                        typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f)
                )
                r.addView(TextView(this).apply {
                    text = if (on) "\u25CF" else "\u25CB"
                    setTextColor(if (on) ACCENT else 0xFF5A5164.toInt())
                    textSize = 18f
                })
                r.setOnClickListener {
                    d.dismiss()
                    onPick(i)
                }
                box.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4) })
            }
        }
    }

    private fun chooseBitrate() {
        choose("Bitrate", listOf("Auto (recommended)", "Custom"), prefs.getInt("bmode", 0)) { pos ->
            if (pos == 0) {
                putInt("bmode", 0)
            } else {
                val q = qualities[prefs.getInt("q", 2)]
                val fps = fpsOptions[prefs.getInt("fps", 1)]
                val start = (prefs.getString("kbps", "") ?: "").ifEmpty { autoKbps(q, fps).toString() }
                textSheet("Custom bitrate (kbps)", "For example 3000", start, false, true) { v ->
                    val n = v.toIntOrNull()
                    if (n == null || n < 300) {
                        toast("Bitrate must be at least 300 kbps.")
                    } else {
                        prefs.edit().putInt("bmode", 1).putString("kbps", n.toString()).apply()
                        rebuild()
                    }
                }
            }
        }
    }

    private fun textSheet(
        title: String, hint: String, current: String,
        secret: Boolean, numeric: Boolean, onSave: (String) -> Unit
    ) {
        sheet(true) { box, d ->
            box.addView(sheetTitle(title))
            val et = EditText(this).apply {
                setText(current)
                this.hint = hint
                setSingleLine(true)
                inputType = when {
                    numeric -> InputType.TYPE_CLASS_NUMBER
                    secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    else -> InputType.TYPE_CLASS_TEXT
                }
                setTextColor(TEXT)
                setHintTextColor(MUTED)
                textSize = 16f
                background = rounded(FIELD, 16)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setSelection(text.length)
            }
            box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(16), 0, 0)
            }
            buttons.addView(pillButton("Cancel", false) { d.dismiss() })
            buttons.addView(
                pillButton("Save", true) {
                    d.dismiss()
                    onSave(et.text.toString().trim())
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) }
            )
            box.addView(buttons)
            et.requestFocus()
        }
    }

    private fun confirmSheet(title: String, message: String, action: String, onConfirm: () -> Unit) {
        sheet(false) { box, d ->
            box.addView(sheetTitle(title))
            box.addView(TextView(this).apply {
                text = message
                setTextColor(MUTED)
                textSize = 14f
                setPadding(dp(4), 0, 0, dp(8))
            })
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(12), 0, 0)
            }
            buttons.addView(pillButton("Cancel", false) { d.dismiss() })
            buttons.addView(
                pillButton(action, true, LIVE) {
                    d.dismiss()
                    onConfirm()
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) }
            )
            box.addView(buttons)
        }
    }

    private fun volumeSheet(title: String, key: String) {
        sheet(false) { box, d ->
            val cur = prefs.getInt(key, 100)
            box.addView(sheetTitle(title))
            val value = TextView(this).apply {
                text = "$cur%"
                setTextColor(ACCENT)
                textSize = 30f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val bar = SeekBar(this).apply {
                max = 200
                progress = cur
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    value.text = "$p%"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            box.addView(value, LinearLayout.LayoutParams(MATCH, WRAP))
            box.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
            box.addView(TextView(this).apply {
                text = "100% is normal. Up to 200% makes it louder."
                setTextColor(MUTED)
                textSize = 12f
                gravity = Gravity.CENTER
            })
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(16), 0, 0)
            }
            buttons.addView(pillButton("Cancel", false) { d.dismiss() })
            buttons.addView(
                pillButton("Save", true) {
                    d.dismiss()
                    val p = bar.progress
                    if (key == "vol_mic") VoiceState.micGain = p / 100f else VoiceState.gameGain = p / 100f
                    putInt(key, p)
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) }
            )
            box.addView(buttons)
        }
    }

    // ------------------------------------------------------- view builders

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun gradient(a: Int, b: Int, radiusDp: Int) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(a, b)).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun View.makeSelectable() {
        val tv = TypedValue()
        this@MainActivity.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        setBackgroundResource(tv.resourceId)
    }

    private fun section(text: String) {
        content.addView(TextView(this).apply {
            this.text = text
            setTextColor(ACCENT)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setPadding(dp(8), dp(22), 0, dp(8))
        })
    }

    private fun note(text: String) {
        content.addView(TextView(this).apply {
            this.text = text
            setTextColor(MUTED)
            textSize = 12f
            setPadding(dp(8), dp(10), dp(8), 0)
        })
    }

    private fun card(vararg rows: View) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(SURFACE)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), BORDER)
            }
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) {
                box.addView(
                    View(this).apply { setBackgroundColor(BORDER) },
                    LinearLayout.LayoutParams(MATCH, 1).apply {
                        leftMargin = dp(70)
                        rightMargin = dp(16)
                    }
                )
            }
            box.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun row(
        icon: String,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        titleColor: Int = TEXT,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(16), dp(12))
        }
        if (onClick != null) {
            r.makeSelectable()
            r.setOnClickListener { onClick() }
        }
        r.addView(
            TextView(this).apply {
                text = icon
                textSize = 17f
                gravity = Gravity.CENTER
                background = rounded(TINT, 13)
            },
            LinearLayout.LayoutParams(dp(42), dp(42))
        )
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        left.addView(TextView(this).apply {
            text = title
            setTextColor(titleColor)
            textSize = 16f
        })
        if (subtitle != null) {
            left.addView(TextView(this).apply {
                text = subtitle
                setTextColor(MUTED)
                textSize = 12f
                setPadding(0, dp(2), 0, 0)
            })
        }
        r.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (value != null) {
            r.addView(TextView(this).apply {
                text = value
                setTextColor(ACCENT)
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(150)
                gravity = Gravity.END
            })
        }
        return r
    }

    private fun switchRow(
        icon: String, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit
    ): View {
        val w = dp(48)
        val h = dp(28)
        val pad = dp(3)
        var on = checked
        val thumb = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        val track = FrameLayout(this)
        track.addView(
            thumb,
            FrameLayout.LayoutParams(h - 2 * pad, h - 2 * pad).apply {
                topMargin = pad
                leftMargin = pad
            }
        )

        fun paint(animate: Boolean) {
            track.background = rounded(if (on) ACCENT else 0xFF3A3344.toInt(), 14)
            val x = if (on) (w - h).toFloat() else 0f
            if (animate) thumb.animate().translationX(x).setDuration(160).start() else thumb.translationX = x
        }
        paint(false)

        val r = row(icon, title, subtitle, null) {
            on = !on
            paint(true)
            onChange(on)
        }
        r.addView(track, LinearLayout.LayoutParams(w, h))
        return r
    }
}
