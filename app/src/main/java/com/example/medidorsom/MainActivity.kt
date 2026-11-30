package com.example.medidorsom

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// Cores (claro / escuro) e utilitários
// ---------------------------------------------------------------------------
class Palette(night: Boolean) {
    val bg = Color.parseColor(if (night) "#0F1317" else "#EDF1F4")
    val card = Color.parseColor(if (night) "#182027" else "#FFFFFF")
    val tile = Color.parseColor(if (night) "#1F2A33" else "#E3E9EE")
    val ink = Color.parseColor(if (night) "#E8EEF2" else "#192127")
    val muted = Color.parseColor(if (night) "#8C9BA6" else "#5A6873")
    val line = Color.parseColor(if (night) "#2B3741" else "#D3DBE1")
    val ok = Color.parseColor(if (night) "#3FD18F" else "#168A58")
    val warn = Color.parseColor(if (night) "#F2AA38" else "#C27A00")
    val bad = Color.parseColor(if (night) "#FF5E53" else "#D3342B")
    val low = Color.parseColor(if (night) "#6FA8DC" else "#2F6FA8")
    val btn = Color.parseColor(if (night) "#E8EEF2" else "#192127")
    val btnInk = Color.parseColor(if (night) "#0F1317" else "#FFFFFF")
}

fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)

/** Mistura duas cores: t = peso de [a]; (1 - t) = peso de [b]. */
fun mix(a: Int, b: Int, t: Float): Int {
    val r = (Color.red(a) * t + Color.red(b) * (1f - t)).roundToInt()
    val g = (Color.green(a) * t + Color.green(b) * (1f - t)).roundToInt()
    val bl = (Color.blue(a) * t + Color.blue(b) * (1f - t)).roundToInt()
    return Color.rgb(r, g, bl)
}

private fun fmt(v: Float): String =
    if (v <= -119f) "--" else String.format("%.1f", v).replace('-', '−')

class Status(val title: String, val tip: String, val color: Int, val adj: String?, val adjLabel: String?, val kind: Int = 0)

class Opened(val rec: AudioRecord, val label: String, val channels: Int)

// ---------------------------------------------------------------------------
// Logo do cabeçalho (mesmas barras do ícone do app)
// ---------------------------------------------------------------------------
class LogoView(c: Context, private val p: Palette) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heights = floatArrayOf(0.38f, 0.70f, 1.0f, 0.60f, 0.44f)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val bw = w * 0.12f
        val gap = w * 0.075f
        val x0 = (w - (5 * bw + 4 * gap)) / 2f
        for (i in 0 until 5) {
            val hh = heights[i] * h * 0.86f
            val x = x0 + i * (bw + gap)
            paint.color = when (i) {
                2 -> p.ink
                1, 3 -> p.ok
                else -> withAlpha(p.ok, 150)
            }
            cv.drawRoundRect(x, (h - hh) / 2f, x + bw, (h + hh) / 2f, bw / 2f, bw / 2f, paint)
        }
    }
}

// ---------------------------------------------------------------------------
// Medidor segmentado (estilo LED) com zonas de cor e marcador de pico
// ---------------------------------------------------------------------------
class MeterView(c: Context, private val p: Palette) : View(c) {
    var rms = -120f
    var peak = -120f

    private val segs = 40
    private val step = 60f / segs // 1,5 dB por segmento
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = p.muted
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun zone(d: Float): Int = when {
        d < -18f -> p.low
        d < -6f -> p.ok
        d < -2f -> p.warn
        else -> p.bad
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val top = dp(8f)
        val bh = dp(30f)
        val gap = dp(2f)
        val segW = (w - gap * (segs - 1)) / segs
        val r = dp(3f)

        paint.style = Paint.Style.FILL
        for (i in 0 until segs) {
            val mid = -60f + i * step + step / 2f
            val x0 = i * (segW + gap)
            paint.color = withAlpha(zone(mid), if (rms >= mid) 255 else 46)
            cv.drawRoundRect(x0, top, x0 + segW, top + bh, r, r, paint)
        }

        if (peak > -59f) {
            val i = ((peak + 60f) / step).toInt().coerceIn(0, segs - 1)
            val x0 = i * (segW + gap)
            paint.color = p.ink
            cv.drawRoundRect(x0, top - dp(4f), x0 + segW, top + bh + dp(4f), r, r, paint)
        }

        var d = -60
        while (d <= 0) {
            val x = ((d + 60f) / 60f) * w
            val label = if (d == 0) "0" else d.toString().replace('-', '−')
            txt.textAlign = when (d) {
                -60 -> Paint.Align.LEFT
                0 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            cv.drawText(label, x, top + bh + dp(6f) + txt.textSize, txt)
            d += 10
        }
    }
}

// ---------------------------------------------------------------------------
// Painel em tela cheia: a barra colorida e a instrução (aumentar, reduzir ou
// manter o ganho) ocupam a tela; o número em dBFS fica como detalhe.
// ---------------------------------------------------------------------------
class PanelView(c: Context, private val p: Palette) : View(c) {
    var numberText = "--"
    var adjText: String? = null
    var adjLabel = ""
    var statusText = ""
    var kind = 0 // 0 neutro, 1 aumentar, 2 reduzir, 3 ok, 4 estouro
    var color = p.muted
    var alarm = false
    var flashPhase = false
    var flashEnabled = true
    var rms = -120f
    var peak = -120f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val segs = 40
    private val step = 60f / segs

    private fun zone(d: Float): Int = when {
        d < -18f -> p.low
        d < -6f -> p.ok
        d < -2f -> p.warn
        else -> p.bad
    }

    private fun message(): String = when (kind) {
        1 -> "AUMENTE O GANHO"
        2 -> "REDUZA O GANHO"
        3 -> "NÍVEL OK"
        4 -> "ESTOUROU! REDUZA"
        else -> statusText.uppercase()
    }

    /** Maior tamanho de texto (até [maxSize]) em que [s] cabe em [maxWidth]. */
    private fun fitSize(s: String, tf: Typeface, maxWidth: Float, maxSize: Float): Float {
        paint.typeface = tf
        paint.textSize = 100f
        val wd = paint.measureText(s)
        return if (wd <= 0f) maxSize else min(maxSize, 100f * maxWidth / wd)
    }

    private fun drawLabel(cv: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, tf: Typeface, align: Paint.Align) {
        paint.style = Paint.Style.FILL
        paint.typeface = tf
        paint.textSize = size
        paint.textAlign = align
        paint.color = col
        cv.drawText(s, x, y, paint)
    }

