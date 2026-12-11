package com.nickbevers.iglomusic.remote.playermenu

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupWindow
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp

@SuppressLint("ViewConstructor")
class PlayerMenu(
    context: Context,
    private val style: NativeStyle,
    address: String,
    settings: () -> Unit,
    changePlayer: () -> Unit,
    help: () -> Unit,
    logout: (() -> Unit)?
) : Button(style.themed(context)) {
    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(8))
        if (Build.VERSION.SDK_INT >= 28) accessibilityPaneTitle = context.getString(R.string.player_menu_action)
        addView(style.text(context, context.getString(R.string.player_menu_address), 13f).apply {
            setTextColor(style.muted)
            setPadding(context.dp(12), 0, context.dp(12), context.dp(4))
        })
        addView(style.text(context, address, 15f).apply {
            textDirection = TEXT_DIRECTION_LTR
            setPadding(context.dp(12), 0, context.dp(12), context.dp(12))
            setTypeface(typeface, Typeface.BOLD)
        })
        addView(View(context).apply {
            setBackgroundColor(style.outline)
            alpha = .35f
        }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)).apply {
            marginStart = context.dp(10)
            marginEnd = context.dp(10)
            bottomMargin = context.dp(4)
        })
    }

    private val popup = PopupWindow(card, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, true).apply {
        setBackgroundDrawable(style.rounded(context, style.surface, 18))
        isOutsideTouchable = true
        elevation = context.dp(12).toFloat()
        animationStyle = R.style.PlayerMenuAnimation
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        setOnDismissListener { isSelected = false }
    }

    init {
        val first = addAction(R.string.settings_action, R.drawable.ic_menu_settings, settings)
        addAction(R.string.change_action, R.drawable.ic_menu_player, changePlayer)
        addAction(R.string.help_action, R.drawable.ic_menu_help, help)
        logout?.let { addAction(R.string.logout_action, R.drawable.ic_menu_logout, it, style.danger) }

        contentDescription = context.getString(R.string.player_menu_action)
        stateListAnimator = null
        background = interactiveBackground(style.surface, 24)
        setPadding(context.dp(12), 0, context.dp(12), 0)
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_menu_avatar, 0, 0, 0)
        compoundDrawableTintList = ColorStateList.valueOf(style.accent)
        setOnClickListener {
            if (popup.isShowing) {
                popup.dismiss()
            } else {
                popup.width = (rootView.width - context.dp(40)).coerceIn(1, context.dp(312))
                popup.showAsDropDown(this, 0, context.dp(6), Gravity.END)
                isSelected = true
                if (!isInTouchMode) first.requestFocus()
            }
        }
    }

    override fun onDetachedFromWindow() {
        popup.dismiss()
        super.onDetachedFromWindow()
    }

    private fun addAction(label: Int, icon: Int, action: () -> Unit, tint: Int = style.accent): Button =
        style.button(context, context.getString(label)) {
            popup.dismiss()
            action()
        }.apply {
            stateListAnimator = null
            textSize = 14f
            setTextColor(if (tint == style.danger) style.danger else style.foreground)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(tint)
            compoundDrawablePadding = context.dp(12)
            background = interactiveBackground(Color.TRANSPARENT, 12)
            card.addView(this, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

    private fun interactiveBackground(color: Int, radius: Int): RippleDrawable {
        fun shape(fill: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = context.dp(radius).toFloat()
        }
        val fill = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), style.rounded(context, style.surface, radius, focused = true))
            addState(intArrayOf(android.R.attr.state_selected), style.rounded(context, style.surface, radius))
            addState(intArrayOf(), shape(color))
        }
        val ripple = ColorStateList.valueOf((style.accent and 0x00ffffff) or 0x26000000)
        return RippleDrawable(ripple, fill, shape(Color.WHITE))
    }
}
