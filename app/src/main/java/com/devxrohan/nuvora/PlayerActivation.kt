package com.devxrohan.nuvora

import androidx.compose.ui.input.key.Key

internal fun Key.activatesPlayerControl(): Boolean =
    this == Key.DirectionCenter || this == Key.Enter || this == Key.Spacebar || this == Key.ButtonA ||
        this == Key.NumPadEnter
