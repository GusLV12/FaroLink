package com.farolink.app

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecList
import android.media.MediaCodecInfo
import android.util.Size
import android.util.Range
import com.farolink.protocol.VideoProfile

/** Advertised candidates only: binding all use cases remains the final compatibility check. */
object CameraProfileDiscovery {
    fun encoderFor(profile: VideoProfile, surface: Boolean = false) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { encoder ->
        encoder.isEncoder && encoder.supportedTypes.any { it.equals("video/avc", true) } &&
            !encoder.name.startsWith("OMX.google.", true) && !encoder.name.startsWith("c2.android.", true) &&
            runCatching {
                val capabilities = encoder.getCapabilitiesForType("video/avc")
                capabilities.videoCapabilities?.areSizeAndRateSupported(profile.width, profile.height, profile.fps.toDouble()) == true &&
                    (!surface || MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in capabilities.colorFormats)
            }.getOrDefault(false)
    }
    fun candidates(context: Context, facing: CameraFacing): List<VideoProfile> {
        val manager = context.getSystemService(CameraManager::class.java)
        val lens = if (facing == CameraFacing.FRONT) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val characteristics = manager.cameraIdList.asSequence().map(manager::getCameraCharacteristics)
            .firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == lens } ?: return emptyList()
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)?.toSet().orEmpty()
        val aeRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        return VideoProfile.SUPPORTED_SIZES.flatMap { (width, height) ->
            val size = Size(width, height)
            if (size !in sizes) return@flatMap emptyList()
            val minDuration = runCatching { map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size) }.getOrDefault(0L)
            VideoProfile.SUPPORTED_RATES.mapNotNull { fps ->
                val sensorCanReach = minDuration > 0 && minDuration <= 1_000_000_000L / fps && aeRanges.any { it.upper == fps }
                val codecCanEncode = encoderFor(VideoProfile(width, height, fps)) != null
                if (sensorCanReach && codecCanEncode) VideoProfile(width, height, fps) else null
            }
        }.sortedWith(compareBy<VideoProfile> { it.width * it.height }.thenBy { it.fps })
    }
    fun targetRange(context: Context, facing: CameraFacing, fps: Int): Range<Int>? {
        val manager = context.getSystemService(CameraManager::class.java)
        val lens = if (facing == CameraFacing.FRONT) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val characteristics = manager.cameraIdList.asSequence().map(manager::getCameraCharacteristics)
            .firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == lens } ?: return null
        return characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            .filter { it.upper == fps }.maxByOrNull { it.lower }
    }
}
