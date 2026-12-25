package com.devxrohan.nuvora

import androidx.compose.runtime.Composable

@Composable
internal fun PlayerGesture.displayLabel(): String = appStringResource(when (this) {
    PlayerGesture.brightness -> R.string.ui_gesture_brightness
    PlayerGesture.volume -> R.string.ui_gesture_volume
    PlayerGesture.none -> R.string.ui_gesture_none
})

@Composable
internal fun ResizeMode.displayLabel(): String = appStringResource(when (this) {
    ResizeMode.Fit -> R.string.ui_resize_fit
    ResizeMode.Zoom -> R.string.ui_resize_zoom
    ResizeMode.Stretch -> R.string.ui_resize_stretch
    ResizeMode.ForceZoom -> R.string.resize_force_zoom
})

@Composable
internal fun DecoderMode.displayLabel(): String = appStringResource(when (this) {
    DecoderMode.Automatic -> R.string.setup_auto
    DecoderMode.Hardware -> R.string.ui_decode_hardware
    DecoderMode.SoftwareThenHardware -> R.string.ui_decode_software_first
    DecoderMode.HardwareThenSoftware -> R.string.ui_decode_hardware_first
})

@Composable
internal fun QualityFilterMode.displayLabel(): String = appStringResource(when (this) {
    QualityFilterMode.any -> R.string.ui_quality_sort
    QualityFilterMode.atOrAbove -> R.string.ui_quality_at_or_above
    QualityFilterMode.atOrBelow -> R.string.ui_quality_at_or_below
})
