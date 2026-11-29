package com.devxrohan.nuvora

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal class TvRowTraversal {
    internal class Control(val row: Int) {
        val focus = FocusRequester()
        var position: LayoutCoordinates? = null

        fun centerX(): Float? = position?.takeIf { it.isAttached }
            ?.let { it.positionInRoot().x + it.size.width / 2f }
    }

    private val controls = linkedSetOf<Control>()

    fun register(control: Control) { controls.add(control) }

    fun remove(control: Control) { controls.remove(control) }

    fun move(from: Control, step: Int): Boolean {
        val center = from.centerX() ?: return false
        val nextRow = from.row + step
        val target = controls.asSequence()
            .filter { it.row == nextRow }
            .mapNotNull { control -> control.centerX()?.let { control to abs(it - center) } }
            .minByOrNull { it.second }?.first ?: return false
        return target.focus.requestFocus()
    }
}

@Composable
internal fun Modifier.tvRowControl(traversal: TvRowTraversal, row: Int, enabled: Boolean): Modifier {
    if (!usesTelevisionLayout() || !enabled) return this
    val control = remember(traversal, row) { TvRowTraversal.Control(row) }
    DisposableEffect(traversal, control) {
        traversal.register(control)
        onDispose { traversal.remove(control) }
    }
    return widthIn(min = 48.dp).focusRequester(control.focus)
        .onGloballyPositioned { control.position = it }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionUp -> traversal.move(control, -1)
                Key.DirectionDown -> traversal.move(control, 1)
                else -> false
            }
        }.tvFocusHighlight()
}
