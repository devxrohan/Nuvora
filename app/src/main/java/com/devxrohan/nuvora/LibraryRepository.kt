package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal class LibraryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val bookmarks = MutableStateFlow(read())
    val items = bookmarks.asStateFlow()

    fun setBookmarked(item: MediaItem, saved: Boolean) {
        require(item.url.isNotBlank())
        preferences.edit().apply {
            if (saved) {
                val entry = JSONObject().put("savedAt", System.currentTimeMillis()).put("item", item.json())
                putString(item.url, entry.toString())
            } else remove(item.url)
        }.apply()
        bookmarks.value = read()
    }

    private fun read(): List<MediaItem> = preferences.all.values.mapNotNull { raw ->
        if (raw !is String) return@mapNotNull null
        runCatching {
            val value = JSONObject(raw)
            value.optLong("savedAt") to MediaItem.from(value.getJSONObject("item"))
        }.getOrNull()
    }.sortedByDescending { it.first }.map { it.second }
}
