package com.farolink.desktop.usb

import com.farolink.desktop.UvcCamera
import com.farolink.desktop.UvcCameraProvider

/** Lists the USB webcams that Windows already recognizes. It never opens them, so no camera turns on. */
object WindowsUvcCameras : UvcCameraProvider {
    override fun cameras(): List<UvcCamera> {
        NativeLibraries.load()
        return parse(NativeUsb.webcams())
    }

    fun parse(text: String): List<UvcCamera> = text.lineSequence().mapNotNull { line ->
        val id = line.substringBefore('\t', "").trim()
        if (id.isEmpty()) null else UvcCamera(id, line.substringAfter('\t').trim().ifEmpty { "Webcam sin nombre" })
    }.distinctBy { it.id }.toList()
}
