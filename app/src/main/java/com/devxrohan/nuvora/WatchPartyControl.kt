package com.devxrohan.nuvora

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs

internal data class PartyMediaSelection(
    val item: MediaItem, val season: Int?, val episode: Int?, val episodeTitle: String?,
    val positionMs: Long, val paused: Boolean,
)

internal data class WatchPartyMember(
    val id: String, val name: String, val avatarUrl: String?, val avatarColor: String?, val status: String?,
)

internal class WatchPartyRoom(context: Context) {
    private val account = NuvioCloudAccount(context)
    private val deviceId = UUID.randomUUID().toString()
    private val requests = Mutex()
    private var receivedAt = 0L
    var snapshot by mutableStateOf<JSONObject?>(null)
        private set
    var inviteCode by mutableStateOf<String?>(null)
    var panelStatus by mutableStateOf<String?>(null)
    var panelBusy by mutableStateOf(false)
    val info get() = snapshot?.optJSONObject("party")
    val id get() = info?.text("id")
    val hostId get() = info?.text("host_member_id")
    val memberId get() = snapshot?.text("member_id")
    val isHost get() = hostId?.let { it == memberId } == true
    val hostOnly get() = info?.optBoolean("host_only", true) ?: true
    val canControl get() = isHost || !hostOnly

    fun signedIn() = account.email() != null

    suspend fun localProfile(): NuvioAccountProfile =
        withTimeoutOrNull(2_500) { tmdbLookup { account.primaryProfile() } } ?: account.accountProfile()

    fun members(): List<WatchPartyMember> {
        val status = snapshot?.objects("presence").orEmpty().associate { it.text("member_id") to it.text("status") }
        return snapshot?.objects("members").orEmpty().mapNotNull { entry ->
            val id = entry.text("id") ?: return@mapNotNull null
            WatchPartyMember(id, entry.text("display_name") ?: "Viewer",
                entry.text("avatar_url")?.takeIf { it.startsWith("https://") }, entry.text("avatar_color"), status[id])
        }.sortedByDescending { it.id == hostId }
    }

    private suspend fun identity(): JSONObject {
        val accountProfile = localProfile()
        val name = accountProfile.name ?: account.email()?.substringBefore('@') ?: "Nuvora viewer"
        return JSONObject().put("p_device_id", deviceId).put("p_display_name", name.take(32))
            .put("p_avatar_url", accountProfile.avatarUrl ?: JSONObject.NULL)
            .put("p_avatar_color", accountProfile.avatarColor ?: JSONObject.NULL)
    }

    suspend fun join(code: String) = requests.withLock {
        require(id == null) { "Leave this room before joining another." }
        val normalized = partyInviteCode(code) ?: code.trim().takeIf { it.matches(PartyCodeFormat) }
            ?: error("Enter a valid room code.")
        val reply = account.partyCall("join", identity().put("p_code", normalized))
        save(reply)
        check(id != null) { "The server did not return a room. Try joining again." }
        inviteCode = null
    }

    suspend fun create(item: MediaItem, episode: MediaEpisode?, player: AdaptivePlaybackEngine? = null) = requests.withLock {
        require(id == null) { "Leave this room before creating another." }
        val data = item.partyMedia(episode)
        val initial = player?.let { playback(it, item.partyKey(episode), 1, System.currentTimeMillis()) }
        save(account.partyCall("create", identity().put("p_media", data).put("p_playback", initial ?: JSONObject.NULL)))
        check(id != null) { "The server did not return a room. Try creating it again." }
    }

    suspend fun heartbeat() = requests.withLock {
        val room = id ?: return@withLock
        save(account.partyCall("heartbeat", params(room)))
    }

    suspend fun listChat(roomId: String, after: Long?): List<JSONObject> {
        check(id == roomId) { "This room is no longer active." }
        val reply = account.partyCall("list_messages", params(roomId).apply {
            after?.let { put("p_after", it) }
        })
        check(reply.text("error") == null) { "Could not refresh chat." }
        return reply.objects("messages")
    }

    suspend fun sendChat(roomId: String, body: String, clientId: String): JSONObject {
        check(id == roomId && body.isNotBlank()) { "This room is no longer active." }
        val reply = account.partyCall("send_message", params(roomId).put("p_body", body).put("p_client_id", clientId))
        return reply.optJSONObject("message") ?: error("Message could not be sent. Try again.")
    }

