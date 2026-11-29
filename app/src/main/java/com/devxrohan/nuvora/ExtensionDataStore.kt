package com.devxrohan.nuvora

import android.content.SharedPreferences
import org.json.JSONException
import org.json.JSONObject

internal class ExtensionDataStore(private val preferences: SharedPreferences) {
    fun get(key: String): String? = try {
        preferences.getString(key, null)
    } catch (_: ClassCastException) {
        null
    }

    fun set(key: String, value: String?) {
        preferences.edit().putString(key, value).apply()
    }

    fun readOptions(repository: String, scraper: String): JSONObject {
        val raw = get(extensionOptionsKey(repository, scraper)) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: JSONException) { JSONObject() }
    }

    fun saveOptions(repository: String, scraper: String, options: JSONObject) {
        set(extensionOptionsKey(repository, scraper), options.toString())
    }
}

internal fun extensionOptionsKey(repository: String, scraper: String): String = "$repository:$scraper"
