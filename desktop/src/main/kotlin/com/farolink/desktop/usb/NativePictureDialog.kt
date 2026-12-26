package com.farolink.desktop.usb

import java.nio.file.Path

/** The file explorer of Windows, to choose a picture. */
internal object NativePictureDialog {
    /** Waits for the user, so it must not run on the thread of the window. Null if nothing was chosen. */
    fun pick(): Path? { NativeLibraries.load(); return open()?.let(Path::of) }
    private external fun open(): String?
}
