package com.farolink.protocol

enum class ConnectionMode {
    SECURE_FAROLINK,
    UVC_WEBCAM,
}

sealed interface UvcCompatibility {
    data object Available : UvcCompatibility
    data class UnsupportedAndroid(val apiLevel: Int) : UvcCompatibility
}

/** Android UVC webcam is an OEM/system feature introduced for Android 14 (API 34). */
object UvcCompatibilityPolicy {
    const val MINIMUM_ANDROID_API = 34

    fun evaluate(androidApi: Int): UvcCompatibility =
        if (androidApi >= MINIMUM_ANDROID_API) UvcCompatibility.Available
        else UvcCompatibility.UnsupportedAndroid(androidApi)
}
