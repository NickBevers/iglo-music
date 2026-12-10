package com.nickbevers.iglomusic.help

import android.content.Context
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.IgloDialog
import com.nickbevers.iglomusic.ui.NativeStyle

fun showPlayerHelp(context: Context, style: NativeStyle) {
    IgloDialog(context, context.getString(R.string.help_title)) { palette ->
        add(palette.text(context, context.getString(R.string.help_instructions)).apply {
            setTextColor(palette.muted)
            setLineSpacing(0f, 1.2f)
        })
        actions(palette.filledButton(context, context.getString(R.string.help_done)) { dismiss() })
    }.show(style)
}
