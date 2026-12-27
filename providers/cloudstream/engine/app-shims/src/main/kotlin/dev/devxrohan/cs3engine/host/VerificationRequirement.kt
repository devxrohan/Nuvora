package dev.devxrohan.cs3engine.host

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

/** Discovery abandons an extraction if it requires an interactive page. */
object VerificationRequirement {
    private val reject = ThreadLocal.withInitial { false }
    private class Attempt(val reject: Boolean) {
        val interactionRequired = CompletableDeferred<Unit>()
    }
    private val attempts = mutableMapOf<String, MutableSet<Attempt>>()

    fun currentContext() = reject.asContextElement(reject.get())

    fun requiresNoninteractiveSource() = reject.get()

    fun rejectIfRequired() {
        if (reject.get()) throw IOException("Verification required; source skipped")
    }

    suspend fun <T> request(plugin: File?, rejectInteraction: Boolean, block: suspend () -> T): T {
        val key = plugin?.absolutePath ?: return block()
        val attempt = Attempt(rejectInteraction)
        synchronized(attempts) { attempts.getOrPut(key) { mutableSetOf() }.add(attempt) }
        try {
            return supervisorScope {
                val extraction = async {
                    withContext(reject.asContextElement(rejectInteraction)) { block() }
                }
                select {
                    extraction.onAwait { it }
                    attempt.interactionRequired.onAwait {
                        extraction.cancel()
                        throw IOException("Verification required; source skipped")
                    }
                }
            }
        } finally {
            synchronized(attempts) {
                attempts[key]?.let { active ->
                    active.remove(attempt)
                    if (active.isEmpty()) attempts.remove(key)
                }
            }
        }
    }

    /** Abort only discovery requests. A concurrent direct-provider request may still show its page. */
    fun rejectInteractiveSource(plugin: File): Boolean = synchronized(attempts) {
        val active = attempts[plugin.absolutePath] ?: return@synchronized false
        if (active.isEmpty() || active.any { !it.reject }) return@synchronized false
        active.forEach { it.interactionRequired.complete(Unit) }
        true
    }
}
