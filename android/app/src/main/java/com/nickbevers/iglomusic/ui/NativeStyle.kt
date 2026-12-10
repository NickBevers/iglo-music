package com.nickbevers.iglomusic.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ContextThemeWrapper
import android.widget.Button
import android.widget.TextView
import com.nickbevers.iglomusic.R

class NativeStyle(val dark: Boolean) {
    // Tokens from the redesign. Every text pair here meets 4.5:1 and every
    // control edge or status dot meets 3:1 on the surfaces it sits on.
    val background = if (dark) Color.rgb(0x0E, 0x15, 0x14) else Color.rgb(0xF6, 0xF8, 0xF7)
    val foreground = if (dark) Color.rgb(0xEE, 0xF4, 0xF1) else Color.rgb(0x10, 0x17, 0x16)
    val muted = if (dark) Color.rgb(0xA5, 0xB5, 0xAF) else Color.rgb(0x43, 0x52, 0x4D)
    val accent = if (dark) Color.rgb(0x9B, 0xE0, 0xBF) else Color.rgb(0x1F, 0x6B, 0x4E)
    val surfaceLow = if (dark) Color.rgb(0x13, 0x1C, 0x1B) else Color.rgb(0xEE, 0xF5, 0xF3)
    val surface = if (dark) Color.rgb(0x17, 0x21, 0x20) else Color.rgb(0xE8, 0xEF, 0xED)
    val danger = if (dark) Color.rgb(0xFF, 0xB4, 0xAB) else Color.rgb(0xBA, 0x1A, 0x1A)
    val outline = if (dark) Color.rgb(0x7A, 0x8A, 0x84) else Color.rgb(0x6E, 0x7D, 0x78)

    // Dialog cards, and the track of a segmented control on them.
    val dialog = if (dark) Color.rgb(0x20, 0x2D, 0x2B) else Color.WHITE
    val track = if (dark) Color.rgb(0x13, 0x1C, 0x1B) else Color.rgb(0xE8, 0xEF, 0xED)

    // The ember accent. In light it is deeper, so it reaches 3:1 on pale
    // surfaces. The phone page uses the same value.
    val ember = if (dark) Color.rgb(0xE0, 0x6D, 0x3B) else Color.rgb(0xC4, 0x54, 0x1F)

    // The Iglo mark sits on a dark tile in light, and on a surface tile in dark.
    val markTile = if (dark) surface else Color.rgb(0x10, 0x17, 0x16)
    val mark = Color.rgb(0x9B, 0xE0, 0xBF)

    companion object {
        fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    }

    fun themed(context: Context): Context =
        ContextThemeWrapper(context, if (dark) R.style.AppTheme else R.style.AppThemeLight)

    fun rounded(context: Context, color: Int, radius: Int, focused: Boolean = false) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = context.dp(radius).toFloat()
            setStroke(context.dp(if (focused) 2 else 1), if (focused) accent else outline)
        }

    fun text(context: Context, content: CharSequence, size: Float = 16f): TextView =
        TextView(context).apply {
            text = content
            textSize = size
            setTextColor(this@NativeStyle.foreground)
        }

    fun heading(context: Context, content: CharSequence): TextView = text(context, content, 30f).apply {
        setTypeface(typeface, Typeface.BOLD)
        accessibilityHeadingIfSupported()
    }

    private fun View.accessibilityHeadingIfSupported() {
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    // A tonal pill: surface fill, text in the foreground colour.
    fun button(context: Context, label: CharSequence, action: () -> Unit): Button = Button(themed(context)).apply {
        text = label
        isAllCaps = false
        minHeight = with(context) { dp(48) }
        minWidth = with(context) { dp(88) }
        setPadding(context.dp(24), 0, context.dp(24), 0)
        stateListAnimator = null
        background = pill(context, surface)
        setTextColor(this@NativeStyle.foreground)
        setOnClickListener { action() }
    }

    // The main action of a screen: a primary pill with background-coloured text.
    fun filledButton(context: Context, label: CharSequence, action: () -> Unit): Button =
        button(context, label, action).apply {
            background = pill(context, accent)
            setTextColor(this@NativeStyle.background)
        }

    // A fully rounded fill with a ripple, and a 2dp ring in the background
    // colour plus an outer accent ring when focused, so focus shows on any fill.
    private fun pill(context: Context, fill: Int): RippleDrawable {
        val radius = context.dp(28).toFloat()
        fun shape(stroke: Int?) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            if (stroke != null) setStroke(context.dp(3), stroke)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(foreground))
            addState(intArrayOf(), shape(null))
        }
        val ripple = if (dark) Color.argb(0x33, 0xFF, 0xFF, 0xFF) else Color.argb(0x1F, 0x10, 0x17, 0x16)
        return RippleDrawable(ColorStateList.valueOf(ripple), states, shape(null))
    }
}
