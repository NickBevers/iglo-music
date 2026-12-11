package com.nickbevers.iglomusic.remote.dialog

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp
import kotlin.math.min

/**
 * A dialog in the app's own style, in place of the platform AlertDialog.
 * The content is built by [content] and built again by [render], so a theme
 * change can restyle an open dialog.
 */
class IgloDialog(
    private val context: Context,
    private val title: CharSequence,
    private val content: IgloDialog.(NativeStyle) -> Unit,
) {
    private val dialog = Dialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        // TalkBack announces the window title when the dialog opens.
        setTitle(title)
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val card = ScrollView(context).apply {
        isFillViewport = true
        addView(body, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    init {
        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.45f)
        }
    }

    fun show(style: NativeStyle) {
        render(style)
        dialog.show()
        val metrics = context.resources.displayMetrics
        val width = min(metrics.widthPixels - context.dp(48), context.dp(400))
        dialog.window?.setLayout(width, LayoutParams.WRAP_CONTENT)
    }

    fun dismiss() = dialog.dismiss()

    fun find(id: Int): View? = body.findViewById(id)

    fun render(style: NativeStyle) {
        body.removeAllViews()
        card.background = GradientDrawable().apply {
            setColor(style.dialog)
            cornerRadius = context.dp(28).toFloat()
        }
        val pad = context.dp(24)
        body.setPadding(pad, pad, pad, context.dp(20))
        body.addView(style.heading(context, title).apply {
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
        })
        content(style)
    }

    fun add(view: View, top: Int = 12) {
        body.addView(view, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(top)
        })
    }

    /** A row of buttons at the end of the dialog, aligned right. */
    fun actions(vararg buttons: View) {
        val row = LinearLayout(context).apply {
            gravity = Gravity.END
            buttons.forEachIndexed { index, button ->
                addView(button, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) marginStart = context.dp(8)
                })
            }
        }
        add(row, 24)
    }
}
