package com.julao.smanga

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Pastel 极光背景：柔和的粉/紫/蓝径向光斑缓慢漂浮，作为 Liquid Glass 设置卡片的背景。
 * 轻量 Canvas 绘制（仅 4 个光斑 + 缓存 RadialGradient），低电量开销。
 */
class AuroraBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaders = arrayOfNulls<RadialGradient>(4)
    private val radii = FloatArray(4)
    private var phase = 0f
    private var dark = false
    private var animator: ValueAnimator? = null

    private val baseX = floatArrayOf(0.10f, 0.92f, 0.50f, 0.88f)
    private val baseY = floatArrayOf(0.08f, 0.22f, 0.96f, 0.82f)
    private val driftX = floatArrayOf(0.05f, 0.04f, 0.06f, 0.04f)
    private val driftY = floatArrayOf(0.04f, 0.06f, 0.04f, 0.05f)
    private val radiusFactor = floatArrayOf(0.66f, 0.58f, 0.70f, 0.46f)
    private val phaseOffset = floatArrayOf(0f, 1.7f, 3.1f, 4.6f)

    init {
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun updateNightMode(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        rebuildShaders(width.toFloat(), height.toFloat())
        invalidate()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            if (animator == null) startAnimation() else animator?.resume()
        } else {
            animator?.pause()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun startAnimation() {
        if (animator != null || isInEditMode) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 20000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w.toFloat(), h.toFloat())
    }

    private fun rebuildShaders(w: Float, h: Float) {
        val maxDim = max(w, h)
        if (maxDim <= 0f) return
        val centers = if (dark) {
            intArrayOf(
                Color.argb(96, 255, 183, 213),
                Color.argb(110, 185, 167, 255),
                Color.argb(100, 143, 220, 255),
                Color.argb(70, 255, 214, 170)
            )
        } else {
            intArrayOf(
                Color.argb(184, 255, 183, 213),
                Color.argb(178, 185, 167, 255),
                Color.argb(188, 143, 220, 255),
                Color.argb(130, 255, 220, 184)
            )
        }
        for (i in 0 until 4) {
            val radius = max(1f, radiusFactor[i] * maxDim)
            radii[i] = radius
            val r = Color.red(centers[i])
            val g = Color.green(centers[i])
            val b = Color.blue(centers[i])
            val a = Color.alpha(centers[i])
            val colors = intArrayOf(
                Color.argb(a, r, g, b),
                Color.argb((a * 0.42f).toInt(), r, g, b),
                Color.argb(0, r, g, b)
            )
            shaders[i] = RadialGradient(
                0f, 0f, radius,
                colors, floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(if (dark) Color.parseColor("#171827") else Color.parseColor("#F6F5FC"))
        for (i in 0 until 4) {
            val shader = shaders[i] ?: continue
            val angle = phase + phaseOffset[i]
            val cx = (baseX[i] + sin(angle) * driftX[i]) * w
            val cy = (baseY[i] + cos(angle * 0.9f) * driftY[i]) * h
            canvas.save()
            canvas.translate(cx, cy)
            paint.shader = shader
            canvas.drawCircle(0f, 0f, radii[i], paint)
            canvas.restore()
        }
        paint.shader = null
    }
}
