package com.streamzzz.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Shared maths for "which part of the screen goes on the stream".
object Framing {
    // Viewport (x, y, width, height) in encoder pixels. Positive pan = right / top.
    fun viewport(encW: Int, encH: Int, srcAspect: Float, zoom: Float, px: Float, py: Float): IntArray {
        val wv0 = max(encW.toFloat(), encH * srcAspect)
        val hv0 = wv0 / srcAspect
        val wv = wv0 * zoom
        val hv = hv0 * zoom
        val x = (encW - wv) / 2f - px * (wv - encW) / 2f
        val y = (encH - hv) / 2f - py * (hv - encH) / 2f
        return intArrayOf(x.roundToInt(), y.roundToInt(), wv.roundToInt(), hv.roundToInt())
    }
}

object CropEditor {

    private val QUALITIES = listOf(360, 480, 720, 1080, 1440)
    private val MODES = listOf("Full screen", "Center crop", "Custom crop")
    private val MODE_HINTS = listOf(
        "Show everything, like now",
        "Fill the frame with the middle of your game",
        "Move and zoom it yourself"
    )

    fun notifyService(c: Context) {
        if (StreamService.active) {
            c.startService(Intent(c, StreamService::class.java).setAction(StreamService.ACTION_REFRAME))
        }
    }

    // Adds the "Stream screen" card to the settings list.
    fun addCard(activity: Activity, container: LinearLayout, prefs: SharedPreferences, onChanged: () -> Unit) {
        val ui = Ui(activity)
        val mode = prefs.getInt("crop_mode", 0).coerceIn(0, 2)
        container.addView(ui.section("STREAM SCREEN"))
        val rows = ArrayList<View>()
        rows.add(
            ui.row(
                "\u2702\uFE0F", "Stream screen", "Choose which part of your game viewers see", MODES[mode]
            ) { showModes(activity, prefs, onChanged) }
        )
        if (mode == 2) {
            rows.add(
                ui.row("\uD83D\uDCD0", "Adjust crop", "Move and zoom the visible part", "Edit") {
                    showEditor(activity, prefs, onChanged)
                }
            )
        }
        container.addView(ui.card(rows), LinearLayout.LayoutParams(ui.MATCH, ui.WRAP))
    }

    private fun showModes(a: Activity, prefs: SharedPreferences, onChanged: () -> Unit) {
        val ui = Ui(a)
        val selected = prefs.getInt("crop_mode", 0).coerceIn(0, 2)
        ui.sheet { box, d ->
            box.addView(ui.sheetTitle("Stream screen"))
            MODES.forEachIndexed { i, label ->
                box.addView(
                    ui.optionRow(label, MODE_HINTS[i], i == selected) {
                        d.dismiss()
                        prefs.edit().putInt("crop_mode", i).apply()
                        notifyService(a)
                        onChanged()
                        if (i == 2) showEditor(a, prefs, onChanged)
                    },
                    LinearLayout.LayoutParams(ui.MATCH, ui.WRAP).apply { bottomMargin = ui.dp(4) }
                )
            }
        }
    }

    private class Info(val wo: Int, val ho: Int, val srcAspect: Float)

    // Size of the live video and the shape of your (landscape) game screen.
    private fun outputInfo(a: Activity, prefs: SharedPreferences): Info {
        val b = a.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val long = max(b.width(), b.height()).toDouble()
        val short = min(b.width(), b.height()).toDouble()
        val q = QUALITIES[prefs.getInt("q", 2).coerceIn(0, QUALITIES.size - 1)]
        val longOut = (Math.round(q * long / short / 8.0) * 8).toInt()
        val deviceLandscape = b.width() >= b.height()
        val portrait = when (prefs.getInt("orientation", 0)) {
            0 -> false
            1 -> true
            else -> !deviceLandscape
        }
        val aspect = (long / short).toFloat()
        return if (portrait) Info(q, longOut, aspect) else Info(longOut, q, aspect)
    }

