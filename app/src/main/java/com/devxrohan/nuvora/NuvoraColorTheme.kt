package com.devxrohan.nuvora

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class NuvoraColorTheme(val label: Int, val accent: Color, private val base: Color) {
    Default(R.string.nuvora_color_theme_default, Color(0xFF448AFF), Color(0xFF18181F)),
    Ocean(R.string.nuvora_color_theme_ocean, Color(0xFF74CBFF), Color(0xFF122433)),
    Forest(R.string.nuvora_color_theme_forest, Color(0xFF8CDEA7), Color(0xFF172820)),
    Plum(R.string.nuvora_color_theme_plum, Color(0xFFD3AEFF), Color(0xFF281D34)),
    Ember(R.string.nuvora_color_theme_ember, Color(0xFFFFBD82), Color(0xFF2B2018)),
    Rose(R.string.nuvora_color_theme_rose, Color(0xFFFFB0CD), Color(0xFF30202A)),
    Slate(R.string.nuvora_color_theme_slate, Color(0xFFC6D7E8), Color(0xFF222830));

    fun colorScheme(default: ColorScheme): ColorScheme {
        fun mix(color: Color, alpha: Float) = color.copy(alpha = alpha).compositeOver(base)
        val high = mix(Color.White, .08f)
        val container = mix(accent, .19f)
        val text = Color(0xFFF4F5F8)
        return default.copy(
            primary = accent, onPrimary = Color.Black, primaryContainer = container, onPrimaryContainer = text,
            secondary = accent, onSecondary = Color.Black, secondaryContainer = high, onSecondaryContainer = text,
            tertiary = accent, onTertiary = Color.Black, tertiaryContainer = container, onTertiaryContainer = text,
            background = mix(Color.Black, .60f), onBackground = text,
            surface = mix(Color.Black, .60f), onSurface = text, surfaceVariant = high,
            onSurfaceVariant = Color(0xFFD1D4DC), outline = Color(0xFF9CA3B0), outlineVariant = mix(Color.White, .26f),
            surfaceContainerLowest = mix(Color.Black, .70f), surfaceContainerLow = mix(Color.Black, .31f),
            surfaceContainer = base, surfaceContainerHigh = high, surfaceContainerHighest = mix(Color.White, .15f),
            surfaceBright = mix(Color.White, .16f), surfaceDim = mix(Color.Black, .64f), surfaceTint = accent,
            inversePrimary = base, inverseSurface = text, inverseOnSurface = base,
        )
    }
}

@Composable
internal fun NuvoraColorThemeDialog(selected: NuvoraColorTheme, close: () -> Unit, pick: (NuvoraColorTheme) -> Unit) {
    val remote = usesTelevisionLayout()
    val focus = remember { FocusRequester() }
    val selectedIndex = NuvoraColorTheme.entries.indexOf(selected)
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = if (remote) selectedIndex else 0)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appStringResource(R.string.nuvora_color_theme)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(NuvoraColorTheme.entries, key = { it.name }) { theme ->
                    val current = theme == selected
                    val shape = MaterialTheme.shapes.medium
                    val modifier = if (remote && current) Modifier.focusRequester(focus) else Modifier
                    if (remote && current) {
                        val activeWindow = LocalWindowInfo.current.isWindowFocused
                        var initialFocusSet by remember { mutableStateOf(false) }
                        LaunchedEffect(activeWindow) {
                            if (activeWindow && !initialFocusSet) {
                                withFrameNanos { }
                                initialFocusSet = focus.requestFocus()
                            }
                        }
                    }
                    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).tvFocusHighlight(shape)
                        .selectable(current, role = Role.RadioButton, onClick = { pick(theme) }).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(24.dp).background(theme.accent, CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                        Text(appStringResource(theme.label), Modifier.weight(1f))
                        RadioButton(current, onClick = null)
                    }
                }
            }
        },
        confirmButton = { DialogActionButton(onClick = close) { ActionLabel(appStringResource(R.string.nuvora_close)) } },
    )
}
