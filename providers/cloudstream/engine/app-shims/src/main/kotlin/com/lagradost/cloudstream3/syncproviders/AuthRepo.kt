// SPDX-License-Identifier: GPL-3.0-only
package com.lagradost.cloudstream3.syncproviders

/** General-purpose repo */
class PlainAuthRepo(api: AuthAPI) : AuthRepo(api)

/**
 * A service with the app's accounts on it. Nuvora signs nobody in to the upstream host's services,
 * so plugins see what the upstream host shows a person who never signed in.
 */
abstract class AuthRepo(open val api: AuthAPI) {
    val idPrefix get() = api.idPrefix
    val name get() = api.name
    val icon get() = api.icon
    val requiresLogin get() = api.requiresLogin
    val createAccountUrl get() = api.createAccountUrl
    val isAvailable get() = !api.requiresLogin || authUser() != null

    fun authData(): AuthData? = null

    fun authToken(): AuthToken? = authData()?.token

    fun authUser(): AuthUser? = authData()?.user
}
