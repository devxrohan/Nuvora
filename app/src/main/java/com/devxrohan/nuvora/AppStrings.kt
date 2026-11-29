package com.devxrohan.nuvora

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalResources

internal val LocalAppResources = compositionLocalOf<Resources?> { null }

@Composable
internal fun appStringResource(@StringRes id: Int): String =
    (LocalAppResources.current ?: LocalResources.current).getString(id)

@Composable
internal fun appStringResource(@StringRes id: Int, vararg args: Any): String =
    (LocalAppResources.current ?: LocalResources.current).getString(id, *args)

@Composable
internal fun appPluralStringResource(@PluralsRes id: Int, quantity: Int, vararg args: Any): String =
    (LocalAppResources.current ?: LocalResources.current).getQuantityString(id, quantity, *args)
