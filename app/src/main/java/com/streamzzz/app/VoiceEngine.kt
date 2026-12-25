package com.streamzzz.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

// Voice effects for the mic: pitch shifting (Deep, Low, High, Chipmunk) and Robot.
class VoiceEngine(sampleRate: Int) {

    private class Shifter {
        private val n = 8192
        private val d = 1536f
        private val buf = FloatArray(n)
        private var w = 0
        private var phase = 0f

        fun process(x: Float, ratio: Float): Float {
            buf[w] = x
            phase += (1f - ratio) / d
            if (phase >= 1f) phase -= 1f
            if (phase < 0f) phase += 1f
            var p2 = phase + 0.5f
            if (p2 >= 1f) p2 -= 1f
            val out = read(phase * d) * (1f - abs(2f * phase - 1f)) +
                read(p2 * d) * (1f - abs(2f * p2 - 1f))
            w = (w + 1) and (n - 1)
            return out
        }

        private fun read(delay: Float): Float {
            var pos = w - delay
            if (pos < 0f) pos += n
            val i0 = pos.toInt()
            val frac = pos - i0
            val a = buf[i0 and (n - 1)]
            val b = buf[(i0 + 1) and (n - 1)]
            return a + (b - a) * frac
        }
    }

    private val shifters = arrayOf(Shifter(), Shifter())
    private val ratios = floatArrayOf(1f, 0.74f, 0.87f, 1.18f, 1.62f, 1f)
    private var phase = 0.0
    private val step = 2.0 * PI * 90.0 / sampleRate

    // One sample of one channel (channel 0 = left, 1 = right).
    fun process(x: Float, channel: Int): Float {
        val p = VoiceState.preset
        if (p <= 0 || p >= ratios.size) return x
        if (p == 5) {
            val s = sin(phase).toFloat()
            if (channel == 1) {
                phase += step
                if (phase > 2.0 * PI) phase -= 2.0 * PI
            }
            return 0.25f * x + 1.1f * x * s
        }
        return shifters[channel and 1].process(x, ratios[p])
    }
}
