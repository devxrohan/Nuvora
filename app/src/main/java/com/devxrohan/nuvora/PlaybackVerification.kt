package com.devxrohan.nuvora

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal enum class VerificationResult { AwaitingUser, Checking, StillRequired, Blocked, Unreachable, Ready }

internal data class VerificationNotice(
    val site: String,
    val result: VerificationResult = VerificationResult.AwaitingUser,
    val retryAfter: Long = 0,
)

internal class PlaybackVerification(
    private val clock: () -> Long,
    private val probe: suspend (StreamResult) -> PlaybackSourceCheck?,
) {
    private data class Attempt(val stream: StreamResult, val notice: VerificationNotice)

    private val state = MutableStateFlow<VerificationNotice?>(null)
    val notice = state.asStateFlow()
    private var current: Attempt? = null

    @Synchronized
    fun show(stream: StreamResult, site: String) {
        if (current?.stream == stream && state.value?.site == site) return
        val next = VerificationNotice(site)
        current = Attempt(stream, next)
        state.value = next
    }

    @Synchronized
    fun clear() {
        current = null
        state.value = null
    }

    suspend fun check(stream: StreamResult): Boolean {
        val attempt = synchronized(this) {
            val active = current ?: return false
            if (active.stream != stream || active.notice.result == VerificationResult.Checking ||
                active.notice.result == VerificationResult.Blocked || clock() < active.notice.retryAfter) return false
            Attempt(stream, active.notice.copy(result = VerificationResult.Checking)).also {
                current = it
                state.value = it.notice
            }
        }
        val result = try {
            verificationResult(withTimeoutOrNull(4_000L) { probe(stream) })
        } catch (cancelled: CancellationException) {
            finish(attempt, VerificationResult.AwaitingUser)
            throw cancelled
        } catch (_: Exception) {
            VerificationResult.Unreachable
        }
        return finish(attempt, result) && result == VerificationResult.Ready
    }

    private fun finish(attempt: Attempt, result: VerificationResult): Boolean = synchronized(this) {
        if (current !== attempt) return@synchronized false
        val updated = attempt.notice.copy(
            result = result,
            retryAfter = if (result == VerificationResult.Ready) 0 else clock() + 5_000,
        )
        current = Attempt(attempt.stream, updated)
        state.value = updated
        true
    }
}

internal fun verificationResult(report: PlaybackSourceCheck?): VerificationResult = when {
    report?.access == SourceAccess.Verification -> VerificationResult.StillRequired
    report?.access == SourceAccess.Blocked -> VerificationResult.Blocked
    report?.kind == SourceCheckClass.Answers && report.reachability in
        setOf(SourceReachability.Reached, SourceReachability.NoRanges) -> VerificationResult.Ready
    else -> VerificationResult.Unreachable
}
