package com.streamzzz.app

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    // Colours
    private val BG = 0xFF0B0A0F.toInt()
    private val CARD = 0xFF16131C.toInt()
    private val DIV = 0xFF272230.toInt()
    private val TEXT = 0xFFF1EBF4.toInt()
    private val MUTED = 0xFF9A90A5.toInt()
    private val ACCENT = 0xFFFF4FA3.toInt()
    private val ACCENT2 = 0xFFFF86C2.toInt()
    private val LIVE = 0xFFFF3B6B.toInt()
    private val AMBER = 0xFFFFC933.toInt()

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // Options
    private val methodNames = listOf("YouTube account (no stream key)", "Stream key")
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
    private lateinit var goBtn: Button
    private lateinit var chipText: TextView
    private lateinit var chipDot: View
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
            setBackgroundColor(BG)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(8))
        }
        header.addView(
            TextView(this).apply {
                text = "\u25B6\uFE0E"
                setTextColor(Color.BLACK)
                textSize = 16f
                gravity = Gravity.CENTER
                background = rounded(Color.WHITE, 10)
            },
            LinearLayout.LayoutParams(dp(36), dp(36))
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
            background = rounded(0xFF1D1824.toInt(), 16)
            setPadding(dp(12), dp(7), dp(14), dp(7))
        }
        chip.addView(chipDot, LinearLayout.LayoutParams(dp(8), dp(8)))
        chip.addView(chipText)
        header.addView(chip)
        root.addView(header)

        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(0), dp(16), dp(20))
        }
        scroll.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), dp(8), dp(16), dp(14))
        }
        statusLine = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }
        goBtn = Button(this).apply {
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            stateListAnimator = null
            setOnClickListener { onStartClicked() }
        }
        bar.addView(statusLine, LinearLayout.LayoutParams(MATCH, WRAP))
        bar.addView(goBtn, LinearLayout.LayoutParams(MATCH, dp(56)))
        root.addView(bar)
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

        section("Go live")
        card(
            row("Go live with", null, methodNames[prefs.getInt("method", 0)]) {
                choose("Go live with", methodNames, prefs.getInt("method", 0)) { putInt("method", it) }
            }
        )

        if (account) {
            section("YouTube account")
            val rows = ArrayList<View>()
            if (connected) {
                val name = prefs.getString("yt_channel", "") ?: ""
                rows.add(row("Channel", "Connected", name.ifEmpty { "YouTube" }))
                rows.add(row("Stream title", null, prefs.getString("title", "Free Fire Live")) {
                    textDialog("Stream title", "Title", prefs.getString("title", "") ?: "", false, false) {
                        putString("title", it)
                    }
                })
                rows.add(row("Description", null, shorten(prefs.getString("desc", "") ?: "", "None")) {
                    textDialog("Description", "Description", prefs.getString("desc", "") ?: "", false, false) {
                        putString("desc", it)
                    }
                })
                rows.add(row("Privacy", null, privacyNames[prefs.getInt("privacy", 0)]) {
                    choose("Privacy", privacyNames, prefs.getInt("privacy", 0)) { putInt("privacy", it) }
                })
                rows.add(row("Disconnect YouTube", "Sign out of this channel", null, LIVE) {
                    AlertDialog.Builder(this)
                        .setTitle("Disconnect YouTube?")
                        .setPositiveButton("Disconnect") { _, _ ->
                            YouTubeApi.disconnect(prefs)
                            rebuild()
                            setStatusText("YouTube disconnected.")
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                })
            } else {
                rows.add(row("Google client ID", null, if ((prefs.getString("g_id", "") ?: "").isEmpty()) "Not set" else "Set") {
                    textDialog("Google client ID", "Client ID", prefs.getString("g_id", "") ?: "", false, false) {
                        putString("g_id", it)
                    }
                })
                rows.add(row("Google client secret", null, if ((prefs.getString("g_secret", "") ?: "").isEmpty()) "Not set" else "Set") {
                    textDialog("Google client secret", "Client secret", prefs.getString("g_secret", "") ?: "", true, false) {
                        putString("g_secret", it)
                    }
                })
                if (hasPendingCode()) rows.add(codeRow())
                rows.add(
                    row(
                        if (connecting) "Waiting for Google..." else "Connect YouTube",
                        "Sign in with a short code. Your password never enters this app.",
                        null, ACCENT
                    ) { connectYouTube() }
                )
            }
            card(*rows.toTypedArray())
            if (!connected) {
                note("Create an OAuth client of type TVs and Limited Input devices in Google Cloud Console, then paste its ID and secret above.")
            }
        } else {
            section("Stream key")
            card(
                row("Stream URL", null, shorten(prefs.getString("url", defaultUrl) ?: defaultUrl, defaultUrl)) {
                    textDialog("Stream URL", defaultUrl, prefs.getString("url", defaultUrl) ?: "", false, false) {
                        putString("url", it)
                    }
                },
                row(
                    "Stream key", "Copy it from YouTube Studio, Go live, Stream",
                    if ((prefs.getString("key", "") ?: "").isEmpty()) "Not set" else "\u2022\u2022\u2022\u2022\u2022\u2022"
                ) {
                    textDialog("Stream key", "Stream key", prefs.getString("key", "") ?: "", true, false) {
                        putString("key", it)
                    }
                }
            )
        }

        section("Video")
        card(
            row("Resolution", null, "${qualities[q]}p") {
                choose("Resolution", qualities.map { "${it}p" }, q) { putInt("q", it) }
            },
            row(
                "Frame rate",
                "YouTube usually plays live streams at up to 60 fps. Real fps is also limited by your screen refresh rate.",
                "${fpsOptions[f]} fps"
            ) {
                choose("Frame rate", fpsOptions.map { "$it fps" }, f) { putInt("fps", it) }
            },
            row("Bitrate", "Auto lowers it by itself if your internet slows down.", bitrateLabel()) {
                chooseBitrate()
            },
            row(
                "Stream orientation", "Only the live video changes. The app stays as it is.",
                orientationNames[prefs.getInt("orientation", 0)]
            ) {
                choose("Stream orientation", orientationNames, prefs.getInt("orientation", 0)) {
                    putInt("orientation", it)
                }
            }
        )

        section("Audio")
        card(
            row("Audio source", null, audioNames[prefs.getInt("audio", 0)]) {
                choose("Audio source", audioNames, prefs.getInt("audio", 0)) { putInt("audio", it) }
            },
            row("Voice changer", "Only changes your mic voice, not the game sound", voiceNames[prefs.getInt("voice", 0)]) {
                choose("Voice changer", voiceNames, prefs.getInt("voice", 0)) {
                    VoiceState.preset = it
                    putInt("voice", it)
                }
            },
            row("Mic volume", null, "${prefs.getInt("vol_mic", 100)}%") { volumeDialog("Mic volume", "vol_mic") },
            row("Game volume", null, "${prefs.getInt("vol_game", 100)}%") { volumeDialog("Game volume", "vol_game") }
        )

        section("Overlay and performance")
        card(
            switchRow(
                "Chat overlay",
                "A small chat button over your game. Needs the Display over other apps permission.",
                overlayOn()
            ) { prefs.edit().putInt("overlay", if (it) 0 else 1).apply() },
            row(
                "Performance mode",
                "Advanced keeps the CPU and Wi-Fi at full speed. It can make the phone warm.",
                modeNames[prefs.getInt("mode", 0)]
            ) {
                choose("Performance mode", modeNames, prefs.getInt("mode", 0)) { putInt("mode", it) }
            }
        )

        section("Stability")
        card(
            row("Keep running in background", "Stops Android from closing long streams to save battery", null) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: Exception) {
                    toast("Open Settings, Battery, and set Streamzzz to Unrestricted.")
                }
            }
        )
        note("Tip: turn on Do Not Disturb before you go live, so notifications do not show on your stream.")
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
        if (active || StreamService.statusText != "Ready") {
            statusLine.text = StreamService.statusText
            statusLine.setTextColor(if (live) ACCENT else MUTED)
        }
        goBtn.text = if (active) "Stop stream" else "Go live"
        goBtn.background = if (active) gradient(LIVE, 0xFFFF7A8C.toInt()) else gradient(ACCENT, ACCENT2)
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
            setPadding(dp(18), dp(16), dp(18), dp(16))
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

    // ------------------------------------------------------------ dialogs

    private fun choose(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), selected) { d, which ->
                d.dismiss()
                onPick(which)
            }
            .show()
    }

    private fun chooseBitrate() {
        choose("Bitrate", listOf("Auto (recommended)", "Custom"), prefs.getInt("bmode", 0)) { pos ->
            if (pos == 0) {
                putInt("bmode", 0)
            } else {
                val q = qualities[prefs.getInt("q", 2)]
                val fps = fpsOptions[prefs.getInt("fps", 1)]
                val start = (prefs.getString("kbps", "") ?: "").ifEmpty { autoKbps(q, fps).toString() }
                textDialog("Custom bitrate (kbps)", "For example 3000", start, false, true) { v ->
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

    private fun textDialog(
        title: String, hint: String, current: String,
        secret: Boolean, numeric: Boolean, onSave: (String) -> Unit
    ) {
        val et = EditText(this).apply {
            setText(current)
            this.hint = hint
            setSingleLine(true)
            inputType = when {
                numeric -> InputType.TYPE_CLASS_NUMBER
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT
            }
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(et)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save") { _, _ -> onSave(et.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun volumeDialog(title: String, key: String) {
        val cur = prefs.getInt(key, 100)
        val value = TextView(this).apply {
            text = "$cur%"
            setTextColor(ACCENT)
            textSize = 24f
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
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), 0)
            addView(value)
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@MainActivity).apply {
                text = "100% is normal. Up to 200% makes it louder."
                setTextColor(MUTED)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val p = bar.progress
                if (key == "vol_mic") VoiceState.micGain = p / 100f else VoiceState.gameGain = p / 100f
                putInt(key, p)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------- view builders

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun gradient(a: Int, b: Int) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(a, b)).apply {
            cornerRadius = dp(28).toFloat()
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
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(20), 0, dp(8))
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
            background = rounded(CARD, 22)
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) {
                box.addView(
                    View(this).apply { setBackgroundColor(DIV) },
                    LinearLayout.LayoutParams(MATCH, 1).apply {
                        leftMargin = dp(18)
                        rightMargin = dp(18)
                    }
                )
            }
            box.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun row(
        title: String,
        subtitle: String? = null,
        value: String? = null,
        titleColor: Int = TEXT,
        onClick: (() -> Unit)? = null
    ): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        if (onClick != null) {
            r.makeSelectable()
            r.setOnClickListener { onClick() }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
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
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(160)
                gravity = Gravity.END
                setPadding(dp(12), 0, 0, 0)
            })
        }
        return r
    }

    private fun switchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val r = row(title, subtitle, null) as LinearLayout
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFFB8B0C0.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0x66FF4FA3, 0x553A3344))
            setOnCheckedChangeListener { _, c -> onChange(c) }
        }
        r.addView(sw)
        r.makeSelectable()
        r.setOnClickListener { sw.toggle() }
        return r
    }
}
