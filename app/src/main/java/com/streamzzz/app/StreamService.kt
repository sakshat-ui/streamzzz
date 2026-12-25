package com.streamzzz.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.library.generic.GenericStream
import com.pedro.library.util.BitrateAdapter
import java.util.Locale

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.streamzzz.app.START"
        const val ACTION_STOP = "com.streamzzz.app.STOP"
        const val ACTION_CHAT = "com.streamzzz.app.CHAT"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_URL = "url"
        const val EXTRA_W = "w"
        const val EXTRA_H = "h"
        const val EXTRA_FPS = "fps"
        const val EXTRA_KBPS = "kbps"
        const val EXTRA_AUDIO = "audio"
        const val EXTRA_ADVANCED = "advanced"
        const val EXTRA_ADAPTIVE = "adaptive"
        const val EXTRA_OVERLAY = "overlay"
        const val EXTRA_VOICE = "voice"
        const val EXTRA_MIC_VOL = "micvol"
        const val EXTRA_GAME_VOL = "gamevol"

        private const val CHANNEL_ID = "streamzzz_live"
        private const val NOTIF_ID = 1

        // True from the moment a stream is started until it is fully stopped.
        @Volatile var active = false
        // True only while the connection to YouTube is up.
        @Volatile var live = false
        @Volatile var statusText = "Ready"
        // Called whenever status/active/live changes. The activity sets this while visible.
        @Volatile var listener: (() -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private var cpuLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var adapter: BitrateAdapter? = null
    private var overlay: OverlayController? = null
    private var audioHook: AudioHook? = null
    private var overlayEnabled = false
    @Volatile private var lastStat = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val i = intent ?: return START_NOT_STICKY
        when (i.action) {
            ACTION_START -> startLive(i)
            ACTION_STOP -> {
                stopLive()
                setStatus("Stopped.")
                stopSelf()
            }
            ACTION_CHAT -> openChat()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopLive()
        super.onDestroy()
    }

    private fun openChat() {
        val o = overlay
        if (o != null) {
            o.openPanel()
        } else {
            setStatus("Chat overlay is off. Allow Display over other apps, then tap Go live again.")
        }
    }

    private fun startLive(i: Intent) {
        if (active) return
        active = true
        live = false
        overlayEnabled = i.getBooleanExtra(EXTRA_OVERLAY, false)
        goForeground("Starting...")
        setStatus("Starting...")

        val code = i.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>(EXTRA_DATA)
        val url = i.getStringExtra(EXTRA_URL).orEmpty()
        val w = i.getIntExtra(EXTRA_W, 1280)
        val h = i.getIntExtra(EXTRA_H, 720)
        val fps = i.getIntExtra(EXTRA_FPS, 60)
        val kbps = i.getIntExtra(EXTRA_KBPS, 2500)
        val audioMode = i.getStringExtra(EXTRA_AUDIO) ?: "mix"
        val advanced = i.getBooleanExtra(EXTRA_ADVANCED, false)
        val adaptive = i.getBooleanExtra(EXTRA_ADAPTIVE, true)

        VoiceState.preset = i.getIntExtra(EXTRA_VOICE, 0)
        VoiceState.micGain = i.getIntExtra(EXTRA_MIC_VOL, 100) / 100f
        VoiceState.gameGain = i.getIntExtra(EXTRA_GAME_VOL, 100) / 100f
        VoiceState.hookActive = false

        if (data == null || url.isBlank()) {
            fail("Screen permission or stream address is missing.")
            return
        }

        try {
            acquireLocks(advanced)

            val mpm = getSystemService(MediaProjectionManager::class.java)
            val p = mpm.getMediaProjection(code, data)
            if (p == null) {
                fail("Screen capture could not start. Please try again.")
                return
            }
            projection = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post {
                        if (active) {
                            stopLive()
                            setStatus("Screen sharing was stopped.")
                            stopSelf()
                        }
                    }
                }
            }, main)

            // The library records the mic (or the game sound). Our audio engine then
            // changes the voice, sets the volumes and mixes in the game sound.
            val audio = if (audioMode == "game") InternalAudioSource(p) else MicrophoneSource()

            val s = GenericStream(applicationContext, this, ScreenSource(applicationContext, p), audio)
            stream = s

            if (!s.prepareVideo(w, h, kbps * 1000, fps)) {
                fail("This phone cannot encode ${w}x$h at $fps fps. Try a lower quality or FPS.")
                return
            }
            if (!s.prepareAudio(48000, true, 128_000)) {
                fail("Audio could not start. Check the microphone permission.")
                return
            }

            adapter = if (adaptive) {
                BitrateAdapter { b -> stream?.setVideoBitrateOnFly(b) }.apply {
                    setMaxBitrate(kbps * 1000 + 128_000)
                }
            } else {
                null
            }

            s.startStream(url)
            setStatus("Connecting...")

            main.postDelayed({ installAudioHook(audio, p, audioMode, 0) }, 700)

            if (overlayEnabled && Settings.canDrawOverlays(this)) {
                overlay = OverlayController(this, AudioTuner { audio }).also { it.start() }
            }
        } catch (e: Exception) {
            fail("Could not start: ${e.message ?: "unknown error"}")
        }
    }

    private fun installAudioHook(source: Any, p: MediaProjection, mode: String, attempt: Int) {
        if (!active || stream == null) return
        val hook = AudioHook(mode, if (mode == "mix") GameCapture(p, 48000) else null)
        if (hook.install(source)) {
            audioHook = hook
            VoiceState.hookActive = true
            main.postDelayed({ verifyAudioHook(p, mode) }, 3000)
        } else {
            hook.release()
            if (attempt < 4) {
                main.postDelayed({ installAudioHook(source, p, mode, attempt + 1) }, 700)
            } else {
                useStockAudio(p, mode)
            }
        }
    }

    private fun verifyAudioHook(p: MediaProjection, mode: String) {
        val hook = audioHook ?: return
        if (active && hook.frames == 0L) useStockAudio(p, mode)
    }

    // Our audio engine could not attach. Go back to the library's normal audio.
    private fun useStockAudio(p: MediaProjection, mode: String) {
        audioHook?.release()
        audioHook = null
        VoiceState.hookActive = false
        if (mode == "mix") {
            try {
                stream?.changeAudioSource(MixAudioSource(p))
            } catch (ignored: Exception) {
            }
        }
        Toast.makeText(
            this,
            "Voice changer is not supported on this build. Using normal audio.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun stopLive() {
        try {
            overlay?.stop()
        } catch (ignored: Exception) {
        }
        overlay = null
        adapter = null

        try {
            audioHook?.release()
        } catch (ignored: Exception) {
        }
        audioHook = null
        VoiceState.hookActive = false

        try {
            stream?.let {
                if (it.isStreaming) it.stopStream()
                it.release()
            }
        } catch (ignored: Exception) {
        }
        stream = null

        try {
            projection?.stop()
        } catch (ignored: Exception) {
        }
        projection = null

        releaseLocks()
        active = false
        live = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (ignored: Exception) {
        }
        listener?.invoke()
    }

    private fun fail(message: String) {
        stopLive()
        setStatus(message)
        stopSelf()
    }

    private fun setStatus(text: String) {
        statusText = text
        listener?.invoke()
        if (stream != null) {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
        }
    }

    private fun goForeground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Live streaming", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(
            NOTIF_ID,
            buildNotification(text),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val chatIntent = PendingIntent.getService(
            this, 2,
            Intent(this, StreamService::class.java).setAction(ACTION_CHAT),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Streamzzz")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (overlayEnabled) {
            b.addAction(android.R.drawable.sym_action_chat, "Chat", chatIntent)
        }
        b.addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
        return b.build()
    }

    private fun acquireLocks(advanced: Boolean) {
        val pm = getSystemService(PowerManager::class.java)
        cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamzzz:cpu").apply {
            acquire(8 * 60 * 60 * 1000L)
        }
        if (advanced) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "streamzzz:wifi").apply {
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            cpuLock?.let { if (it.isHeld) it.release() }
        } catch (ignored: Exception) {
        }
        cpuLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (ignored: Exception) {
        }
        wifiLock = null
    }

    // ---- ConnectChecker (called from library threads) ----

    override fun onConnectionStarted(url: String) {
        main.post { if (active) setStatus("Connecting...") }
    }

    override fun onConnectionSuccess() {
        main.post {
            if (active) {
                live = true
                setStatus("LIVE")
            }
        }
    }

    override fun onConnectionFailed(reason: String) {
        main.post { if (active) fail("Connection failed: $reason") }
    }

    override fun onNewBitrate(bitrate: Long) {
        val s = stream
        if (s != null) {
            adapter?.adaptBitrate(bitrate, s.getStreamClient().hasCongestion())
        }
        val now = System.currentTimeMillis()
        if (live && now - lastStat > 5000) {
            lastStat = now
            val mbps = bitrate / 1_000_000.0
            main.post {
                if (active && live) {
                    setStatus("LIVE - " + String.format(Locale.US, "%.1f", mbps) + " Mbps")
                }
            }
        }
    }

    override fun onDisconnect() {
        main.post {
            if (active && live) {
                live = false
                setStatus("Disconnected.")
            }
        }
    }

    override fun onAuthError() {
        main.post { if (active) fail("Authentication failed. Check the stream key.") }
    }

    override fun onAuthSuccess() {}
}