    private fun drawArrow(cv: Canvas, cx: Float, cy: Float, s: Float, up: Boolean, col: Int) {
        val half = s / 2f
        val stem = s * 0.18f
        val dir = if (up) -1f else 1f
        path.reset()
        path.moveTo(cx, cy + dir * half)
        path.lineTo(cx + half, cy)
        path.lineTo(cx + stem, cy)
        path.lineTo(cx + stem, cy - dir * half)
        path.lineTo(cx - stem, cy - dir * half)
        path.lineTo(cx - stem, cy)
        path.lineTo(cx - half, cy)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = col
        cv.drawPath(path, paint)
    }

    private fun drawIcon(cv: Canvas, cx: Float, cy: Float, s: Float, col: Int) {
        when (kind) {
            1 -> drawArrow(cv, cx, cy, s, true, col)
            2 -> drawArrow(cv, cx, cy, s, false, col)
            3 -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = s * 0.16f
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = col
                path.reset()
                path.moveTo(cx - s * 0.42f, cy + s * 0.02f)
                path.lineTo(cx - s * 0.12f, cy + s * 0.32f)
                path.lineTo(cx + s * 0.44f, cy - s * 0.30f)
                cv.drawPath(path, paint)
                paint.strokeCap = Paint.Cap.BUTT
            }
            4 -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = s * 0.16f
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = col
                cv.drawLine(cx - s * 0.32f, cy - s * 0.32f, cx + s * 0.32f, cy + s * 0.32f, paint)
                cv.drawLine(cx - s * 0.32f, cy + s * 0.32f, cx + s * 0.32f, cy - s * 0.32f, paint)
                paint.strokeCap = Paint.Cap.BUTT
            }
            else -> {}
        }
    }

    private fun drawBar(cv: Canvas, left: Float, top: Float, width: Float, height: Float) {
        val gap = max(2f, width / segs * 0.1f)
        val segW = (width - gap * (segs - 1)) / segs
        val r = min(segW / 2f, height * 0.12f)
        paint.style = Paint.Style.FILL
        for (i in 0 until segs) {
            val mid = -60f + i * step + step / 2f
            val x0 = left + i * (segW + gap)
            paint.color = withAlpha(zone(mid), if (rms >= mid) 255 else 46)
            cv.drawRoundRect(x0, top, x0 + segW, top + height, r, r, paint)
        }
        if (peak > -59f) {
            val i = ((peak + 60f) / step).toInt().coerceIn(0, segs - 1)
            val x0 = left + i * (segW + gap)
            val ext = height * 0.10f
            paint.color = p.ink
            cv.drawRoundRect(x0 - gap, top - ext, x0 + segW + gap, top + height + ext, r, r, paint)
        }
    }

    /** Colchete "IDEAL" sobre a faixa de −18 a −6 dBFS. */
    private fun drawIdeal(cv: Canvas, left: Float, width: Float, y: Float, labelSize: Float) {
        val x1 = left + ((-18f + 60f) / 60f) * width
        val x2 = left + ((-6f + 60f) / 60f) * width
        val t = max(3f, labelSize * 0.12f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = t
        paint.strokeCap = Paint.Cap.BUTT
        paint.color = p.ok
        cv.drawLine(x1, y, x2, y, paint)
        cv.drawLine(x1, y, x1, y + t * 3f, paint)
        cv.drawLine(x2, y, x2, y + t * 3f, paint)
        drawLabel(cv, "IDEAL", (x1 + x2) / 2f, y - t * 2f, labelSize, p.ok, bold, Paint.Align.CENTER)
    }

    private fun drawScale(cv: Canvas, left: Float, width: Float, baseline: Float, size: Float) {
        var d = -60
        while (d <= 0) {
            val x = left + ((d + 60f) / 60f) * width
            val label = if (d == 0) "0" else d.toString().replace('-', '−')
            val al = when (d) {
                -60 -> Paint.Align.LEFT
                0 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            drawLabel(cv, label, x, baseline, size, p.muted, regular, al)
            d += 10
        }
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val bg = if (alarm) {
            val t = if (!flashEnabled) 0.42f else if (flashPhase) 0.58f else 0.14f
            mix(p.bad, p.card, t)
        } else mix(color, p.card, 0.16f)
        cv.drawColor(bg)
        val accent = if (alarm) p.ink else color
        if (w >= h) landscape(cv, w, h, accent) else portrait(cv, w, h, accent)
    }

    // ---- celular em pé: instrução em cima, barra grande embaixo ----
    private fun portrait(cv: Canvas, w: Float, h: Float, accent: Int) {
        val pad = w * 0.06f
        val cx = w / 2f

        drawLabel(cv, "$numberText dBFS", cx, h * 0.055f, w * 0.055f, p.muted, medium, Paint.Align.CENTER)

        drawIcon(cv, cx, h * 0.165f, min(w * 0.34f, h * 0.14f), accent)

        val msg = message()
        val ms = fitSize(msg, bold, w * 0.92f, h * 0.055f)
        drawLabel(cv, msg, cx, h * 0.305f, ms, accent, bold, Paint.Align.CENTER)

        val adj = adjText
        if (adj != null && kind != 3) {
            val aSize = fitSize("+12 dB", bold, w * 0.75f, h * 0.10f)
            drawLabel(cv, adj, cx, h * 0.43f, aSize, accent, bold, Paint.Align.CENTER)
        }

        val left = pad
        val bw = w - 2f * pad
        val top = h * 0.585f
        val mh = h * 0.23f
        val labelSize = w * 0.04f
        drawBar(cv, left, top, bw, mh)
        drawIdeal(cv, left, bw, top - h * 0.014f, labelSize)
        drawScale(cv, left, bw, top + mh + labelSize * 1.6f, labelSize)
        drawLabel(cv, "Pico ideal: −18 a −6 dBFS", cx, h * 0.93f, w * 0.04f, p.muted, regular, Paint.Align.CENTER)
    }

    // ---- celular deitado: instrução em cima, barra enorme ocupando a largura ----
    private fun landscape(cv: Canvas, w: Float, h: Float, accent: Int) {
        val pad = h * 0.07f

        drawLabel(cv, "$numberText dBFS", pad, pad + h * 0.06f, h * 0.07f, p.muted, medium, Paint.Align.LEFT)

        drawIcon(cv, w * 0.17f, h * 0.36f, min(h * 0.36f, w * 0.14f), accent)

        val textX = w * 0.32f
        val msg = message()
        val ms = fitSize(msg, bold, w * 0.62f, h * 0.15f)
        drawLabel(cv, msg, textX, h * 0.30f, ms, accent, bold, Paint.Align.LEFT)

        val adj = adjText
        if (adj != null && kind != 3) {
            val aSize = fitSize("+12 dB", bold, w * 0.45f, h * 0.20f)
            drawLabel(cv, adj, textX, h * 0.52f, aSize, accent, bold, Paint.Align.LEFT)
        }

        val left = pad
        val bw = w - 2f * pad
        val top = h * 0.66f
        val mh = h * 0.22f
        val labelSize = h * 0.045f
        drawBar(cv, left, top, bw, mh)
        drawIdeal(cv, left, bw, top - h * 0.03f, labelSize)
        drawScale(cv, left, bw, top + mh + labelSize * 1.5f, labelSize)
    }
}

// ---------------------------------------------------------------------------
// Gráfico dos últimos 30 segundos (20 pontos por segundo) com degradê
// ---------------------------------------------------------------------------
class HistoryView(c: Context, private val p: Palette) : View(c) {
    private val n = 600
    private val rmsA = FloatArray(n)
    private val peakA = FloatArray(n)
    private var head = 0
    private var size = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val area = Path()
    private var shader: LinearGradient? = null
    private var shaderH = 0f
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = p.muted
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    fun push(r: Float, pk: Float) {
        rmsA[head] = r
        peakA[head] = pk
        head = (head + 1) % n
        if (size < n) size++
        invalidate()
    }

    fun clear() {
        head = 0
        size = 0
        invalidate()
    }

    fun recentPeak(count: Int): Float {
        var m = -120f
        val k = min(count, size)
        for (i in 1..k) {
            val v = peakA[(head - i + n) % n]
            if (v > m) m = v
        }
        return m
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        fun y(d: Float): Float = h - ((d.coerceIn(-60f, 0f) + 60f) / 60f) * h

        paint.style = Paint.Style.FILL
        paint.color = withAlpha(p.ok, 36)
        cv.drawRect(0f, y(-6f), w, y(-18f), paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = p.line
        for (d in intArrayOf(-60, -40, -20, 0)) {
            val yy = y(d.toFloat()).coerceIn(1f, h - 1f)
            cv.drawLine(0f, yy, w, yy, paint)
            val t = if (d == 0) "0 dB" else d.toString().replace('-', '−') + " dB"
            val ty = if (d == 0) yy + label.textSize + dp(2f) else yy - dp(3f)
            cv.drawText(t, dp(4f), ty, label)
        }
        if (size < 2) return

        fun trace(arr: FloatArray, out: Path) {
            out.reset()
            for (i in 0 until size) {
                val idx = (head - size + i + n) % n
                val x = w * (n - size + i) / (n - 1f)
                val yy = y(arr[idx])
                if (i == 0) out.moveTo(x, yy) else out.lineTo(x, yy)
            }
        }

        trace(peakA, path)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = withAlpha(p.ink, 110)
        cv.drawPath(path, paint)

        trace(rmsA, path)
        area.set(path)
        area.lineTo(w, h)
        area.lineTo(w * (n - size) / (n - 1f), h)
        area.close()
        if (shader == null || shaderH != h) {
            shader = LinearGradient(0f, 0f, 0f, h, withAlpha(p.ok, 120), withAlpha(p.ok, 0), Shader.TileMode.CLAMP)
            shaderH = h
        }
        paint.style = Paint.Style.FILL
        paint.shader = shader
        cv.drawPath(area, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2.5f)
        paint.color = p.ok
        cv.drawPath(path, paint)
    }
}

// ---------------------------------------------------------------------------
// Botão com ícone + texto
// ---------------------------------------------------------------------------
class IconButton(c: Context, p: Palette, filled: Boolean) : LinearLayout(c) {
    private val icon = ImageView(c)
    private val caption = TextView(c)

    init {
        val d = resources.displayMetrics.density
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        val shape = GradientDrawable().apply {
            setColor(if (filled) p.btn else p.card)
            cornerRadius = 16f * d
            if (!filled) setStroke((1f * d).roundToInt(), p.line)
        }
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(70, 128, 128, 128)), shape, null)
        val fg = if (filled) p.btnInk else p.ink
        icon.setColorFilter(fg)
        caption.setTextColor(fg)
        caption.textSize = 15f
        caption.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val side = (22f * d).roundToInt()
        addView(icon, LinearLayout.LayoutParams(side, side))
        addView(caption, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { leftMargin = (6f * d).roundToInt() })
    }

    fun set(iconRes: Int, text: String) {
        icon.setImageResource(iconRes)
        caption.text = text
        contentDescription = text
    }
}

