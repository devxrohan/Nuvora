package dev.devxrohan.cs3engine.host

import java.io.File
import java.io.IOException
import kotlinx.coroutines.*

fun main() = runBlocking {
    withTimeout(5_000) {
        val plugin = File("verification-test-provider")
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val discovery = async {
            runCatching {
                VerificationRequirement.request(plugin, true) {
                    try { started.complete(Unit); awaitCancellation() }
                    finally { stopped.complete(Unit) }
                }
            }.exceptionOrNull()
        }
        started.await()
        check(VerificationRequirement.rejectInteractiveSource(plugin))
        check(discovery.await() is IOException)
        stopped.await()
        check(!VerificationRequirement.rejectInteractiveSource(plugin))

        val directStarted = CompletableDeferred<Unit>()
        val directFinish = CompletableDeferred<Unit>()
        val direct = async {
            VerificationRequirement.request(plugin, false) {
                VerificationRequirement.rejectIfRequired()
                directStarted.complete(Unit)
                directFinish.await()
            }
        }
        directStarted.await()
        check(!VerificationRequirement.rejectInteractiveSource(plugin))
        directFinish.complete(Unit)
        direct.await()

        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            VerificationRequirement.request(plugin, true) {
                val rejection = workerScope.async(VerificationRequirement.currentContext()) {
                    runCatching { VerificationRequirement.rejectIfRequired() }.exceptionOrNull()
                }.await()
                check(rejection is IOException)
            }
            VerificationRequirement.request(plugin, false) { VerificationRequirement.rejectIfRequired() }
        } finally { workerScope.cancel() }
        println("Verification policy passed: source cancellation, cleanup, direct playback, worker context, context isolation")
    }
}
