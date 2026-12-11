package com.nickbevers.iglomusic.remote.connection

import android.content.Context
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.remote.help.showPlayerHelp
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp

class ConnectionView(
    context: Context,
    style: NativeStyle,
    saved: PlayerOrigin?,
    draft: String?,
    connect: (PlayerOrigin) -> Unit,
    cancel: (() -> Unit)?
) : ScrollView(context) {
    private val addressInput: EditText

    init {
        isFillViewport = true
        setBackgroundColor(style.background)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(28), context.dp(44), context.dp(28), context.dp(28))
        }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        fun space(height: Int) {
            column.addView(View(context), LinearLayout.LayoutParams(1, context.dp(height)))
        }
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_launcher)
            background = style.rounded(context, style.surface, 22)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(context.dp(76), context.dp(76)))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(style.button(context, context.getString(R.string.help_action)) {
                showPlayerHelp(context, style)
            })
        }
        column.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        space(20)
        column.addView(style.heading(context, context.getString(R.string.connect_title)))
        space(8)
        column.addView(style.text(context, context.getString(R.string.address_help)).apply {
            setTextColor(style.muted)
        })
        space(32)
        val input = EditText(style.themed(context)).apply {
            id = View.generateViewId()
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            hint = context.getString(R.string.address_hint)
            setTextColor(style.foreground)
            setHintTextColor(style.muted)
            minHeight = context.dp(56)
            background = style.rounded(context, style.surface, 14)
            setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
            setOnFocusChangeListener { _, focused ->
                background = style.rounded(context, style.surface, 14, focused)
            }
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setText(draft ?: saved?.url.orEmpty())
        }
        addressInput = input
        column.addView(style.text(context, context.getString(R.string.address_label), 14f).apply {
            labelFor = input.id
        })
        space(8)
        column.addView(input, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        space(20)
        val submit: () -> Unit = {
            try {
                val origin = PlayerOrigin.parse(input.text.toString())
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                connect(origin)
            } catch (error: IllegalArgumentException) {
                input.error = error.message
                input.requestFocus()
            }
        }
        val connectButton = style.filledButton(context, context.getString(R.string.connect_action), submit).apply {
            minHeight = context.dp(56)
        }
        column.addView(connectButton, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) { submit(); true } else false
        }
        if (cancel != null) {
            space(4)
            column.addView(style.button(context, context.getString(R.string.cancel_action)) {
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                cancel()
            },
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
        }
    }

    fun safeDraft(): String? {
        val draft = addressInput.text.toString().trim()
        if (draft.isEmpty()) return draft
        return runCatching { PlayerOrigin.parse(draft); draft }.getOrNull()
    }
}