// ---------------------------------------------------------------------------
// Tela principal
// ---------------------------------------------------------------------------
class MainActivity : Activity() {

    companion object {
        const val SAMPLE_RATE = 44100
        const val TARGET_DB = -12f
        const val REQ_MIC = 1
        const val BANNER_NONE = 0
        const val BANNER_PERMISSION = 1
        const val BANNER_SILENT = 2
        const val BANNER_ERROR = 3
    }

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var pal: Palette
    private lateinit var audioManager: AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences by lazy { getSharedPreferences("medidor", Context.MODE_PRIVATE) }

    private lateinit var fullUi: LinearLayout
    private lateinit var panel: PanelView
    private lateinit var btnClose: TextView
    private lateinit var heroCard: LinearLayout
    private lateinit var tvRms: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvTip: TextView
    private lateinit var tvSource: TextView
    private lateinit var tvChip: TextView
    private lateinit var tvPeakHold: TextView
    private lateinit var tvPeakMax: TextView
    private lateinit var tvClips: TextView
    private lateinit var tvLR: TextView
    private lateinit var tvMicName: TextView
    private lateinit var tvCal: TextView
    private lateinit var tvAdj: TextView
    private lateinit var tvAdjLabel: TextView
    private lateinit var adjBox: LinearLayout
    private lateinit var tvHelpArrow: TextView
    private lateinit var helpBody: LinearLayout
    private lateinit var meter: MeterView
    private lateinit var history: HistoryView
    private lateinit var btnToggle: IconButton
    private lateinit var banner: LinearLayout
    private lateinit var tvBanner: TextView
    private lateinit var btnBanner: Button

    @Volatile private var currentSession = 0
    private var worker: Thread? = null
    private var userPaused = false
    private var askedPermission = false
    private var waitingPermission = false
    private var deadRetries = 0
    private var bannerMode = BANNER_NONE
    private var pillColor = 0
    private var heroColor = 0

    private var devices: List<AudioDeviceInfo> = emptyList()
    private var deviceNames: List<String> = emptyList()
    private var selectedDeviceId = -1 // -1 = automático

    // ajustes salvos
    private var chanMode = 0 // 0 automático, 1 esquerdo, 2 direito
    private var speedIdx = 1 // 0 rápido, 1 médio, 2 lento
    private val taus = doubleArrayOf(125.0, 300.0, 1000.0)
    private var calDb = 0f
    private var flashEnabled = true

