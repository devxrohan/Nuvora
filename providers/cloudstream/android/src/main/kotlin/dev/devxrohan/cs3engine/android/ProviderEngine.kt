package dev.devxrohan.cs3engine.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import dev.devxrohan.cs3engine.Engine
import dev.devxrohan.cs3engine.android.ui.AndroidUiHost
import dev.devxrohan.cs3engine.android.ui.ExtensionPageContainer
import dev.devxrohan.cs3engine.android.ui.WindowHook
import dev.devxrohan.cs3engine.android.ui.WindowOwners
import dev.devxrohan.cs3engine.host.HostHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/** Native host for the existing engine JSON protocol. */
class ProviderEngine private constructor(private val context: Context) {
    private val mainThread = Handler(Looper.getMainLooper())
    private val eventFlow = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val events = eventFlow.asSharedFlow()

    @Volatile private var engine: Engine? = null
    @Volatile private var ui: AndroidUiHost? = null

    init {
        HostHooks.log = { Log.i("ProviderEngine", it) }
        HostHooks.toast = { message ->
            extensionNoticeText(message)?.let { filtered ->
                mainThread.post { Toast.makeText(context, filtered, Toast.LENGTH_SHORT).show() }
            }
        }
        HostHooks.event = { event -> eventFlow.tryEmit(event) }
        HostHooks.openBrowser = open@{ url, caller ->
            val current = engine ?: return@open
            val plugin = current.pluginFileIn(caller) ?: return@open
            if (current.mayOpenForegroundBrowser(plugin)) {
                current.notice("manualBrowser", plugin, mapOf("url" to url))
            }
        }
        HostHooks.browserAgent = { browserAgent(context) }
    }

    fun attach(activity: FragmentActivity) {
        CommonActivity.setActivityInstance(activity)
        if (!WindowHook.installed) ui?.watchFragments(activity)
    }

    fun detach(activity: FragmentActivity) {
        if (CommonActivity.activity === activity) CommonActivity.setActivityInstance(null)
    }

    fun createExtensionPage(context: Context, session: Int, node: Int, fullScreen: Boolean, onExit: (String) -> Unit): View {
        val host = checkNotNull(ui)
        val container = ExtensionPageContainer(context, keepFocus = fullScreen, exit = onExit)
        host.lendPage(session, node, container)
        return container
    }

    fun releaseExtensionPage(view: View) {
        if (view is ExtensionPageContainer) ui?.returnPage(view)
    }

    fun setRepositoryList(repositories: List<RepositoryData>) {
        RepositoryManager.setRepositories(repositories)
    }

    suspend fun call(method: String, params: JSONObject = JSONObject()): Any? = withContext(Dispatchers.IO) {
        val request = JSONObject().put("method", method).put("params", params)
        val reply = JSONObject(engine().respond(request.toString()))
        val failure = reply.opt("error")
        if (failure != null && failure != JSONObject.NULL) {
            val message = (failure as? JSONObject)?.optString("message") ?: failure.toString()
            throw IOException(message)
        }
        reply.opt("result")?.takeUnless { it == JSONObject.NULL }
    }

    @Synchronized
    private fun engine(): Engine = engine ?: run {
        CloudStreamApp.installContext(context)
        val host = AndroidUiHost(
            WindowOwners(
                pluginIn = { error -> engine?.pluginFileIn(error) },
                pluginOf = { type -> engine?.pluginFileOf(type) },
                activity = { CommonActivity.activity },
            ),
            resourcesOf = { file -> engine?.pluginResources(file) },
        )
        ui = host
        Engine(AndroidPluginLoader(context), { CommonActivity.activity ?: context }, "android", host).also { created ->
            engine = created
            PluginCrashGuard.install(created::pluginIn)
            RestartGuard.start(extensionCalling = { created.pluginFileIn(Throwable()) != null })
            WindowHook.install(host)
            if (!WindowHook.installed) (CommonActivity.activity as? FragmentActivity)?.let(host::watchFragments)
        }
    }

    companion object {
        @Volatile private var instance: ProviderEngine? = null

        @Synchronized
        fun get(context: Context): ProviderEngine =
            instance ?: ProviderEngine(context.applicationContext).also { instance = it }
    }
}
