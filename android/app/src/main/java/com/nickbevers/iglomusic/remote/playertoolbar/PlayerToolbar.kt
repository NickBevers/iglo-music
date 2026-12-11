package com.nickbevers.iglomusic.remote.playertoolbar

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp

/**
 * The native header: the Iglo mark or a back chevron, the connection status
 * and the player menu. The chevron shows while the page is on Now Playing.
 */
@SuppressLint("ViewConstructor")
class PlayerToolbar(
    context: Context,
    private val style: NativeStyle,
    private val menu: View,
    private val host: String,
    backToLibrary: () -> Unit
) : FrameLayout(context) {
    private var nowPlaying = false

    private val mark = ImageView(context).apply {
        setImageResource(R.drawable.ic_iglo_mark)
        imageTintList = ColorStateList.valueOf(style.mark)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = context.getString(R.string.app_name)
        background = GradientDrawable().apply {
            setColor(style.markTile)
            cornerRadius = context.dp(16).toFloat()
        }
    }

    private val chevron = ImageButton(context).apply {
        setImageResource(R.drawable.ic_back_library)
        imageTintList = ColorStateList.valueOf(style.foreground)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = context.getString(R.string.back_to_library)
        background = roundButton()
        stateListAnimator = null
        visibility = GONE
        isFocusable = false
        setOnClickListener { backToLibrary() }
    }

    private val dot = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val status = TextView(context).apply {
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    init {
        setPaddingRelative(context.dp(20), context.dp(8), context.dp(20), context.dp(8))

        // The slot is 48dp to keep the touch target. The visible tile is 40dp,
        // so the slot moves 4dp into the padding to line it up with the page.
        val lead = FrameLayout(context).apply {
            addView(mark, LayoutParams(context.dp(40), context.dp(40), Gravity.CENTER))
            addView(chevron, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        addView(lead, LayoutParams(context.dp(48), context.dp(48), Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = -context.dp(4)
        })

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(28)
            setPaddingRelative(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
            background = GradientDrawable().apply {
                setColor(style.surfaceLow)
                // Larger than half the height, so the ends stay round at any font scale.
                cornerRadius = context.dp(999).toFloat()
            }
            addView(dot, LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply {
                marginEnd = context.dp(6)
            })
            addView(status, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        addView(pill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            marginStart = context.dp(52)
            marginEnd = context.dp(52)
        })
        addView(menu, LayoutParams(context.dp(48), context.dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
    }

    fun showStatus(label: Int) {
        val text = if (label == R.string.player_sign_in_needed) context.getString(label)
            else context.getString(R.string.player_status_host, context.getString(label), host)
        if (status.text.toString() != text) status.text = text
        val (dotColor, textColor) = when (label) {
            R.string.player_connected, R.string.player_available -> style.accent to style.accent
            R.string.player_reconnecting, R.string.player_sign_in_needed -> style.ember to style.muted
            R.string.player_disconnected -> style.danger to style.muted
            else -> style.outline to style.muted
        }
        status.setTextColor(textColor)
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
    }

    /** Swaps the mark for the back chevron while the page shows Now Playing. */
    fun showNowPlaying(show: Boolean, animate: Boolean) {
        if (nowPlaying == show) return
        nowPlaying = show
        val incoming = if (show) chevron else mark
        val outgoing = if (show) mark else chevron
        val hadFocus = chevron.hasFocus()
        chevron.isFocusable = show
        chevron.isClickable = show
        incoming.animate().cancel()
        outgoing.animate().cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            outgoing.visibility = GONE
            settle(outgoing)
            incoming.visibility = VISIBLE
            settle(incoming)
        } else {
            incoming.alpha = 0f
            incoming.scaleX = .8f
            incoming.scaleY = .8f
            incoming.visibility = VISIBLE
            incoming.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160)
                .setInterpolator(DecelerateInterpolator()).start()
            outgoing.animate().alpha(0f).scaleX(.8f).scaleY(.8f).setDuration(120)
                .withEndAction {
                    outgoing.visibility = GONE
                    settle(outgoing)
                }.start()
        }
        // Keep keyboard focus in the header when the focused chevron goes away.
        if (hadFocus && !show) menu.requestFocus()
    }

    private fun settle(view: View) {
        view.alpha = 1f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    // A 40dp round button inside the 48dp slot. Focus draws a 2dp primary ring.
    private fun roundButton(): RippleDrawable {
        val inset = context.dp(4)
        fun circle(fill: Int, ring: Boolean = false) = InsetDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (ring) setStroke(context.dp(2), style.accent)
        }, inset)
        val fill = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), circle(style.surface, ring = true))
            addState(intArrayOf(), circle(style.surface))
        }
        val ripple = ColorStateList.valueOf((style.accent and 0x00ffffff) or 0x26000000)
        return RippleDrawable(ripple, fill, circle(Color.WHITE))
    }
}