    suspend fun send(player: AdaptivePlaybackEngine, key: String, media: JSONObject? = null) = requests.withLock {
        val room = id ?: return@withLock
        if (!isHost) return@withLock
        val previous = info?.optJSONObject("playback")
        save(account.partyCall("update", params(room).apply { if (media != null) put("p_media", media) }.put("p_playback", playback(player, key,
            (previous?.optLong("seq") ?: 0L) + 1L, serverNow()))))
    }

    suspend fun setHostOnly(enabled: Boolean) = requests.withLock {
        val room = id ?: return@withLock
        check(isHost) { "Only the host can change playback permissions." }
        save(account.partyCall("set_host_only", params(room).put("p_host_only", enabled)))
    }

    suspend fun removeMember(member: WatchPartyMember) = requests.withLock {
        val room = id ?: return@withLock
        check(isHost && member.id != memberId) { "Only the host can remove other members." }
        save(account.partyCall("remove_member", params(room).put("p_member_id", member.id)))
    }

    suspend fun updateTransport(
        player: AdaptivePlaybackEngine, item: MediaItem, episode: MediaEpisode?,
        paused: Boolean? = null, seekMs: Long? = null,
    ) = requests.withLock {
        val room = id ?: return@withLock false
        check(canControl) { "Playback is controlled by the host." }
        val previous = info?.optJSONObject("playback")
        val key = previous?.text("media_key") ?: item.partyKey(episode)
        val media = selection() ?: return@withLock false
        val sameTitle = media.item.imdbId?.let { it == item.imdbId } == true ||
            media.item.tmdbId?.let { it == item.tmdbId } == true ||
            media.item.partyIdentifier() == item.partyIdentifier()
        check(sameTitle &&
            (item.kind == MediaKind.movie || (media.season == (episode?.season ?: item.playbackSeason) &&
                media.episode == (episode?.episode ?: item.playbackEpisode)))) { "Open the title playing in the party first." }
        val state = playback(player, key, (previous?.optLong("seq") ?: 0L) + 1L, serverNow())
        paused?.let { state.put("paused", it) }
        val target = seekMs?.coerceIn(0L, player.state.value.duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
        target?.let { state.put("position_ms", it) }
        save(account.partyCall("update", params(room).put("p_playback", state)))
        target?.let { player.seekTo(it) }
        if (paused == true) player.pause() else if (paused == false) player.play()
        true
    }

    suspend fun end() = requests.withLock {
        val room = id ?: return@withLock
        check(isHost) { "Only the host can end the party." }
        val response = account.partyCall("end", params(room))
        val error = response.text("error")
        if (error != null && error !in setOf("ended", "party_ended")) save(response)
        snapshot = null
    }

    suspend fun leave() = requests.withLock {
        val room = id ?: return@withLock
        account.partyCall("leave", params(room))
        snapshot = null
    }

    fun selection(): PartyMediaSelection? {
        val media = info?.optJSONObject("media") ?: return null
        val id = media.text("meta_id") ?: return null
        val title = media.text("title") ?: return null
        val kind = if (media.text("meta_type") == "movie") MediaKind.movie else MediaKind.series
        val item = MediaItem(title, "party:$id", media.text("poster").orEmpty(), media.text("background"),
            description = media.text("description"), kind = kind,
            imdbId = id.takeIf { it.matches(Regex("tt[0-9]+")) }, tmdbId = id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull())
        val state = info?.optJSONObject("playback")
        return PartyMediaSelection(item, media.number("season"), media.number("episode"), media.text("episode_title"),
            state?.let { targetPosition(it) } ?: 0L, state?.optBoolean("paused") ?: false)
    }

    fun targetPosition(state: JSONObject): Long {
        val now = serverNow()
        val elapsed = if (state.optBoolean("paused") || state.optBoolean("waiting")) 0L else
            (now - state.optLong("at", now)).coerceIn(0L, 15_000L)
        return (state.optLong("position_ms") + elapsed * state.optDouble("rate", 1.0)).toLong().coerceAtLeast(0)
    }

    private fun serverNow(): Long {
        val received = snapshot?.optLong("server_time_ms", 0L) ?: 0L
        return if (received > 0L) received + (android.os.SystemClock.elapsedRealtime() - receivedAt).coerceAtLeast(0L)
        else System.currentTimeMillis()
    }

    private fun params(room: String) = JSONObject().put("p_party_id", room).put("p_device_id", deviceId)
    private fun save(reply: JSONObject) {
        val error = reply.text("error")
        if (error != null || reply.optBoolean("ok", true) == false) {
            if (error in setOf("ended", "removed", "not_found", "party_ended", "party_removed", "party_not_found")) snapshot = null
            error("Watch Party request failed" + (error?.let { " ($it)" } ?: ""))
        }
        // Some successful commands acknowledge the request without returning a room.
        // Keep the last complete room in that case so the invite code stays visible.
        val party = reply.optJSONObject("party") ?: return
        val id = party.text("id") ?: return
        val previous = snapshot
        if (previous != null && id == previous.optJSONObject("party")?.text("id")) {
            val mergedParty = JSONObject(previous.getJSONObject("party").toString())
            for (key in party.keys()) {
                if (key != "code" || party.text(key) != null) mergedParty.put(key, party.opt(key))
            }
            val merged = JSONObject(previous.toString())
            for (key in reply.keys()) merged.put(key, reply.opt(key))
            merged.put("party", mergedParty)
            snapshot = merged
        } else {
            snapshot = reply
        }
        if (reply.optLong("server_time_ms", 0L) > 0L || id != previous?.optJSONObject("party")?.text("id")) {
            receivedAt = android.os.SystemClock.elapsedRealtime()
        }
    }
}

private fun MediaItem.partyIdentifier() = imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) } ?: tmdbId?.let { "tmdb:$it" }
private fun MediaItem.partyKind() = if (kind == MediaKind.movie) "movie" else "series"
private fun MediaItem.partyMedia(episode: MediaEpisode?): JSONObject {
    val id = partyIdentifier() ?: error("A catalog ID is needed to share this title.")
    val type = partyKind()
    return JSONObject().put("type", type).put("meta_type", type).put("meta_id", id).put("title", title)
        .put("season", (episode?.season ?: playbackSeason)?.takeIf { type == "series" } ?: JSONObject.NULL)
        .put("episode", (episode?.episode ?: playbackEpisode)?.takeIf { type == "series" } ?: JSONObject.NULL)
        .put("episode_title", episode?.name).put("description", description)
        .put("poster", posterUrl.takeIf { it.startsWith("https://image.tmdb.org/") || it.startsWith("/") })
}

