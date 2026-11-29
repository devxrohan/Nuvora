package com.devxrohan.nuvora

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun chooseStartupSource(
    streams: List<StreamResult>,
    preferred: Int = 0,
    budgetMs: Long = 850,
    check: suspend (StreamResult) -> PlaybackSourceCheck? = PlaybackSourceChecker::check,
): Int = coroutineScope {
    if (streams.isEmpty()) return@coroutineScope 0
    val start = preferred.coerceIn(streams.indices)
    if (streams.size < 2 || budgetMs <= 0 || (streams[start].appLocalMedia || streams[start].playbackLicense() != null)) return@coroutineScope start
    val order = List(minOf(3, streams.size)) { (start + it) % streams.size }
    val updates = Channel<Pair<Int, Boolean>>(order.size)
    val results = mutableMapOf<Int, Boolean>()
    for (index in order) launch {
        val outcome = try {
            check(streams[index])?.reachability
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        updates.send(index to (outcome == SourceReachability.Reached || outcome == SourceReachability.NoRanges))
    }

    try {
        val decision = withTimeoutOrNull(budgetMs) {
            repeat(order.size) {
                val (index, usable) = updates.receive()
                results[index] = usable
                val next = order.firstOrNull { results[it] != false }
                if (next != null && results[next] == true) return@withTimeoutOrNull next
            }
            start
        }
        decision ?: order.firstOrNull { results[it] == true } ?: start
    } finally {
        coroutineContext.cancelChildren()
    }
}
