package com.julao.smanga

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatButton

/**
 * Pastel 极光渐变主按钮：圆角 + 水波纹 + 按压缩放，呼应 Liquid Glass 主题。
 */
class GradientButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.buttonStyle
) : AppCompatButton(context, attrs, defStyleAttr) {

    init {
        isAllCaps = false
        gravity = Gravity.CENTER
        includeFontPadding = false
        stateListAnimator = null
        elevation = 3f * resources.displayMetrics.density
        minHeight = (48f * resources.displayMetrics.density).toInt()
        background = buildBackground()
    }

    private fun buildBackground(): RippleDrawable {
        val density = resources.displayMetrics.density
        val radius = 18f * density
        val colors = intArrayOf(
            Color.parseColor("#FFB7D5"),
            Color.parseColor("#B9A7FF"),
            Color.parseColor("#8FDCFF")
        )
        val content = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            cornerRadius = radius
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(64, 255, 255, 255)), content, mask)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.55f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                animate().scaleX(0.97f).scaleY(0.97f).setDuration(110L).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
        }
        return super.onTouchEvent(event)
    }
}
