package com.nickbevers.iglomusic.remote.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.remote.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp

/**
 * Settings with a segmented theme control. A choice applies at once, and the
 * open dialog restyles itself in the new theme.
 */
fun showPlayerSettings(
    context: Context,
    style: () -> NativeStyle,
    current: Appearance,
    select: (Appearance) -> Unit,
) {
    var chosen = current
    lateinit var dialog: IgloDialog
    dialog = IgloDialog(context, context.getString(R.string.settings_title)) { palette ->
        add(palette.text(context, context.getString(R.string.theme_label), 14f).apply {
            setTextColor(palette.muted)
            setTypeface(typeface, Typeface.BOLD)
        }, 16)
        val group = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
            contentDescription = context.getString(R.string.theme_label)
            val pad = context.dp(4)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(palette.track)
                cornerRadius = context.dp(28).toFloat()
            }
        }
        for (theme in Appearance.entries) {
            group.addView(segment(context, palette, theme), RadioGroup.LayoutParams(0, context.dp(48), 1f))
        }
        group.check(chosen.ordinal + 1)
        group.setOnCheckedChangeListener { _, id ->
            val theme = Appearance.entries.getOrNull(id - 1) ?: return@setOnCheckedChangeListener
            if (theme == chosen) return@setOnCheckedChangeListener
            chosen = theme
            select(theme)
            // Rebuild after this callback, in the new palette, and keep focus
            // on the chosen segment for keyboard and TalkBack users.
            group.post {
                dialog.render(style())
                dialog.find(theme.ordinal + 1)?.requestFocus()
            }
        }
        add(group, 8)
        actions(palette.filledButton(context, context.getString(R.string.help_done)) { dismiss() })
    }
    dialog.show(style())
}

private fun segment(context: Context, palette: NativeStyle, theme: Appearance): RadioButton =
    RadioButton(context).apply {
        id = theme.ordinal + 1
        text = context.getString(theme.shortLabel)
        contentDescription = context.getString(theme.label)
        buttonDrawable = null
        gravity = Gravity.CENTER
        textSize = 15f
        isFocusable = true
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(palette.background, palette.muted),
        ))
        fun pill(fill: Int, ring: Int?) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = context.dp(24).toFloat()
            if (ring != null) setStroke(context.dp(2), ring)
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked, android.R.attr.state_focused), pill(palette.accent, palette.foreground))
            addState(intArrayOf(android.R.attr.state_checked), pill(palette.accent, null))
            addState(intArrayOf(android.R.attr.state_focused), pill(palette.track, palette.accent))
            addState(intArrayOf(), pill(android.graphics.Color.TRANSPARENT, null))
        }
        layoutParams = LinearLayout.LayoutParams(0, context.dp(48), 1f)
    }
