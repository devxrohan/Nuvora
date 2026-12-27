// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.LayoutInflaterCompat
import dev.devxrohan.cs3engine.android.RestartGuard
import dev.devxrohan.cs3engine.android.ui.ExtensionLayoutIds
import dev.devxrohan.cs3engine.android.ui.RestoredFragments


open class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super, which would install AppCompat's own: views are made through AppCompat's delegate, and an
        // extension's layout keeps its ids (see ExtensionLayoutIds).
        LayoutInflaterCompat.setFactory2(layoutInflater, ExtensionLayoutIds(delegate::createView))
        // Before super, which restores the fragments: an extension's can't come back.
        supportFragmentManager.fragmentFactory = RestoredFragments(supportFragmentManager.fragmentFactory)
        super.onCreate(savedInstanceState)
    }

    override fun startActivity(intent: Intent?) {
        RestartGuard.check(this, intent)
        if (RestartGuard.blocksExternalLink(intent)) return
        super.startActivity(intent)
    }

    override fun startActivity(intent: Intent?, options: Bundle?) {
        RestartGuard.check(this, intent)
        if (RestartGuard.blocksExternalLink(intent)) return
        super.startActivity(intent, options)
    }

    companion object {
        val afterPluginsLoadedEvent get() = MainActivityEvents.afterPluginsLoadedEvent
        val mainPluginsLoadedEvent get() = MainActivityEvents.mainPluginsLoadedEvent
        val afterRepositoryLoadedEvent get() = MainActivityEvents.afterRepositoryLoadedEvent
        val bookmarksUpdatedEvent get() = MainActivityEvents.bookmarksUpdatedEvent
        val reloadHomeEvent get() = MainActivityEvents.reloadHomeEvent
        val reloadLibraryEvent get() = MainActivityEvents.reloadLibraryEvent
        val reloadAccountEvent get() = MainActivityEvents.reloadAccountEvent
    }
}
