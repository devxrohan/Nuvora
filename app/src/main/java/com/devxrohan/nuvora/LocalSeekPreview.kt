package com.devxrohan.nuvora

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LocalSeekPreview(url: String, position: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bucket = position / 5_000L
    val frame by produceState<Bitmap?>(null, url, bucket) {
        delay(180)
        if (android.os.Build.VERSION.SDK_INT < 27) return@produceState
        val uri = Uri.parse(url)
        if (uri.scheme !in setOf("content", "file")) return@produceState
        value = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.getScaledFrameAtTime(bucket * 5_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    frame?.let { bitmap ->
        Image(bitmap.asImageBitmap(), "Seek preview", modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(6.dp)))
    }
}
