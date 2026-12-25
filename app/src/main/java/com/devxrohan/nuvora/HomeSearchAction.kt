package com.devxrohan.nuvora

import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

@Composable
internal fun HomeSearchAction(requester: FocusRequester, restoreFocus: Boolean, onFocused: () -> Unit, open: () -> Unit) {
    val television = usesTelevisionLayout()
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            if (television) requester.requestFocus()
            onFocused()
        }
    }
    IconButton(open, modifier = Modifier.focusRequester(requester).tvIconFocus()) {
        DestinationIcon(Destination.Search, appStringResource(R.string.nuvora_search))
    }
}
