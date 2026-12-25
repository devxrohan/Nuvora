package com.devxrohan.nuvora

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal class LibraryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val cloudRemovals = context.getSharedPreferences("library_cloud_removals", Context.MODE_PRIVATE)
    private val account = NuvioCloudAccount(context.applicationContext)
    private val removalRevision = MutableStateFlow(0L)
    val cloudRemovalChanges = removalRevision.asStateFlow()
    private val bookmarks = MutableStateFlow(read())
    val items = bookmarks.asStateFlow()

    fun setBookmarked(item: MediaItem, saved: Boolean) = setBookmarked(item, saved, fromCloud = false)

    @Synchronized
    fun importSyncedBookmark(item: MediaItem, accountId: String): Boolean {
        val id = item.cloudId() ?: return false
        if (account.accountId() != accountId || cloudRemovals.contains("$accountId:${item.cloudType()}:$id")) return false
        if (bookmarks.value.none { it.url == item.url }) setBookmarked(item, true, fromCloud = true)
        return true
    }

    @Synchronized
    private fun setBookmarked(item: MediaItem, saved: Boolean, fromCloud: Boolean) {
        require(item.url.isNotBlank())
        if (!fromCloud) {
            val existing = bookmarks.value.firstOrNull { it.url == item.url } ?: item
            val id = existing.cloudId()
            val accountId = account.accountId()
            if (id != null && accountId != null) {
                val key = "$accountId:${existing.cloudType()}:$id"
                cloudRemovals.edit().apply {
                    if (saved) remove(key) else putLong(key, System.currentTimeMillis())
                }.apply()
                if (!saved) removalRevision.value++
            }
        }
        preferences.edit().apply {
            if (saved) {
                val entry = JSONObject().put("savedAt", System.currentTimeMillis()).put("item", item.json())
                putString(item.url, entry.toString())
            } else remove(item.url)
        }.apply()
        bookmarks.value = read()
    }

    @Synchronized
    fun pendingCloudRemovals(accountId: String): Map<String, Long> =
        cloudRemovals.all.mapNotNull { (key, value) ->
            if (!key.startsWith("$accountId:") || value !is Long) null
            else key.removePrefix("$accountId:") to value
        }.toMap()

    @Synchronized
    fun acknowledgeCloudRemovals(accountId: String, processed: Map<String, Long>) {
        cloudRemovals.edit().apply {
            processed.forEach { (key, timestamp) ->
                val stored = "$accountId:$key"
                if (cloudRemovals.getLong(stored, 0L) == timestamp) remove(stored)
            }
        }.apply()
    }

    fun refreshBookmarkCategory(details: MediaItem) {
        val saved = bookmarks.value.firstOrNull { it.url == details.url } ?: return
        val category = CatalogSearchFilter.watchlistCategory(details)
        if (CatalogSearchFilter.watchlistCategory(saved) == category) return
        val entry = preferences.getString(details.url, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val kind = if (category == CatalogSearchFilter.Shows) MediaKind.series else details.kind
        val rawType = details.syncData["providerContentType"]
            ?.takeUnless { category == CatalogSearchFilter.Shows && CatalogSearchFilter.Movies.accepts(MediaKind.movie, it) }
        val metadata = saved.syncData - "providerContentType"
        val updated = saved.copy(kind = kind, syncData = if (rawType == null) metadata else metadata + ("providerContentType" to rawType))
        preferences.edit().putString(details.url, entry.put("item", updated.json()).toString()).apply()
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
