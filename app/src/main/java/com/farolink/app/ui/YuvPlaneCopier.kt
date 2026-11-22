package com.farolink.app.ui

import java.nio.ByteBuffer

/** Copies a YUV plane while preserving the other component of interleaved chroma. */
internal object YuvPlaneCopier {
    fun copy(source: ByteBuffer, sourceRow: Int, sourcePixel: Int, target: ByteBuffer, targetRow: Int, targetPixel: Int, width: Int, height: Int) {
        require(width > 0 && height > 0 && sourcePixel > 0 && targetPixel > 0)
        val sourceSpan = (width - 1L) * sourcePixel + 1
        val targetSpan = (width - 1L) * targetPixel + 1
        require(sourceSpan <= sourceRow && targetSpan <= targetRow && !target.isReadOnly)
        require(source.position().toLong() + (height - 1L) * sourceRow + sourceSpan <= source.limit())
        require(target.position().toLong() + (height - 1L) * targetRow + targetSpan <= target.limit())
        val from = source.duplicate()
        val to = target.duplicate()
        val fromStart = from.position()
        val toStart = to.position()
        val sourceBytes = ByteArray(sourceSpan.toInt())
        val targetBytes = ByteArray(targetSpan.toInt())
        repeat(height) { y ->
            from.position(fromStart + y * sourceRow)
            from.get(sourceBytes)
            to.position(toStart + y * targetRow)
            if (targetPixel != 1) { to.get(targetBytes); to.position(toStart + y * targetRow) }
            if (sourcePixel == 1 && targetPixel == 1) {
                to.put(sourceBytes)
            } else {
                repeat(width) { x -> targetBytes[x * targetPixel] = sourceBytes[x * sourcePixel] }
                to.put(targetBytes)
            }
        }
    }
}
