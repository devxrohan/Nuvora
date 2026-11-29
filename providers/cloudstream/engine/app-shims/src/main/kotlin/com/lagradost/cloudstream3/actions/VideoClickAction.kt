// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.actions

/**
 * Something the app offers to do with a video's links, like opening them in another app. Nuvora
 * shows none of these, so plugins can register them and nothing runs them.
 */
abstract class VideoClickAction {
    /** Determines which plugin a given provider is from. This is the full path to the plugin. */
    var sourcePlugin: String? = null
}
