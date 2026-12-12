package com.nickbevers.iglomusic.ui.confirmationsheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

internal class ConfirmationSheetState(visible: Boolean = false) {
    var visible by mutableStateOf(visible)
        private set

    fun open() {
        visible = true
    }

    fun dismiss() {
        visible = false
    }

    fun confirm(action: () -> Unit) {
        if (!visible) return
        dismiss()
        action()
    }

    companion object {
        val Saver = Saver<ConfirmationSheetState, Boolean>(
            save = { it.visible },
            restore = { ConfirmationSheetState(it) },
        )
    }
}

@Composable
internal fun rememberConfirmationSheetState(vararg inputs: Any?) =
    rememberSaveable(*inputs, saver = ConfirmationSheetState.Saver) { ConfirmationSheetState() }
