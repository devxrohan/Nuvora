package com.devxrohan.nuvora

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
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
    val insets = WindowInsets.ime
    val density = LocalDensity.current
    return onPreviewKeyEvent { event ->
        if (insets.getBottom(density) > 0 || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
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

@Composable
internal fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    colors: TextFieldColors? = null,
    focusBelow: (() -> Boolean)? = null,
    startEditing: (() -> Unit)? = null,
) {
    val remote = usesTelevisionLayout()
    var editing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val onEdit by rememberUpdatedState(startEditing)
    fun beginEditing() {
        if (!enabled || editing) return
        if (onEdit != null) onEdit?.invoke()
        else if (!readOnly) editing = true
    }
    LaunchedEffect(remote, editing) {
        if (remote && editing) {
            withFrameNanos { }
            keyboard?.show()
        }
    }
    val televisionInput = if (remote) Modifier
        .onFocusChanged { if (!it.isFocused) editing = false }
        .pointerInput(enabled, readOnly, editing) {
            if (!enabled || readOnly || editing) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (waitForUpOrCancellation(PointerEventPass.Initial) != null) beginEditing()
            }
        }
        .remoteTextField(focusBelow = focusBelow, startEditing = ::beginEditing)
    else Modifier
    val palette = colors ?: if (remote) {
        OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.onSurface)
    } else OutlinedTextFieldDefaults.colors()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.then(televisionInput),
        enabled = enabled,
        readOnly = readOnly || remote && onEdit == null && !editing,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = shape,
        visualTransformation = visualTransformation,
        keyboardOptions = if (remote) keyboardOptions.copy(showKeyboardOnFocus = false) else keyboardOptions,
        keyboardActions = keyboardActions,
        colors = palette,
    )
}
