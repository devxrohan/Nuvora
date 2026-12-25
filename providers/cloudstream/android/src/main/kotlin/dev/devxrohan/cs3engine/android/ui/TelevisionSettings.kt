package dev.devxrohan.cs3engine.android.ui

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.View
import android.widget.ImageButton
import androidx.core.view.doOnLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior

internal fun View.isTelevisionWindow(): Boolean {
    val mode = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    return mode == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        context.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
}

internal fun prepareTelevisionSettings(root: View) {
    if (!root.isTelevisionWindow()) return
    val sheet = root.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
    if (sheet != null) {
        val behavior = runCatching { BottomSheetBehavior.from(sheet) }.getOrNull() ?: return
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }
    val content = sheet ?: root
    content.doOnLayout {
        val controls = arrayListOf<View>()
        content.addFocusables(controls, View.FOCUS_DOWN, View.FOCUSABLES_ALL)
        val first = controls.firstOrNull { it.isEnabled && it.isShown && it !is ImageButton }
        if (first != null && (root.findFocus() == null || root.findFocus() is ImageButton)) {
            first.requestFocus()
        }
    }
}
