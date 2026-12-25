package com.streamzzz.app

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Floating button + panel (chat, audio) + screensaver, drawn over the game.
class OverlayController(
    private val service: Context,
    private val tuner: AudioTuner
) {

    private val ui = ContextThemeWrapper(service, android.R.style.Theme_DeviceDefault)
    private val wm = service.getSystemService(WindowManager::class.java)
    private val imm = service.getSystemService(InputMethodManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences =
        service.getSharedPreferences("streamzzz", Context.MODE_PRIVATE)
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val startedAt = SystemClock.elapsedRealtime()

    private val YELLOW = 0xFFFFC933.toInt()
    private val PANEL_BG = 0xE6141821.toInt()
    private val FIELD = 0xFF222836.toInt()
    private val MUTED = 0xFF8A93A6.toInt()
    private val MATCH = WindowManager.LayoutParams.MATCH_PARENT
    private val WRAP = WindowManager.LayoutParams.WRAP_CONTENT

    private val quickReplies = listOf("Thanks for watching!", "Like & subscribe!", "Welcome!", "GG")

    private var bubble: FrameLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var badge: TextView? = null
    private var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var chatPage: LinearLayout? = null
    private var audioPage: LinearLayout? = null
    private var tabChat: TextView? = null
    private var tabAudio: TextView? = null
    private var chatList: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private var input: EditText? = null
    private var noteView: TextView? = null
    private var statsView: TextView? = null
    private var audioNote: TextView? = null
    private var saver: View? = null

    private val messages = ArrayList<Pair<String, String>>()
    private var unread = 0
    private var lastNote = ""
    private var currentTab = 0

    @Volatile private var running = false
    @Volatile private var panelOpen = false
    @Volatile private var liveChatId = ""
    @Volatile private var viewers = -1
    private val wake = LinkedBlockingQueue<Int>()
    private val statsWake = LinkedBlockingQueue<Int>()

    private val tick = object : Runnable {
        override fun run() {
            updateStats()
            if (running && panelOpen) main.postDelayed(this, 1000)
        }
    }

    fun start() {
        if (running) return
        running = true
        addBubble()
        if (running) {
            applySavedVolumes()
            startPolling()
            startStats()
        }
    }

    fun stop() {
        running = false
        wake.offer(0)
        statsWake.offer(0)
        main.removeCallbacks(tick)
        hideSaver()
        closePanel()
        bubble?.let {
            try {
                wm.removeView(it)
            } catch (e: Exception) {
            }
        }
        bubble = null
    }

    fun openPanel() {
        if (!running || panelOpen) return
        val p = buildPanel()
        val b = wm.currentWindowMetrics.bounds
        val w = min(dp(340), (b.width() * 0.64f).toInt())
        val h = min(dp(300), (b.height() * 0.72f).toInt())
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        panel = p
        panelParams = lp
        positionPanel()
        try {
            wm.addView(p, lp)
        } catch (e: Exception) {
            panel = null
            panelParams = null
            return
        }
        panelOpen = true
        unread = 0
        updateBadge()
        messages.forEach { chatList?.addView(messageView(it.first, it.second)) }
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
        main.post(tick)
        wake.offer(1)
        statsWake.offer(1)
    }

    private fun closePanel() {
        val p = panel ?: return
        panelFocusable(false)
        main.removeCallbacks(tick)
        try {
            wm.removeView(p)
        } catch (e: Exception) {
        }
        panel = null
        panelParams = null
        chatPage = null
        audioPage = null
        tabChat = null
        tabAudio = null
        chatList = null
        chatScroll = null
        input = null
        noteView = null
        statsView = null
        audioNote = null
        panelOpen = false
    }

    private fun togglePanel() {
        if (panelOpen) closePanel() else openPanel()
    }

    // ------------------------------------------------------------ bubble

    private fun addBubble() {
        val size = dp(44)
        val circle = TextView(ui).apply {
            text = "\uD83D\uDCAC"
            textSize = 20f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC141821.toInt())
                setStroke(dp(2), YELLOW)
            }
        }
        val dot = TextView(ui).apply {
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFF4D6D.toInt())
            }
            visibility = View.GONE
        }
        badge = dot
        val root = FrameLayout(ui).apply {
            alpha = 0.85f
            addView(circle, FrameLayout.LayoutParams(size, size))
            addView(dot, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END))
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("ov_x", dp(8))
            y = prefs.getInt("ov_y", dp(96))
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        root.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        try {
                            wm.updateViewLayout(root, lp)
                        } catch (ignored: Exception) {
                        }
                        if (panelOpen) positionPanel()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt("ov_x", lp.x).putInt("ov_y", lp.y).apply()
                    } else {
                        togglePanel()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(root, lp)
            bubble = root
            bubbleParams = lp
        } catch (e: Exception) {
            running = false
        }
    }

    private fun updateBadge() {
        val b = badge ?: return
        if (unread > 0) {
            b.text = if (unread > 9) "9+" else unread.toString()
            b.visibility = View.VISIBLE
        } else {
            b.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ panel

    private fun buildPanel(): LinearLayout {
        val box = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(PANEL_BG, 16)
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }

        val header = LinearLayout(ui).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tc = headerButton("Chat") { showTab(0) }
        val ta = headerButton("Audio") { showTab(1) }
        tabChat = tc
        tabAudio = ta
        header.addView(tc)
        header.addView(ta)
        header.addView(View(ui), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(headerButton("Screensaver") { showSaver() })
        header.addView(headerButton("\u2715") { closePanel() })
        box.addView(header)

        statsView = TextView(ui).apply {
            setTextColor(MUTED)
            textSize = 11f
            setPadding(dp(8), 0, 0, dp(2))
        }
        box.addView(statsView)

        noteView = TextView(ui).apply {
            setTextColor(MUTED)
            textSize = 11f
            text = lastNote
            setPadding(dp(8), 0, 0, dp(2))
            visibility = if (lastNote.isEmpty()) View.GONE else View.VISIBLE
        }
        box.addView(noteView)

        val pages = FrameLayout(ui)
        val cp = buildChatPage()
        val ap = buildAudioPage()
        chatPage = cp
        audioPage = ap
        pages.addView(cp, FrameLayout.LayoutParams(MATCH, MATCH))
        pages.addView(ap, FrameLayout.LayoutParams(MATCH, MATCH))
        box.addView(pages, LinearLayout.LayoutParams(MATCH, 0, 1f))

        box.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) panelFocusable(false)
            false
        }
        showTab(currentTab)
        updateStats()
        return box
    }

    private fun showTab(i: Int) {
        currentTab = i
        chatPage?.visibility = if (i == 0) View.VISIBLE else View.GONE
        audioPage?.visibility = if (i == 1) View.VISIBLE else View.GONE
        tabChat?.setTextColor(if (i == 0) YELLOW else MUTED)
        tabAudio?.setTextColor(if (i == 1) YELLOW else MUTED)
        if (i == 1) panelFocusable(false)
    }

    private fun buildChatPage(): LinearLayout {
        val page = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }

        val list = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ui).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(list)
        chatList = list
        chatScroll = scroll
        page.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val chipsScroll = HorizontalScrollView(ui).apply { isHorizontalScrollBarEnabled = false }
        val chipsRow = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
        quickReplies.forEach { q ->
            chipsRow.addView(
                chip(q),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(6) }
            )
        }
        chipsScroll.addView(chipsRow)
        page.addView(
            chipsScroll,
            LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
        )

        val row = LinearLayout(ui).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val et = EditText(ui).apply {
            hint = "Reply to chat..."
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            textSize = 13f
            background = rounded(FIELD, 10)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendReply()
                true
            } else {
                false
            }
        }
        et.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                panelFocusable(true)
                main.postDelayed({
                    et.requestFocus()
                    imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
                }, 120)
            }
            false
        }
        input = et
        row.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(headerButton("Send") { sendReply() })
        page.addView(row)
        return page
    }

    private fun buildAudioPage(): LinearLayout {
        val page = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), 0)
        }
        page.addView(volumeRow("Microphone", "vol_mic") { v -> tuner.setMicVolume(v) })
        page.addView(volumeRow("Game audio", "vol_game") { v -> tuner.setGameVolume(v) })
        page.addView(TextView(ui).apply {
            text = "Changes apply live. 100% is normal, up to 200% boosts."
            setTextColor(MUTED)
            textSize = 11f
        })
        val note = TextView(ui).apply {
            setTextColor(MUTED)
            textSize = 10f
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        audioNote = note
        page.addView(note)
        return page
    }

    private fun volumeRow(label: String, key: String, apply: (Float) -> Boolean): LinearLayout {
        val saved = prefs.getInt(key, 100)
        var lastNonZero = if (saved > 0) saved else 100

        val row = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val top = LinearLayout(ui).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(ui).apply {
            text = "$label  $saved%"
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        val muteBtn = headerButton(if (saved == 0) "Unmute" else "Mute") {}
        top.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(muteBtn)

        val bar = SeekBar(ui).apply {
            max = 200
            progress = saved
            progressTintList = ColorStateList.valueOf(YELLOW)
            thumbTintList = ColorStateList.valueOf(YELLOW)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                title.text = "$label  $p%"
                if (p > 0) lastNonZero = p
                prefs.edit().putInt(key, p).apply()
                muteBtn.text = if (p == 0) "Unmute" else "Mute"
                if (!apply(p / 100f)) showAudioUnsupported()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        muteBtn.setOnClickListener { bar.progress = if (bar.progress == 0) lastNonZero else 0 }

        row.addView(top)
        row.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        return row
    }

    private fun showAudioUnsupported() {
        val n = audioNote ?: return
        if (n.visibility == View.VISIBLE) return
        n.text = "Volume control is not available in this build.\n" + tuner.describe().take(300)
        n.visibility = View.VISIBLE
    }

    private fun applySavedVolumes() {
        thread(name = "streamzzz-vol") {
            try {
                Thread.sleep(1500)
            } catch (e: InterruptedException) {
                return@thread
            }
            val mic = prefs.getInt("vol_mic", 100)
            val game = prefs.getInt("vol_game", 100)
            if (mic != 100) tuner.setMicVolume(mic / 100f)
            if (game != 100) tuner.setGameVolume(game / 100f)
        }
    }

    private fun positionPanel() {
        val lp = panelParams ?: return
        val bl = bubbleParams ?: return
        val b = wm.currentWindowMetrics.bounds
        var x = bl.x + dp(50)
        if (x + lp.width > b.width()) x = max(0, bl.x - lp.width - dp(6))
        var y = bl.y
        if (y + lp.height > b.height()) y = max(0, b.height() - lp.height)
        lp.x = x
        lp.y = y
        val p = panel
        if (p != null && p.isAttachedToWindow) {
            try {
                wm.updateViewLayout(p, lp)
            } catch (ignored: Exception) {
            }
        }
    }

    // The panel only takes keyboard focus while you type, so the game keeps its touches.
    private fun panelFocusable(enable: Boolean) {
        val lp = panelParams ?: return
        val p = panel ?: return
        lp.flags = if (enable) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        try {
            wm.updateViewLayout(p, lp)
        } catch (ignored: Exception) {
        }
        if (!enable) imm.hideSoftInputFromWindow(p.windowToken, 0)
    }

    private fun sendReply() {
        val et = input ?: return
        val text = et.text.toString()
        et.setText("")
        panelFocusable(false)
        sendText(text)
    }

    private fun sendText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val chat = liveChatId
        if (chat.isEmpty()) {
            setNote("Chat is not ready yet.")
            return
        }
        thread {
            try {
                val token = YouTubeApi.validAccessToken(prefs)
                YouTubeChat.send(token, chat, text.take(200))
                wake.offer(1)
            } catch (e: Exception) {
                val msg = e.message ?: "Could not send the message."
                main.post { setNote(msg) }
            }
        }
    }

    private fun setNote(text: String) {
        lastNote = text
        noteView?.let {
            it.text = text
            it.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun updateStats() {
        val sec = (SystemClock.elapsedRealtime() - startedAt) / 1000
        val t = String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
        val v = viewers
        statsView?.text = if (v >= 0) "$t  \u2022  $v watching" else t
    }

    private fun addMessage(author: String, text: String) {
        messages.add(Pair(author, text))
        while (messages.size > 80) messages.removeAt(0)
        val list = chatList
        if (panelOpen && list != null) {
            list.addView(messageView(author, text))
            while (list.childCount > 80) list.removeViewAt(0)
            chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
        } else {
            unread++
            updateBadge()
        }
    }

    private fun messageView(author: String, text: String): TextView {
        val sb = SpannableStringBuilder()
        sb.append(author)
        sb.setSpan(ForegroundColorSpan(YELLOW), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("  ").append(text)
        return TextView(ui).apply {
            this.text = sb
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(2))
        }
    }

    // ------------------------------------------------------------ background work

    private fun startPolling() {
        thread(name = "streamzzz-chat") {
            var pageToken: String? = null
            while (running) {
                var waitMs = 8000L
                try {
                    if (!YouTubeApi.isConnected(prefs)) {
                        main.post { setNote("Connect YouTube in the app to use chat.") }
                        break
                    }
                    val token = YouTubeApi.validAccessToken(prefs)
                    if (liveChatId.isEmpty()) {
                        liveChatId = prefs.getString("last_chat_id", "").orEmpty()
                    }
                    if (liveChatId.isEmpty()) {
                        liveChatId = YouTubeChat.activeChatId(token)
                    }
                    if (liveChatId.isEmpty()) {
                        main.post { setNote("Waiting for the stream to go live...") }
                        waitMs = 10000L
                    } else {
                        val first = pageToken == null
                        val page = YouTubeChat.list(token, liveChatId, pageToken)
                        pageToken = page.nextPageToken
                        val fresh = if (first) page.messages.takeLast(20) else page.messages
                        main.post {
                            setNote("")
                            fresh.forEach { addMessage(it.first, it.second) }
                        }
                        waitMs = max(page.pollingMs, if (panelOpen) 6000L else 30000L)
                    }
                } catch (e: YouTubeApi.ApiException) {
                    val msg = e.message ?: "Chat error."
                    main.post { setNote(msg) }
                    waitMs = 15000L
                } catch (e: Exception) {
                    waitMs = 10000L
                }
                try {
                    wake.poll(waitMs, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun startStats() {
        thread(name = "streamzzz-stats") {
            var videoId = ""
            while (running) {
                try {
                    if (YouTubeApi.isConnected(prefs)) {
                        val token = YouTubeApi.validAccessToken(prefs)
                        if (videoId.isEmpty()) {
                            videoId = if (prefs.getString("last_chat_id", "").isNullOrEmpty()) {
                                YouTubeStats.activeBroadcastId(token)
                            } else {
                                prefs.getString("last_broadcast", "").orEmpty()
                            }
                        }
                        if (videoId.isNotEmpty()) viewers = YouTubeStats.viewers(token, videoId)
                    }
                } catch (e: Exception) {
                }
                try {
                    statsWake.poll(60, TimeUnit.SECONDS)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }
    }

    // ------------------------------------------------------------ screensaver

    private fun showSaver() {
        if (saver != null) return
        val v = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF222640.toInt(), 0xFF0B0E14.toInt())
            )
            addView(TextView(ui).apply {
                text = "\u25B6\uFE0E"
                setTextColor(YELLOW)
                textSize = 64f
                gravity = Gravity.CENTER
            })
            addView(TextView(ui).apply {
                text = "Streamzzz"
                setTextColor(Color.WHITE)
                textSize = 28f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            })
            addView(TextView(ui).apply {
                text = "Be right back"
                setTextColor(MUTED)
                textSize = 16f
                gravity = Gravity.CENTER
            })
            addView(TextView(ui).apply {
                text = "Tap anywhere to return"
                setTextColor(MUTED)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, 0)
            })
            setOnClickListener { hideSaver() }
        }
        val lp = WindowManager.LayoutParams(
            MATCH, MATCH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.OPAQUE
        ).apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        try {
            wm.addView(v, lp)
            saver = v
            closePanel()
        } catch (e: Exception) {
        }
    }

    private fun hideSaver() {
        val v = saver ?: return
        try {
            wm.removeView(v)
        } catch (e: Exception) {
        }
        saver = null
    }

    // ------------------------------------------------------------ helpers

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun headerButton(label: String, onClick: () -> Unit) = TextView(ui).apply {
        text = label
        setTextColor(YELLOW)
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { onClick() }
    }

    private fun chip(label: String) = TextView(ui).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 12f
        background = rounded(FIELD, 14)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { sendText(label) }
    }
}
