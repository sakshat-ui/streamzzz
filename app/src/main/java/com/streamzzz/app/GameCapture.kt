package com.streamzzz.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

// Records the game's sound (stereo, 16-bit) and hands it out in frame-sized pieces.
class GameCapture(private val projection: MediaProjection, private val sampleRate: Int) {

    private var record: AudioRecord? = null
    @Volatile private var running = false

    private val cap = sampleRate * 4 * 4 / 10 // about 0.4 s of stereo 16-bit
    private val ring = ByteArray(cap)
    private var head = 0
    private var count = 0
    private val lock = Any()
    private var scratch = ByteArray(0)

    fun start(): Boolean {
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val r = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(max(minBuf, 4096) * 2)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            if (r.state != AudioRecord.STATE_INITIALIZED) {
                r.release()
                return false
            }
            r.startRecording()
            record = r
            running = true
            thread(name = "streamzzz-game") { loop(r) }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    fun stop() {
        running = false
        try {
            record?.stop()
        } catch (ignored: Exception) {
        }
        try {
            record?.release()
        } catch (ignored: Exception) {
        }
        record = null
    }

    private fun loop(r: AudioRecord) {
        val tmp = ByteArray(2048)
        while (running) {
            val n = r.read(tmp, 0, tmp.size)
            if (n < 0) break
            if (n == 0) continue
            synchronized(lock) { push(tmp, n) }
        }
    }

    private fun push(src: ByteArray, n: Int) {
        val len = min(n, cap) and 3.inv()
        if (len <= 0) return
        val free = cap - count
        if (len > free) {
            var drop = len - free
            drop = (drop + 3) and 3.inv()
            head = (head + drop) % cap
            count -= drop
        }
        var w = (head + count) % cap
        for (i in 0 until len) {
            ring[w] = src[i]
            w++
            if (w == cap) w = 0
        }
        count += len
    }

    // Exactly `size` bytes of game audio. Missing parts are silence.
    fun read(size: Int): ByteArray {
        if (scratch.size < size) scratch = ByteArray(size)
        synchronized(lock) {
            if (count > size * 5) {
                var drop = count - size * 2
                drop = drop and 3.inv()
                head = (head + drop) % cap
                count -= drop
            }
            val n = min(size, count)
            for (i in 0 until n) {
                scratch[i] = ring[head]
                head++
                if (head == cap) head = 0
            }
            count -= n
            for (i in n until size) scratch[i] = 0
        }
        return scratch
    }
}
