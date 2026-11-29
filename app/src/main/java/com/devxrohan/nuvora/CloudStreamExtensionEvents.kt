package com.devxrohan.nuvora

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal sealed interface CloudStreamScreen {
    val path: String
    val title: String

    data class Settings(val plugin: InstalledPlugin) : CloudStreamScreen {
        override val path get() = plugin.file.absolutePath
        override val title get() = plugin.metadata.name
    }

    data class Waiting(val id: Int, override val path: String, override val title: String) : CloudStreamScreen
}

internal data class CloudStreamWaitingState(
    val request: CloudStreamScreen.Waiting,
    val windows: List<JSONObject> = emptyList(),
    val closed: Boolean = false,
    val error: String? = null,
)

internal class CloudStreamExtensionEvents {
    private val waitingState = MutableStateFlow<CloudStreamWaitingState?>(null)
    val waiting = waitingState.asStateFlow()
    private val sessions = linkedMapOf<Int, CloudStreamWaitingState>()

    @Synchronized
    fun receive(event: JSONObject, titleFor: (String) -> String) {
        val id = event.number("session") ?: return
        when (event.text("event")) {
            "uiOpened" -> {
                val path = event.text("plugin") ?: return
                sessions.putIfAbsent(id, CloudStreamWaitingState(CloudStreamScreen.Waiting(id, path, titleFor(path))))
            }
            "ui" -> {
                val active = sessions[id] ?: return
                if (!active.closed) sessions[id] = active.copy(windows = event.objects("windows"))
            }
            "uiClosed" -> {
                val active = sessions[id] ?: return
                val failure = if (event.text("reason") == "error")
                    event.text("error") ?: "The extension stopped" else null
                if (waitingState.value?.request?.id == id || failure != null) {
                    sessions[id] = active.copy(windows = emptyList(), closed = true, error = failure)
                } else sessions.remove(id)
            }
            else -> return
        }
        publish()
    }

    @Synchronized
    fun dismiss(id: Int) {
        sessions.remove(id)
        publish()
    }

    private fun publish() {
        waitingState.value = sessions.values.firstOrNull()
    }
}

internal fun String.toPluginPathKey() = replace('\\', '/')