    // medições
    private var msS0 = 0.0
    private var msS1 = 0.0
    private var lastChunkT = 0L
    private var rmsDisp = -120f
    private var peakHold = -120f
    private var peakHoldT = 0L
    private var peakMax = -120f
    private var lastPkL = -120f
    private var lastPkR = -120f
    private var clips = 0
    private var lastClipT = -100000L
    private var silent = false

    // alerta de estouro e tela cheia
    private var alarmActive = false
    private var flashPhase = false
    private var panelMode = false
    private var normalUiFlags = 0

    private val flashRunnable = object : Runnable {
        override fun run() {
            if (!alarmActive || !flashEnabled) return
            flashPhase = !flashPhase
            applyHeroBackground()
            main.postDelayed(this, 300)
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            onDevicesChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            onDevicesChanged()
        }
    }

    // ----------------------------------------------------------------- ciclo
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        pal = Palette(night)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        chanMode = prefs.getInt("chan", 0).coerceIn(0, 2)
        speedIdx = prefs.getInt("speed", 1).coerceIn(0, 2)
        calDb = prefs.getFloat("cal", 0f)
        flashEnabled = prefs.getBoolean("flash", true)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.card
        if (!night) {
            normalUiFlags =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = normalUiFlags

        buildUi()
        audioManager.registerAudioDeviceCallback(deviceCallback, main)
        refreshDevices()
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        if (panelMode) setFullscreenBars(true)
        refreshDevices()
        deadRetries = 0
        if (waitingPermission) return
        if (!userPaused) tryStart() else updateUi()
    }

    override fun onPause() {
        super.onPause()
        stopCapture()
        updateUi()
    }

    override fun onStop() {
        super.onStop()
        stopCapture()
        updateUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacks(flashRunnable)
        try {
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        } catch (e: Exception) {
        }
        stopCapture()
    }

