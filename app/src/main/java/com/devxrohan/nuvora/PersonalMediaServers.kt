package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

private enum class PersonalServerType { Jellyfin, Emby, Plex }
private data class PersonalVideo(val id: String, val title: String, val path: String)

private class PersonalServer(private val type: PersonalServerType, private val address: HttpUrl, private val token: String) {
    private val client = AppNetwork.builder().followRedirects(false).followSslRedirects(false).build()
    private val headers = mapOf((if (type == PersonalServerType.Plex) "X-Plex-Token" else "X-Emby-Token") to token)
    private fun endpoint(path: String): HttpUrl {
        require(path.startsWith("/") && !path.startsWith("//"))
        return address.newBuilder().encodedPath(address.encodedPath.trimEnd('/') + path).query(null).build()
    }
    private suspend fun data(url: HttpUrl): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Accept", "application/json")
        headers.forEach { (name, value) -> request.header(name, value) }
        client.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) error("Server returned HTTP ${response.code}")
            JSONObject(response.body?.string() ?: error("Empty server response"))
        }
    }
    suspend fun videos(): List<PersonalVideo> {
        if (type == PersonalServerType.Plex) {
            val sections = data(endpoint("/library/sections")).optJSONObject("MediaContainer")?.objects("Directory").orEmpty()
            return sections.flatMap { section ->
                val key = section.optString("key").takeIf { it.matches(Regex("[0-9]+")) } ?: return@flatMap emptyList()
                data(endpoint("/library/sections/$key/all").newBuilder().addQueryParameter("type", if (section.optString("type") == "show") "4" else "1")
                    .addQueryParameter("X-Plex-Container-Start", "0").addQueryParameter("X-Plex-Container-Size", "100").build())
                    .optJSONObject("MediaContainer")?.objects("Metadata").orEmpty().mapNotNull { entry ->
                        val part = entry.objects("Media").firstOrNull()?.objects("Part")?.firstOrNull() ?: return@mapNotNull null
                        val path = part.text("key")?.takeIf { it.startsWith("/library/parts/") } ?: return@mapNotNull null
                        PersonalVideo(entry.optString("ratingKey"), listOfNotNull(entry.text("grandparentTitle"), entry.text("title")).joinToString(" · "), path)
                    }
            }
        }
        val user = data(endpoint("/Users/Me")).text("Id") ?: error("Server token has no user")
        return data(endpoint("/Users/$user/Items").newBuilder()
            .addQueryParameter("Recursive", "true").addQueryParameter("IncludeItemTypes", "Movie,Episode")
            .addQueryParameter("Limit", "100").addQueryParameter("SortBy", "SortName").build()).objects("Items").mapNotNull { entry ->
            val id = entry.text("Id")?.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) } ?: return@mapNotNull null
            PersonalVideo(id, listOfNotNull(entry.text("SeriesName"), entry.text("Name")).joinToString(" · "), "/Videos/$id/stream")
        }
    }
    fun playback(video: PersonalVideo): Pair<MediaItem, StreamResult> {
        val url = endpoint(video.path).newBuilder().apply {
            if (type != PersonalServerType.Plex) addQueryParameter("static", "true")
        }.build().toString()
        val item = MediaItem(video.title, "personal:${address.host}:${video.id}", "", provider = type.name, source = "personal-server")
        return item to StreamResult(url, type.name, headers = headers, linkDetails = mapOf("personalServer" to "true"))
    }
}

@Composable
internal fun PersonalMediaServerTile(play: (MediaItem, StreamResult) -> Unit) {
    val context = LocalContext.current
    val store = remember { TrackerTokenStore(context) }
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var type by remember { mutableStateOf(PersonalServerType.Jellyfin) }
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf<List<PersonalVideo>>(emptyList()) }
    var server by remember { mutableStateOf<PersonalServer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    SettingsTile("Personal media servers", "Jellyfin, Emby and Plex") { visible = true }
    if (!visible) return
    AlertDialog(onDismissRequest = { visible = false }, title = { Text(appTranslatedText("Personal media servers")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 470.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    PersonalServerType.entries.forEach { option ->
                        Row {
                            RadioButton(type == option, {
                                type = option
                                address = store.read("personal_address_${option.name}").orEmpty()
                                token = store.read("personal_token_${option.name}").orEmpty()
                                loaded = emptyList()
                                server = null
                            })
                            Text(option.name, Modifier.padding(top = 12.dp))
                        }
                    }
                    OutlinedTextField(address, { address = it }, label = { Text(appTranslatedText("Server URL")) }, singleLine = true)
                    OutlinedTextField(token, { token = it }, label = { Text(appTranslatedText("User access token")) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    Button(onClick = {
                        val url = address.trim().toHttpUrlOrNull()
                        if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() || token.isBlank()) {
                            status = "Enter a valid server URL and access token."
                            return@Button
                        }
                        busy = true
                        status = ""
                        loaded = emptyList()
                        scope.launch {
                            try {
                                val connected = PersonalServer(type, url, token.trim())
                                loaded = connected.videos()
                                server = connected
                                store.write("personal_address_${type.name}", address)
                                store.write("personal_token_${type.name}", token.trim())
                                status = ""
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { status = "Couldn't connect to the server." }
                            finally { busy = false }
                        }
                    }, enabled = !busy) { ActionLabel(appTranslatedText("Connect and browse")) }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotBlank()) Text(appTranslatedText(status))
                    else if (loaded.isNotEmpty()) Text(appPluralStringResource(R.plurals.ui_title_count, loaded.size, loaded.size))
                }
                items(loaded, key = { it.id }) { video ->
                    SettingsTile(video.title, "Play") {
                        server?.playback(video)?.let { (item, stream) ->
                            visible = false
                            play(item, stream)
                        }
                    }
                }
            }
        },
        confirmButton = { DialogActionButton(onClick = { visible = false }) { ActionLabel(appTranslatedText("Close")) } },
    )
}