    private fun showEditor(a: Activity, prefs: SharedPreferences, onChanged: () -> Unit) {
        val ui = Ui(a)
        val info = outputInfo(a, prefs)
        var zoom = prefs.getInt("crop_zoom", 100).coerceIn(100, 300)
        var px = prefs.getInt("crop_px", 0).coerceIn(-100, 100)
        var py = prefs.getInt("crop_py", 0).coerceIn(-100, 100)

        fun commit() {
            prefs.edit()
                .putInt("crop_zoom", zoom)
                .putInt("crop_px", px)
                .putInt("crop_py", py)
                .putInt("crop_mode", 2)
                .apply()
            notifyService(a)
        }

        ui.sheet { box, d ->
            d.setOnDismissListener { onChanged() }
            box.addView(ui.sheetTitle("Stream screen"))
            box.addView(
                ui.hint("Drag the pink window or use the sliders. Viewers only see what is inside it.")
            )

            lateinit var hBar: SeekBar
            lateinit var vBar: SeekBar

            val preview = CropPreview(a, ui, info.srcAspect, info.wo, info.ho) { nx, ny ->
                px = (nx * 100f).roundToInt()
                py = (ny * 100f).roundToInt()
                hBar.progress = px + 100
                vBar.progress = py + 100
                commit()
            }
            preview.set(zoom / 100f, px / 100f, py / 100f)
            box.addView(
                preview,
                LinearLayout.LayoutParams(ui.MATCH, ui.dp(170)).apply { bottomMargin = ui.dp(8) }
            )

            val z = ui.sliderRow("Zoom", 200, zoom - 100, { "${100 + it}%" }) { p, fromUser ->
                if (fromUser) {
                    zoom = 100 + p
                    preview.set(zoom / 100f, px / 100f, py / 100f)
                    commit()
                }
            }
            val h = ui.sliderRow("Left to right", 200, px + 100, { "${it - 100}" }) { p, fromUser ->
                if (fromUser) {
                    px = p - 100
                    preview.set(zoom / 100f, px / 100f, py / 100f)
                    commit()
                }
            }
            val v = ui.sliderRow("Down to up", 200, py + 100, { "${it - 100}" }) { p, fromUser ->
                if (fromUser) {
                    py = p - 100
                    preview.set(zoom / 100f, px / 100f, py / 100f)
                    commit()
                }
            }
            hBar = h.second
            vBar = v.second
            box.addView(z.first)
            box.addView(h.first)
            box.addView(v.first)

            val buttons = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, ui.dp(8), 0, 0)
            }
            buttons.addView(ui.pillButton("Reset", false) {
                zoom = 100
                px = 0
                py = 0
                z.second.progress = 0
                hBar.progress = 100
                vBar.progress = 100
                preview.set(1f, 0f, 0f)
                commit()
            })
            buttons.addView(
                ui.pillButton("Done", true) { d.dismiss() },
                LinearLayout.LayoutParams(ui.WRAP, ui.WRAP).apply { leftMargin = ui.dp(10) }
            )
            box.addView(buttons)
        }
    }

    // A small picture of your game screen with the part viewers will see.
    private class CropPreview(
        context: Context,
        private val ui: Ui,
        private val srcAspect: Float,
        private val wo: Int,
        private val ho: Int,
        private val onMove: (Float, Float) -> Unit
    ) : View(context) {

        private var zoom = 1f
        private var px = 0f
        private var py = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val frame = RectF()
        private val win = RectF()

        fun set(zoom: Float, px: Float, py: Float) {
            this.zoom = zoom
            this.px = px
            this.py = py
            invalidate()
        }

        // Visible part as a fraction of the screen: width, height.
        private fun fractions(): FloatArray {
            val wv0 = max(wo.toFloat(), ho * srcAspect)
            val hv0 = wv0 / srcAspect
            return floatArrayOf(
                min(1f, wo / (wv0 * zoom)),
                min(1f, ho / (hv0 * zoom))
            )
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            var fw0 = w
            var fh0 = w / srcAspect
            if (fh0 > h) {
                fh0 = h
                fw0 = h * srcAspect
            }
            val left = (w - fw0) / 2f
            val top = (h - fh0) / 2f
            frame.set(left, top, left + fw0, top + fh0)
            val r = ui.dp(12).toFloat()

            paint.style = Paint.Style.FILL
            paint.color = 0xFF2A2036.toInt()
            c.drawRoundRect(frame, r, r, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ui.dp(1).toFloat()
            paint.color = 0xFF3A3042.toInt()
            for (i in 1..2) {
                c.drawLine(left + fw0 * i / 3f, top, left + fw0 * i / 3f, top + fh0, paint)
                c.drawLine(left, top + fh0 * i / 3f, left + fw0, top + fh0 * i / 3f, paint)
            }

            val f = fractions()
            val vw = f[0] * fw0
            val vh = f[1] * fh0
            val cx = left + (0.5f + px * (1f - f[0]) / 2f) * fw0
            val cy = top + (0.5f - py * (1f - f[1]) / 2f) * fh0
            win.set(cx - vw / 2f, cy - vh / 2f, cx + vw / 2f, cy + vh / 2f)

            c.save()
            c.clipOutRect(win)
            paint.style = Paint.Style.FILL
            paint.color = 0xB0000000.toInt()
            c.drawRoundRect(frame, r, r, paint)
            c.restore()

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ui.dp(3).toFloat()
            paint.color = ui.ACCENT
            c.drawRoundRect(win, ui.dp(6).toFloat(), ui.dp(6).toFloat(), paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (frame.width() <= 0f || frame.height() <= 0f) return true
                    val f = fractions()
                    val ux = (e.x - frame.left) / frame.width()
                    val uy = (e.y - frame.top) / frame.height()
                    val nx = if (f[0] >= 0.999f) 0f
                    else ((ux - 0.5f) / ((1f - f[0]) / 2f)).coerceIn(-1f, 1f)
                    val ny = if (f[1] >= 0.999f) 0f
                    else (-(uy - 0.5f) / ((1f - f[1]) / 2f)).coerceIn(-1f, 1f)
                    px = nx
                    py = ny
                    invalidate()
                    onMove(nx, ny)
                }
            }
            return true
        }
    }

    // Small style kit so this file does not need anything from MainActivity.
    private class Ui(val a: Activity) {
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val SURFACE = 0xFF14101B.toInt()
        val BORDER = 0xFF251F2E.toInt()
        val FIELD = 0xFF1D1726.toInt()
        val TINT = 0xFF2A1626.toInt()
        val TEXT = 0xFFF4EEF7.toInt()
        val SOFT = 0xFFCFC6D6.toInt()
        val MUTED = 0xFF8E8499.toInt()
        val ACCENT = 0xFFFF4FA3.toInt()
        val ACCENT2 = 0xFFFF86C2.toInt()

        fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

        fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

        fun selectable(v: View) {
            val tv = TypedValue()
            a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            v.setBackgroundResource(tv.resourceId)
        }

        fun section(text: String) = TextView(a).apply {
            this.text = text
            setTextColor(ACCENT)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setPadding(dp(8), dp(22), 0, dp(8))
        }

        fun hint(text: String) = TextView(a).apply {
            this.text = text
            setTextColor(MUTED)
            textSize = 12f
            setPadding(dp(4), 0, dp(4), dp(10))
        }

        fun card(rows: List<View>): LinearLayout {
            val box = LinearLayout(a).apply {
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
                        View(a).apply { setBackgroundColor(BORDER) },
                        LinearLayout.LayoutParams(MATCH, 1).apply {
                            leftMargin = dp(70)
                            rightMargin = dp(16)
                        }
                    )
                }
                box.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
            }
            return box
        }

        fun row(icon: String, title: String, subtitle: String?, value: String?, onClick: () -> Unit): LinearLayout {
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(16), dp(12))
            }
            selectable(r)
            r.setOnClickListener { onClick() }
            r.addView(
                TextView(a).apply {
                    text = icon
                    textSize = 17f
                    gravity = Gravity.CENTER
                    background = rounded(TINT, 13)
                },
                LinearLayout.LayoutParams(dp(42), dp(42))
            )
            val left = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
            }
            left.addView(TextView(a).apply {
                text = title
                setTextColor(TEXT)
                textSize = 16f
            })
            if (subtitle != null) {
                left.addView(TextView(a).apply {
                    text = subtitle
                    setTextColor(MUTED)
                    textSize = 12f
                    setPadding(0, dp(2), 0, 0)
                })
            }
            r.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (value != null) {
                r.addView(TextView(a).apply {
                    text = value
                    setTextColor(ACCENT)
                    textSize = 14f
                    maxLines = 1
                    gravity = Gravity.END
                })
            }
            return r
        }

        fun sheet(build: (LinearLayout, Dialog) -> Unit) {
            val d = Dialog(a)
            d.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val r = dp(28).toFloat()
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(0xFF15111C.toInt())
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setStroke(dp(1), BORDER)
                }
                setPadding(dp(20), dp(10), dp(20), dp(24))
            }
            box.addView(
                View(a).apply { background = rounded(0xFF3A3342.toInt(), 3) },
                LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
            )
            build(box, d)
            val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false }
            scroll.addView(box)
            d.setContentView(scroll)
            d.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(min(a.resources.displayMetrics.widthPixels, dp(520)), WRAP)
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.65f)
                setWindowAnimations(android.R.style.Animation_InputMethod)
            }
            d.show()
        }

        fun sheetTitle(text: String) = TextView(a).apply {
            this.text = text
            setTextColor(TEXT)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, 0, dp(10))
        }

        fun optionRow(label: String, sub: String, on: Boolean, onClick: () -> Unit): View {
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            if (on) r.background = rounded(0x22FF4FA3, 16) else selectable(r)
            val left = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            left.addView(TextView(a).apply {
                text = label
                setTextColor(if (on) TEXT else SOFT)
                textSize = 16f
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            })
            left.addView(TextView(a).apply {
                text = sub
                setTextColor(MUTED)
                textSize = 12f
            })
            r.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
            r.addView(TextView(a).apply {
                text = if (on) "\u25CF" else "\u25CB"
                setTextColor(if (on) ACCENT else 0xFF5A5164.toInt())
                textSize = 18f
            })
            r.setOnClickListener { onClick() }
            return r
        }

        fun pillButton(text: String, filled: Boolean, onClick: () -> Unit) = TextView(a).apply {
            this.text = text
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (filled) Color.WHITE else SOFT)
            background = if (filled) {
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(ACCENT, ACCENT2)).apply {
                    cornerRadius = dp(22).toFloat()
                }
            } else {
                rounded(FIELD, 22)
            }
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener { onClick() }
        }

        // Label + value text + slider. Returns the whole row and the slider.
        fun sliderRow(
            label: String, max: Int, progress: Int,
            format: (Int) -> String, onChange: (Int, Boolean) -> Unit
        ): Pair<LinearLayout, SeekBar> {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(6))
            }
            val top = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            top.addView(
                TextView(a).apply {
                    text = label
                    setTextColor(SOFT)
                    textSize = 14f
                },
                LinearLayout.LayoutParams(0, WRAP, 1f)
            )
            val value = TextView(a).apply {
                text = format(progress)
                setTextColor(ACCENT)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            }
            top.addView(value)
            val bar = SeekBar(a).apply {
                this.max = max
                this.progress = progress
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    value.text = format(p)
                    onChange(p, fromUser)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            box.addView(top)
            box.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            return Pair(box, bar)
        }
    }
}