    override fun onBackPressed() {
        if (panelMode) exitPanel() else super.onBackPressed()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && panelMode) setFullscreenBars(true)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        waitingPermission = false
        if (results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
            hideBanner()
            if (!userPaused) tryStart() else updateUi()
        } else {
            showBanner(BANNER_PERMISSION)
            updateUi()
        }
    }

    // ------------------------------------------------------------ tela cheia
    private fun setFullscreenBars(on: Boolean) {
        window.decorView.systemUiVisibility = if (on) {
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        } else normalUiFlags
    }

    private fun enterPanel() {
        panelMode = true
        fullUi.visibility = View.GONE
        panel.visibility = View.VISIBLE
        btnClose.visibility = View.VISIBLE
        // permite girar a tela mesmo com a rotação automática desligada no Android
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        setFullscreenBars(true)
        if (worker == null && !waitingPermission) {
            userPaused = false
            deadRetries = 0
            tryStart()
        }
        panel.invalidate()
        Toast.makeText(this, "Toque no ✕ ou use Voltar para sair", Toast.LENGTH_SHORT).show()
    }

    private fun exitPanel() {
        panelMode = false
        panel.visibility = View.GONE
        btnClose.visibility = View.GONE
        fullUi.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setFullscreenBars(false)
    }

    // ------------------------------------------------------------ permissão
    private fun hasPermission() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMic() {
        askedPermission = true
        waitingPermission = true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)))
        } catch (e: Exception) {
        }
    }

    private fun tryStart() {
        if (worker != null) return
        if (!hasPermission()) {
            if (!askedPermission) requestMic() else showBanner(BANNER_PERMISSION)
            updateUi()
            return
        }
        startCapture()
    }

    // ---------------------------------------------------------------- captura
    private fun openRecord(source: Int, mask: Int, size: Int): AudioRecord? {
        return try {
            val r = AudioRecord(source, SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_16BIT, size)
            if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                r.release()
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun openBest(channels: Int): Opened? {
        val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return null
        val frames = SAMPLE_RATE / 20
        val size = max(minBuf, frames * 2 * channels * 4)

        val unprocessed =
            audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        if (unprocessed) {
            openRecord(MediaRecorder.AudioSource.UNPROCESSED, mask, size)
                ?.let { return Opened(it, "Sem processamento do sistema", channels) }
        }
        openRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, mask, size)
            ?.let { return Opened(it, "Processamento mínimo (voz)", channels) }
        openRecord(MediaRecorder.AudioSource.MIC, mask, size)
            ?.let { return Opened(it, "Padrão do sistema (pode ter ganho automático)", channels) }
        return null
    }

    private fun startCapture() {
        if (worker != null) return
        val opened = openBest(2) ?: openBest(1)
        if (opened == null) {
            showBanner(BANNER_ERROR,
                "Não foi possível abrir o microfone. Feche apps que possam estar usando e toque em Iniciar.")
            updateUi()
            return
        }
        val recorder = opened.rec

        if (selectedDeviceId != -1) {
            devices.firstOrNull { it.id == selectedDeviceId }?.let { recorder.setPreferredDevice(it) }
        }

        hideBanner()
        silent = false
        rmsDisp = -120f
        peakHold = -120f
        msS0 = 0.0
        msS1 = 0.0
        lastChunkT = 0L
        tvSource.text = "Fonte: " + opened.label + " · " + (if (opened.channels == 2) "2 canais" else "1 canal")

        if (!prefs.getBoolean("helpSeen", false)) {
            prefs.edit().putBoolean("helpSeen", true).apply()
            setHelpOpen(false)
        }

        val session = ++currentSession
        val frames = SAMPLE_RATE / 20 // blocos de 50 ms
        val channels = opened.channels
        val t = Thread { capture(recorder, session, frames, channels) }
        worker = t
        t.start()
        updateUi()
    }

    private fun stopCapture() {
        currentSession++
        val w = worker
        worker = null
        try {
            w?.join(500)
        } catch (e: InterruptedException) {
        }
    }

    private fun restartCapture() {
        stopCapture()
        tryStart()
    }

    private fun failed(msg: String) {
        stopCapture()
        showBanner(BANNER_ERROR, msg)
        updateUi()
    }

    private fun dbfs(v: Double): Float =
        if (v < 1.0) -120f else (20.0 * log10(v / 32768.0)).toFloat()

    // roda na thread de captura
    private fun capture(rec: AudioRecord, session: Int, frames: Int, channels: Int) {
        val buf = ShortArray(frames * channels)
        val sum = DoubleArray(2)
        val sum2 = DoubleArray(2)
        val mx = IntArray(2)
        val mn = IntArray(2)
        val raw = IntArray(2)
        var silentChunks = 0
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                main.post {
                    if (session == currentSession) {
                        failed("O microfone não iniciou. Ele pode estar em uso por outro app.")
                    }
                }
            } else {
                while (session == currentSession) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) {
                        main.post {
                            if (session == currentSession) {
                                if (n == AudioRecord.ERROR_DEAD_OBJECT && deadRetries < 3) {
                                    deadRetries++
                                    restartCapture()
                                } else {
                                    failed("A captura de áudio foi interrompida. Toque em Iniciar para tentar de novo.")
                                }
                            }
                        }
                        break
                    }
                    val fr = n / channels
                    if (fr == 0) continue

                    for (c in 0 until 2) {
                        sum[c] = 0.0
                        sum2[c] = 0.0
                        mx[c] = -32768
                        mn[c] = 32767
                        raw[c] = 0
                    }
                    var i = 0
                    while (i + channels <= n) {
                        for (c in 0 until channels) {
                            val s = buf[i + c].toInt()
                            sum[c] += s.toDouble()
                            sum2[c] += s.toDouble() * s
                            if (s > mx[c]) mx[c] = s
                            if (s < mn[c]) mn[c] = s
                            val a = if (s < 0) -s else s
                            if (a > raw[c]) raw[c] = a
                        }
                        i += channels
                    }

                    var ms0 = 0.0
                    var ms1 = 0.0
                    var pk0 = 0.0
                    var pk1 = 0.0
                    for (c in 0 until min(2, channels)) {
                        val mean = sum[c] / fr
                        val ms = max(0.0, sum2[c] / fr - mean * mean) // sem componente contínua (DC)
                        val pk = max(0.0, max(mx[c] - mean, mean - mn[c]))
                        if (c == 0) {
                            ms0 = ms
                            pk0 = pk
                        } else {
                            ms1 = ms
                            pk1 = pk
                        }
                    }
                    val raw0 = raw[0]
                    val raw1 = if (channels > 1) raw[1] else 0
                    if (max(raw0, raw1) == 0) silentChunks++ else silentChunks = 0
                    val isSilent = silentChunks >= 60 // 3 s de silêncio digital absoluto

                    main.post {
                        if (session == currentSession) onChunk(ms0, ms1, pk0, pk1, raw0, raw1, isSilent)
                    }
                }
            }
        } catch (e: Exception) {
            main.post {
                if (session == currentSession) {
                    failed("Erro ao ler o microfone: " + (e.message ?: "desconhecido"))
                }
            }
        } finally {
            try {
                rec.stop()
            } catch (e: Exception) {
            }
            rec.release()
        }
    }

    // ------------------------------------------------------------ dispositivos
    private fun devName(d: AudioDeviceInfo): String {
        val base = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Microfone do aparelho"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Fone com fio"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "Microfone USB"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            else -> "Entrada de áudio"
        }
        val product = d.productName?.toString().orEmpty()
        return if (product.isNotBlank() && d.type != AudioDeviceInfo.TYPE_BUILTIN_MIC) "$base ($product)" else base
    }

    private fun refreshDevices() {
        devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.isSource }
        val base = devices.map { devName(it) }
        val counts = base.groupingBy { it }.eachCount()
        val seen = HashMap<String, Int>()
        deviceNames = base.map { name ->
            if ((counts[name] ?: 1) > 1) {
                val k = (seen[name] ?: 0) + 1
                seen[name] = k
                "$name $k"
            } else name
        }
        updateMicName()
    }

    private fun onDevicesChanged() {
        refreshDevices()
        if (selectedDeviceId != -1 && devices.none { it.id == selectedDeviceId }) {
            selectedDeviceId = -1
            updateMicName()
            if (worker != null) restartCapture()
        }
    }

    private fun updateMicName() {
        val idx = devices.indexOfFirst { it.id == selectedDeviceId }
        tvMicName.text = if (selectedDeviceId == -1 || idx < 0) "Automático" else deviceNames[idx]
    }

    private fun chooseMic() {
        val items = arrayOf("Automático (padrão do aparelho)") + deviceNames.toTypedArray()
        val checked = devices.indexOfFirst { it.id == selectedDeviceId } + 1
        AlertDialog.Builder(this)
            .setTitle("Microfone de entrada")
            .setSingleChoiceItems(items, checked) { dialog, which ->
                selectedDeviceId = if (which == 0) -1 else devices[which - 1].id
                updateMicName()
                dialog.dismiss()
                if (worker != null) restartCapture()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------------------------------------------------------------- medições
    private fun onChunk(ms0: Double, ms1: Double, pk0: Double, pk1: Double, raw0: Int, raw1: Int, isSilent: Boolean) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastChunkT == 0L) 50.0 else (now - lastChunkT).toDouble().coerceIn(10.0, 500.0)
        lastChunkT = now
        val a = 1.0 - exp(-dt / taus[speedIdx])
        msS0 += (ms0 - msS0) * a
        msS1 += (ms1 - msS1) * a

        val off = calDb
        fun lv(v: Double): Float {
            val d = dbfs(v)
            return if (d <= -119f) -120f else d + off
        }
        val rms0 = lv(sqrt(msS0))
        val rms1 = lv(sqrt(msS1))
        val p0 = lv(pk0)
        val p1 = lv(pk1)
        lastPkL = p0
        lastPkR = p1

        val idx = when (chanMode) {
            1 -> 0
            2 -> 1
            else -> if (p0 >= p1) 0 else 1
        }
        val rmsSel = if (chanMode == 0) max(rms0, rms1) else if (idx == 0) rms0 else rms1
        val pkSel = if (chanMode == 0) max(p0, p1) else if (idx == 0) p0 else p1
        val rawSel = if (chanMode == 0) max(raw0, raw1) else if (idx == 0) raw0 else raw1

        rmsDisp = rmsSel
        if (pkSel >= peakHold) {
            peakHold = pkSel
            peakHoldT = now
        } else if (now - peakHoldT > 1500) {
            peakHold = max(pkSel, peakHold - 0.8f)
        }
        if (pkSel > peakMax) peakMax = pkSel
        if (rawSel >= 32600) {
            if (now - lastClipT > 300) clips++
            lastClipT = now
        }
        history.push(rmsSel, pkSel)

        if (isSilent != silent) {
            silent = isSilent
            if (silent) showBanner(BANNER_SILENT) else if (bannerMode == BANNER_SILENT) hideBanner()
        }
        render(now)
    }

    private fun computeStatus(now: Long): Status {
        val recent = history.recentPeak(60) // últimos 3 s
        if (now - lastClipT < 3000) {
            return Status("Clipping: o sinal estourou",
                "Reduza o ganho ou o volume de entrada em pelo menos 6 dB.", pal.bad, "−6 dB", "reduza o ganho", 4)
        }
        if (recent < -55f) {
            return Status("Sem sinal", "Fale ou toque o som que você quer medir.", pal.muted, null, null)
        }
        val diff = (TARGET_DB - recent).roundToInt()
        return when {
            recent > -6f -> Status("Alto demais",
                "Reduza cerca de ${abs(diff)} dB para ter margem contra distorção.",
                pal.warn, "−${abs(diff)} dB", "reduza o ganho", 2)
            recent >= -18f -> Status("Nível bom", "Mantenha o ajuste atual.", pal.ok, "OK", "mantenha como está", 3)
            else -> Status("Baixo",
                "Aumente cerca de $diff dB no ganho ou no volume de entrada.",
                pal.low, "+$diff dB", "aumente o ganho", 1)
        }
    }

    private fun setPill(color: Int) {
        if (color != pillColor) {
            pillColor = color
            tvStatus.background = rounded(withAlpha(color, 40), 20)
        }
    }

    private fun applyHeroBackground() {
        val bg1: Int
        val bg2: Int
        val stroke: Int
        if (alarmActive) {
            val t = if (!flashEnabled) 0.42f else if (flashPhase) 0.58f else 0.14f
            bg1 = mix(pal.bad, pal.card, t)
            bg2 = bg1
            stroke = pal.bad
        } else {
            bg1 = mix(heroColor, pal.card, 0.13f)
            bg2 = pal.card
            stroke = mix(heroColor, pal.line, 0.42f)
        }
        heroCard.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(bg1, bg2)).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), stroke)
        }
        panel.alarm = alarmActive
        panel.flashPhase = flashPhase
        panel.flashEnabled = flashEnabled
        panel.color = heroColor
        panel.invalidate()
    }

    private fun setAlarm(active: Boolean) {
        if (active == alarmActive) return
        alarmActive = active
        flashPhase = true
        main.removeCallbacks(flashRunnable)
        applyHeroBackground()
        if (active && flashEnabled) main.postDelayed(flashRunnable, 300)
    }

    private fun applyStatus(s: Status, running: Boolean) {
        tvStatus.text = s.title
        tvStatus.setTextColor(s.color)
        setPill(s.color)
        tvTip.text = s.tip
        if (s.adj != null) {
            adjBox.visibility = View.VISIBLE
            tvAdj.text = s.adj
            tvAdj.setTextColor(s.color)
            tvAdjLabel.text = s.adjLabel ?: ""
        } else {
            adjBox.visibility = View.GONE
        }
        if (s.color != heroColor) {
            heroColor = s.color
            applyHeroBackground()
        }
        setAlarm(running && s.color == pal.bad)
        panel.statusText = s.title
        panel.adjText = s.adj
        panel.adjLabel = s.adjLabel ?: ""
        panel.kind = s.kind
        panel.color = s.color
    }

    private fun render(now: Long) {
        tvRms.text = fmt(rmsDisp)
        tvPeakHold.text = fmt(peakHold)
        tvPeakMax.text = fmt(peakMax)
        tvClips.text = clips.toString()
        tvLR.text = fmt(lastPkL) + " / " + fmt(lastPkR)
        meter.rms = rmsDisp
        meter.peak = peakHold
        meter.invalidate()
        applyStatus(computeStatus(now), true)
        panel.numberText = fmt(rmsDisp)
        panel.rms = rmsDisp
        panel.peak = peakHold
        panel.invalidate()
    }

    private fun resetPeaks() {
        peakMax = -120f
        peakHold = -120f
        clips = 0
        lastClipT = -100000L
        lastPkL = -120f
        lastPkR = -120f
        history.clear()
        tvPeakMax.text = "--"
        tvPeakHold.text = "--"
        tvClips.text = "0"
        tvLR.text = "-- / --"
    }

    private fun updateChip() {
        val (t, c) = when {
            bannerMode != BANNER_NONE -> Pair("Atenção", pal.bad)
            worker != null -> Pair("Medindo", pal.ok)
            userPaused -> Pair("Pausado", pal.muted)
            else -> Pair("Parado", pal.muted)
        }
        tvChip.text = "●  $t"
        tvChip.setTextColor(c)
        tvChip.background = rounded(withAlpha(c, 38), 20)
    }

    private fun updateUi() {
        val running = worker != null
        btnToggle.set(if (running) R.drawable.ic_pause else R.drawable.ic_play,
            if (running) "Pausar" else "Iniciar")
        if (!running) {
            rmsDisp = -120f
            peakHold = -120f
            tvRms.text = "--"
            tvPeakHold.text = "--"
            val title: String
            val tip: String
            when {
                bannerMode == BANNER_PERMISSION -> {
                    title = "Sem permissão"
                    tip = "Permita o uso do microfone para começar."
                }
                userPaused -> {
                    title = "Pausado"
                    tip = "Toque em Iniciar para voltar a medir."
                }
                else -> {
                    title = "Parado"
                    tip = "Toque em Iniciar para medir o microfone."
                }
            }
            applyStatus(Status(title, tip, pal.muted, null, null), false)
            meter.rms = -120f
            meter.peak = -120f
            meter.invalidate()
            panel.numberText = "--"
            panel.rms = -120f
            panel.peak = -120f
            panel.invalidate()
        }
        updateChip()
    }

    // ------------------------------------------------------------------ avisos
    private fun showBanner(mode: Int, msg: String? = null) {
        bannerMode = mode
        tvBanner.text = msg ?: when (mode) {
            BANNER_PERMISSION -> "O app precisa da permissão do microfone para medir o som."
            BANNER_SILENT ->
                "O microfone não está enviando sinal. Ele pode estar mudo, em uso por outro app (chamada, gravador) ou bloqueado nas configurações de privacidade."
            else -> "Ocorreu um erro no microfone."
        }
        if (mode == BANNER_PERMISSION) {
            btnBanner.text = if (!askedPermission || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
                "Permitir microfone" else "Abrir configurações"
            btnBanner.visibility = View.VISIBLE
        } else {
            btnBanner.visibility = View.GONE
        }
        banner.visibility = View.VISIBLE
        updateChip()
    }

    private fun hideBanner() {
        bannerMode = BANNER_NONE
        banner.visibility = View.GONE
        updateChip()
    }

    // ---------------------------------------------------------------------- UI
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int, radius: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != 0) setStroke(dp(1), stroke)
        }

    private fun label(t: String, sp: Float, color: Int, style: String = "sans-serif"): TextView =
        TextView(this).apply {
            text = t
            textSize = sp
            setTextColor(color)
            typeface = Typeface.create(style, Typeface.NORMAL)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = rounded(pal.card, 24, pal.line)
    }

    private fun outlinedButton(t: String): Button = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        setTextColor(pal.ink)
        val shape = rounded(pal.card, 14, pal.line)
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(70, 128, 128, 128)), shape, null)
    }

    private fun lp(w: Int, h: Int, top: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

    private fun statTile(caption: String): Pair<LinearLayout, TextView> {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(pal.tile, 16)
        }
        val value = label("--", 20f, pal.ink, "sans-serif-medium")
        tile.addView(value)
        tile.addView(label(caption, 11f, pal.muted))
        return Pair(tile, value)
    }

    private fun segmented(options: List<String>, initial: Int, onChange: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(pal.tile, 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val items = ArrayList<TextView>()
        fun paintAll(sel: Int) {
            items.forEachIndexed { i, tv ->
                tv.setTextColor(if (i == sel) pal.btnInk else pal.ink)
                tv.background = if (i == sel) rounded(pal.btn, 11) else null
            }
        }
        options.forEachIndexed { i, name ->
            val tv = label(name, 13f, pal.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(10), dp(6), dp(10))
                isClickable = true
                setOnClickListener {
                    paintAll(i)
                    onChange(i)
                }
            }
            items.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paintAll(initial)
        return row
    }

    private fun switchRow(t: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = t
            textSize = 14f
            setTextColor(pal.ink)
            isChecked = checked
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, b -> onChange(b) }
        }

    private fun stepRow(n: Int, t: String): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val badge = label(n.toString(), 13f, pal.btnInk, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = rounded(pal.btn, 14)
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(28), dp(28)))
        row.addView(label(t, 14f, pal.ink).apply { setPadding(dp(12), dp(3), 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun updateCalText() {
        tvCal.text = String.format("%+.1f dB", calDb).replace('-', '−')
    }

    private fun setHelpOpen(open: Boolean) {
        helpBody.visibility = if (open) View.VISIBLE else View.GONE
        tvHelpArrow.text = if (open) "▴" else "▾"
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        fullUi = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
        }
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))

        // cabeçalho: logo + título + chip de estado
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(LogoView(this, pal), LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titles.addView(label("Medidor de som", 22f, pal.ink, "sans-serif-medium"))
        tvSource = label("Fonte: aguardando", 12f, pal.muted)
        titles.addView(tvSource)
        header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        tvChip = label("", 12f, pal.muted, "sans-serif-medium").apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        header.addView(tvChip)
        col.addView(header, lp(MATCH, WRAP))

        // aviso (permissão, silêncio, erro)
        banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(withAlpha(pal.bad, 28), 18, pal.bad)
            visibility = View.GONE
        }
        tvBanner = label("", 14f, pal.ink)
        btnBanner = outlinedButton("Permitir microfone").apply {
            setOnClickListener {
                if (!hasPermission()) {
                    if (!askedPermission || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                        requestMic()
                    } else {
                        openAppSettings()
                    }
                }
            }
        }
        banner.addView(tvBanner)
        banner.addView(btnBanner, lp(MATCH, dp(46), 10))
        col.addView(banner, lp(MATCH, WRAP, 14))

        // painel principal: muda de cor conforme o nível
        heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        val numberRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        tvRms = label("--", 68f, pal.ink, "sans-serif-light")
        val unit = label("dBFS", 16f, pal.muted).apply { setPadding(dp(8), 0, 0, dp(14)) }
        numberRow.addView(tvRms)
        numberRow.addView(unit)
        heroCard.addView(numberRow)
        heroCard.addView(label("Nível médio (RMS)", 13f, pal.muted))

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvStatus = label("", 17f, pal.ink, "sans-serif-medium").apply {
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        statusRow.addView(tvStatus)
        statusRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        adjBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            visibility = View.GONE
        }
        tvAdj = label("", 28f, pal.ink, "sans-serif-medium")
        tvAdjLabel = label("", 12f, pal.muted).apply { gravity = Gravity.END }
        adjBox.addView(tvAdj)
        adjBox.addView(tvAdjLabel)
        statusRow.addView(adjBox)
        heroCard.addView(statusRow, lp(MATCH, WRAP, 14))

        tvTip = label("", 15f, pal.muted).apply { minLines = 2 }
        heroCard.addView(tvTip, lp(MATCH, WRAP, 8))
        meter = MeterView(this, pal)
        heroCard.addView(meter, lp(MATCH, dp(64), 12))

        val zones = SpannableStringBuilder()
        fun zoneItem(color: Int, name: String) {
            val start = zones.length
            zones.append("■ ")
            zones.setSpan(ForegroundColorSpan(color), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            zones.append(name)
        }
        zoneItem(pal.low, "Baixo   ")
        zoneItem(pal.ok, "Ideal (−18 a −6)   ")
        zoneItem(pal.warn, "Alto   ")
        zoneItem(pal.bad, "Estouro")
        heroCard.addView(TextView(this).apply {
            text = zones
            textSize = 12f
            setTextColor(pal.muted)
        }, lp(MATCH, WRAP, 4))
        col.addView(heroCard, lp(MATCH, WRAP, 16))

        // estatísticas
        val s1 = statTile("Pico recente (dBFS)")
        val s2 = statTile("Pico máximo (dBFS)")
        val s3 = statTile("Estouros")
        val s4 = statTile("Pico E / D (dBFS)")
        tvPeakHold = s1.second
        tvPeakMax = s2.second
        tvClips = s3.second
        tvLR = s4.second
        tvClips.text = "0"
        tvLR.text = "-- / --"
        val statsRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        statsRow1.addView(s1.first, lp(0, WRAP, 0, 1f))
        statsRow1.addView(s2.first, lp(0, WRAP, 0, 1f).apply { leftMargin = dp(8) })
        val statsRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        statsRow2.addView(s3.first, lp(0, WRAP, 0, 1f))
        statsRow2.addView(s4.first, lp(0, WRAP, 0, 1f).apply { leftMargin = dp(8) })
        col.addView(statsRow1, lp(MATCH, WRAP, 12))
        col.addView(statsRow2, lp(MATCH, WRAP, 8))

        // gráfico
        val cardHist = card()
        cardHist.addView(label("Últimos 30 segundos", 15f, pal.ink, "sans-serif-medium"))
        history = HistoryView(this, pal)
        cardHist.addView(history, lp(MATCH, dp(150), 10))
        cardHist.addView(label("Faixa verde: pico ideal da voz (−18 a −6 dBFS).", 12f, pal.muted), lp(MATCH, WRAP, 8))
        col.addView(cardHist, lp(MATCH, WRAP, 12))

        // seleção de microfone
        val micTile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(Color.argb(70, 128, 128, 128)),
                rounded(pal.card, 20, pal.line), null)
            setOnClickListener { chooseMic() }
        }
        val micIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(pal.ink)
        }
        micTile.addView(micIcon, LinearLayout.LayoutParams(dp(24), dp(24)))
        val micTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        micTexts.addView(label("Entrada de áudio", 11f, pal.muted))
        tvMicName = label("Automático", 15f, pal.ink, "sans-serif-medium").apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        micTexts.addView(tvMicName)
        micTile.addView(micTexts, LinearLayout.LayoutParams(0, WRAP, 1f))
        micTile.addView(label("›", 26f, pal.muted))
        col.addView(micTile, lp(MATCH, WRAP, 12))

        // ajustes de medição
        val cardSet = card()
        cardSet.addView(label("Ajustes de medição", 15f, pal.ink, "sans-serif-medium"))
        cardSet.addView(label("Canal medido", 12f, pal.muted), lp(MATCH, WRAP, 12))
        cardSet.addView(segmented(listOf("Automático", "Esquerdo", "Direito"), chanMode) {
            chanMode = it
            prefs.edit().putInt("chan", it).apply()
        }, lp(MATCH, WRAP, 4))
        cardSet.addView(label("Velocidade do medidor", 12f, pal.muted), lp(MATCH, WRAP, 12))
        cardSet.addView(segmented(listOf("Rápido", "Médio", "Lento"), speedIdx) {
            speedIdx = it
            prefs.edit().putInt("speed", it).apply()
        }, lp(MATCH, WRAP, 4))
        cardSet.addView(label("Calibração (soma um valor fixo à leitura)", 12f, pal.muted), lp(MATCH, WRAP, 12))

        tvCal = label("", 16f, pal.ink, "sans-serif-medium").apply { gravity = Gravity.CENTER }
        fun stepBtn(t: String, delta: Float): TextView =
            label(t, 20f, pal.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = rounded(pal.tile, 12)
                isClickable = true
                setOnClickListener {
                    calDb = (((calDb + delta) * 2f).roundToInt() / 2f).coerceIn(-30f, 30f)
                    prefs.edit().putFloat("cal", calDb).apply()
                    updateCalText()
                }
            }
        val calRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        calRow.addView(stepBtn("−", -0.5f), LinearLayout.LayoutParams(dp(56), dp(44)))
        calRow.addView(tvCal, LinearLayout.LayoutParams(0, WRAP, 1f))
        calRow.addView(stepBtn("+", 0.5f), LinearLayout.LayoutParams(dp(56), dp(44)))
        cardSet.addView(calRow, lp(MATCH, WRAP, 4))
        updateCalText()

        cardSet.addView(switchRow("Piscar a tela ao estourar (sem som)", flashEnabled) {
            flashEnabled = it
            prefs.edit().putBoolean("flash", it).apply()
            main.removeCallbacks(flashRunnable)
            if (alarmActive && it) main.postDelayed(flashRunnable, 300)
            applyHeroBackground()
        }, lp(MATCH, WRAP, 10))
        col.addView(cardSet, lp(MATCH, WRAP, 12))

        // ajuda: como ligar e usar
        val cardHelp = card()
        val helpHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        helpHeader.addView(label("Como ligar e usar", 15f, pal.ink, "sans-serif-medium"),
            LinearLayout.LayoutParams(0, WRAP, 1f))
        tvHelpArrow = label("▾", 16f, pal.muted)
        helpHeader.addView(tvHelpArrow)
        cardHelp.addView(helpHeader)
        helpBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        helpBody.addView(stepRow(1,
            "Ligue a mesa ao celular: saída TAPE OUT (RCA) com uma interface USB no conector USB-C, ou um cabo de linha com atenuador para o P2. Comece com os faders do MAIN MIX baixos."),
            lp(MATCH, WRAP, 12))
        helpBody.addView(stepRow(2,
            "Escolha a entrada de áudio (Microfone USB, se usar interface) e toque em Iniciar. Permita o microfone."),
            lp(MATCH, WRAP, 10))
        helpBody.addView(stepRow(3,
            "Mande som por um canal só, com o PAN no centro, e suba o GAIN aos poucos até a barra chegar à zona verde."),
            lp(MATCH, WRAP, 10))
        helpBody.addView(stepRow(4,
            "Siga o ajuste sugerido: o número grande mostra quantos dB subir ou descer. Use a Tela cheia para ver o nível de longe, na vertical ou na horizontal."),
            lp(MATCH, WRAP, 10))
        helpBody.addView(label(
            "Nunca ligue a saída PHONES nem entradas com +48 V ligado ao celular. Se a barra encostar no máximo com tudo baixo, o cabo não atenua o suficiente: pare e use uma interface USB.",
            13f, pal.ink).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(withAlpha(pal.warn, 40), 12, withAlpha(pal.warn, 120))
        }, lp(MATCH, WRAP, 14))
        cardHelp.addView(helpBody)
        helpHeader.setOnClickListener { setHelpOpen(helpBody.visibility != View.VISIBLE) }
        setHelpOpen(!prefs.getBoolean("helpSeen", false))
        col.addView(cardHelp, lp(MATCH, WRAP, 12))

        col.addView(label(
            "dBFS mostra quanto do limite digital está em uso (0 é o máximo). Não é dB SPL. Nada é gravado nem enviado.",
            12f, pal.muted), lp(MATCH, WRAP, 14))

        // barra inferior com os controles principais
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(pal.card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        btnToggle = IconButton(this, pal, true).apply {
            set(R.drawable.ic_play, "Iniciar")
            setOnClickListener {
                if (worker != null) {
                    userPaused = true
                    stopCapture()
                    updateUi()
                } else {
                    userPaused = false
                    deadRetries = 0
                    if (bannerMode != BANNER_PERMISSION) hideBanner()
                    tryStart()
                }
            }
        }
        val btnPanel = IconButton(this, pal, false).apply {
            set(R.drawable.ic_fullscreen, "Tela cheia")
            setOnClickListener { enterPanel() }
        }
        val btnReset = IconButton(this, pal, false).apply {
            set(R.drawable.ic_reset, "Zerar")
            setOnClickListener { resetPeaks() }
        }
        bar.addView(btnToggle, lp(0, dp(56), 0, 1.7f))
        bar.addView(btnPanel, lp(0, dp(56), 0, 1.7f).apply { leftMargin = dp(8) })
        bar.addView(btnReset, lp(0, dp(56), 0, 1.1f).apply { leftMargin = dp(8) })

        fullUi.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        fullUi.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        panel = PanelView(this, pal).apply { visibility = View.GONE }
        btnClose = TextView(this).apply {
            text = "✕"
            textSize = 20f
            setTextColor(pal.ink)
            gravity = Gravity.CENTER
            background = rounded(withAlpha(pal.ink, 40), 22)
            contentDescription = "Sair da tela cheia"
            isClickable = true
            visibility = View.GONE
            setOnClickListener { exitPanel() }
        }
        root.addView(fullUi, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(btnClose, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(12), dp(12), 0)
        })
        setContentView(root)

        heroColor = pal.muted
        applyHeroBackground()
    }
}
