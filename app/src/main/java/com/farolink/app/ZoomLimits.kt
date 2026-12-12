package com.farolink.app

/** Pure zoom rules, kept apart from CameraX so they can be unit tested. */
internal fun isValidZoomRange(min: Float, max: Float): Boolean = min.isFinite() && max.isFinite() && min > 0f && max >= min

/** Returns the value limited to the camera range, or null when the input is not a finite number. */
internal fun clampZoom(value: Float, min: Float, max: Float): Float? = if (value.isFinite()) value.coerceIn(min, max) else null
