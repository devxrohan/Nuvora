package com.devxrohan.nuvora

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

@Composable
internal fun Modifier.remoteTextField(
    focusBelow: (() -> Boolean)? = null,
    startEditing: (() -> Unit)? = null,
): Modifier {
    if (!usesTelevisionLayout()) return this
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val shown = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    return onPreviewKeyEvent { event ->
        if (shown || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
            Key.DirectionLeft -> focus.moveFocus(FocusDirection.Left)
            Key.DirectionRight -> focus.moveFocus(FocusDirection.Right)
            Key.DirectionDown -> focusBelow?.invoke() == true || focus.moveFocus(FocusDirection.Down)
            Key.DirectionCenter, Key.ButtonA -> {
                if (startEditing != null) {
                    startEditing()
                    true
                } else {
                    keyboard?.show()
                    keyboard != null
                }
            }
            else -> false
        }
    }
}