private fun MediaItem.partyKey(episode: MediaEpisode?) = listOf(partyKind(), partyIdentifier().orEmpty(),
    (episode?.season ?: playbackSeason)?.takeIf { kind != MediaKind.movie }?.toString().orEmpty(),
    (episode?.episode ?: playbackEpisode)?.takeIf { kind != MediaKind.movie }?.toString().orEmpty()).joinToString("|")

private fun playback(player: AdaptivePlaybackEngine, key: String, seq: Long, at: Long): JSONObject {
    val state = player.state.value
    return JSONObject().put("seq", seq).put("paused", state.state == "paused").put("position_ms", state.position)
        .put("rate", state.playbackSpeed.toDouble()).put("at", at).put("media_key", key).put("waiting", state.state == "buffering")
}

internal suspend fun <T> tmdbLookup(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
internal fun SyncWatchParty(room: WatchPartyRoom, player: AdaptivePlaybackEngine, item: MediaItem, episode: MediaEpisode?, onEpisode: (MediaEpisode) -> Unit) {
    val key = item.partyKey(episode)
    val roomId = room.id
    val switchEpisode by rememberUpdatedState(onEpisode)
    LaunchedEffect(roomId, key, player) {
        if (roomId == null) return@LaunchedEffect
        var lastState = ""
        var lastPosition = 0L
        var lastUpdate = 0L
        var lastPing = 0L
        var lastCorrection = 0L
        var lastRemoteSequence = -1L
        while (room.id == roomId) {
            val now = android.os.SystemClock.elapsedRealtime()
            val local = player.state.value
            val media = room.selection()
            val roomKey = media?.item?.copy(playbackSeason = media.season, playbackEpisode = media.episode)?.partyKey(null)
            val sameTitle = media?.item?.let { expected ->
                expected.imdbId != null && expected.imdbId == item.imdbId ||
                    expected.tmdbId != null && expected.tmdbId == item.tmdbId ||
                    item.partyIdentifier() == null && expected.kind == item.kind &&
                    foldForSearch(expected.title).trim() == foldForSearch(item.title).trim()
            } == true
            val sameMedia = roomKey == key || (sameTitle && media != null &&
                (item.kind == MediaKind.movie || (media.season == (episode?.season ?: item.playbackSeason) &&
                    media.episode == (episode?.episode ?: item.playbackEpisode))))
            if (room.isHost) {
                val ready = local.state in setOf("playing", "paused")
                val seek = lastUpdate != 0L && abs(local.position - lastPosition) > 3_000L
                if (!sameMedia && sameTitle && ready && item.partyIdentifier() != null) {
                    if (tmdbLookup { room.send(player, key, item.partyMedia(episode)); true } == true) lastPing = now
                } else if (sameMedia && ready && (seek || local.state != lastState)) {
                    if (tmdbLookup { room.send(player, roomKey ?: key); true } == true) lastPing = now
                } else if (now - lastPing >= if (room.hostOnly) 5_000L else 1_500L) {
                    lastPing = now
                    tmdbLookup { room.heartbeat() }
                    val remote = room.info?.optJSONObject("playback")
                    val remoteSequence = remote?.optLong("seq") ?: -1L
                    if (ready && sameMedia && !room.hostOnly && remote != null && remote.text("member_id") != room.memberId &&
                        remoteSequence > lastRemoteSequence) {
                        lastRemoteSequence = remoteSequence
                        val target = room.targetPosition(remote).let { if (local.duration > 0) it.coerceAtMost(local.duration) else it }
                        if (local.isSeekable && abs(local.position - target) > 2_500L) player.seekTo(target)
                        if (remote.optBoolean("paused")) player.pause() else player.play()
                        lastPosition = target
                        lastState = if (remote.optBoolean("paused")) "paused" else "playing"
                        lastUpdate = now
                        delay(450)
                        continue
                    }
                }
            } else if (now - lastPing >= if (local.state == "paused" && sameMedia) 2_000L else 1_500L) {
                lastPing = now
                val received = tmdbLookup { room.heartbeat(); true } == true
                if (received && !sameMedia && sameTitle) {
                    val selection = room.selection()
                    val next = selection?.let { target ->
                        item.episodes.firstOrNull { it.season == target.season && it.episode == target.episode }
                    }
                    if (next != null && next != episode) switchEpisode(next)
                } else if (received && sameMedia) {
                    room.info?.optJSONObject("playback")?.let { state ->
                        val target = room.targetPosition(state).let { if (local.duration > 0) it.coerceAtMost(local.duration) else it }
                        val paused = state.optBoolean("paused")
                        val current = player.state.value
                        val sequence = state.optLong("seq")
                        val ready = current.state in setOf("playing", "paused")
                        if (ready && current.isSeekable && abs(current.position - target) > 2_500L &&
                            (sequence != lastRemoteSequence || now - lastCorrection >= 8_000L) &&
                            now - lastCorrection >= 3_000L) {
                            player.seekTo(target)
                            lastCorrection = now
                        }
                        if (ready) lastRemoteSequence = sequence
                        val rate = state.optDouble("rate", 1.0).toFloat().coerceIn(.25f, 4f)
                        if (ready && rate != current.playbackSpeed) player.setSpeed(rate)
                        if (paused && current.state == "playing") player.pause()
                        if (!paused && current.state == "paused") player.play()
                    }
                }
            }
            lastPosition = local.position
            lastState = local.state
            lastUpdate = now
            delay(450)
        }
    }
}

internal val PartyCodeFormat = Regex("[A-Za-z0-9-]{3,20}")

internal fun partyInviteCode(raw: String?): String? {
    val uri = raw?.trim()?.let(android.net.Uri::parse) ?: return null
    if (uri.scheme != "nuvora" || uri.host != "party" || !uri.isHierarchical) return null
    return uri.getQueryParameter("code")?.takeIf { it.matches(PartyCodeFormat) }
}
