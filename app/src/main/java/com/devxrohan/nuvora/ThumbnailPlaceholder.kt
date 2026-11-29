package com.devxrohan.nuvora

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

@Composable
internal fun ThumbnailPlaceholder(modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    Canvas(modifier.size(26.dp)) {
        val stroke = 1.4.dp.toPx()
        val inset = stroke / 2
        drawRoundRect(tint, Offset(inset, inset), Size(size.width - stroke, size.height - stroke),
            CornerRadius(3.dp.toPx()), style = Stroke(stroke))
        drawCircle(tint, radius = size.width * 0.075f, center = Offset(size.width * 0.30f, size.height * 0.30f))
        val landscape = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.74f)
            lineTo(size.width * 0.40f, size.height * 0.49f)
            lineTo(size.width * 0.55f, size.height * 0.61f)
            lineTo(size.width * 0.72f, size.height * 0.37f)
            lineTo(size.width * 0.89f, size.height * 0.60f)
        }
        drawPath(landscape, tint, style = Stroke(stroke))
    }
}
