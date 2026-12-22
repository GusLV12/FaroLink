package com.farolink.app

/** Pure zoom rules, kept apart from CameraX so they can be unit tested. */
internal fun isValidZoomRange(min: Float, max: Float): Boolean = min.isFinite() && max.isFinite() && min > 0f && max >= min

/** Returns the value limited to the camera range, or null when the input is not a finite number. */
internal fun clampZoom(value: Float, min: Float, max: Float): Float? = if (value.isFinite()) value.coerceIn(min, max) else null

/** Centered sensor area for a digital zoom, for cameras without a zoom ratio control. */
internal data class ZoomCrop(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal fun zoomCrop(width: Int, height: Int, ratio: Float): ZoomCrop {
    require(width > 0 && height > 0 && ratio.isFinite() && ratio >= 1f)
    val cropWidth = (width / ratio).toInt().coerceAtLeast(1)
    val cropHeight = (height / ratio).toInt().coerceAtLeast(1)
    val left = (width - cropWidth) / 2
    val top = (height - cropHeight) / 2
    return ZoomCrop(left, top, left + cropWidth, top + cropHeight)
}
