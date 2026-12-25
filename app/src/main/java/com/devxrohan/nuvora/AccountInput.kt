package com.devxrohan.nuvora

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun AccountInput(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, keyboard: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    alwaysShowHint: Boolean = false,
    trailingIcon: (@Composable () -> Unit)? = null,
    focusBelow: (() -> Boolean)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    AppTextField(value, onChange, modifier, focusBelow = focusBelow, enabled = enabled,
        label = if (alwaysShowHint) null else { { Text(appTranslatedText(label)) } },
        placeholder = if (alwaysShowHint) { { Text(appTranslatedText(label)) } } else null,
        singleLine = true, shape = shape, trailingIcon = trailingIcon,
        keyboardOptions = if (usesTelevisionLayout()) keyboard.copy(showKeyboardOnFocus = false) else keyboard,
        visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedBorderColor = if (usesTelevisionLayout()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        ))
}

@Composable
internal fun CredentialVisibility(visible: Boolean, toggle: () -> Unit) {
    IconButton(onClick = toggle, modifier = Modifier.tvIconFocus()) {
        Icon(
            androidx.compose.ui.res.painterResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye),
            appTranslatedText(if (visible) "Hide credential" else "Show credential"),
        )
    }
}
