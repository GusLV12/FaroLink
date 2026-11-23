package com.farolink.app.ui

/** TextureView already applies the sensor orientation; only display rotation is applied afterwards. */
internal fun previewFit(viewWidth: Int, viewHeight: Int, frameWidth: Int, frameHeight: Int, sensorRotation: Int, displayRotation: Int): Pair<Float, Float> {
    require(viewWidth > 0 && viewHeight > 0 && frameWidth > 0 && frameHeight > 0)
    require(sensorRotation in setOf(0, 90, 180, 270) && displayRotation in setOf(0, 90, 180, 270))
    val swapped = (sensorRotation + displayRotation) % 180 != 0
    val sensorSwapped = sensorRotation % 180 != 0
    val sourceWidth = if (sensorSwapped == swapped) frameHeight else frameWidth
    val sourceHeight = if (sensorSwapped == swapped) frameWidth else frameHeight
    val scaleX = viewWidth.toFloat() / sourceWidth
    val scaleY = viewHeight.toFloat() / sourceHeight
    val fit = minOf(scaleX, scaleY)
    return if (swapped) (fit / scaleX) to (fit / scaleY)
    else (viewHeight.toFloat() / viewWidth / scaleY * fit) to (viewWidth.toFloat() / viewHeight / scaleX * fit)
}
