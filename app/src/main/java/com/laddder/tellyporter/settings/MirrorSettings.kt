package com.laddder.tellyporter.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

enum class Resolution(val width: Int, val height: Int, val label: String) {
    P1080(1920, 1080, "1080p"),
    P720(1280, 720, "720p"),
}

data class MirrorConfig(
    val deviceName: String,
    val resolution: Resolution,
    val fps: Int,
    val requirePin: Boolean,
    val audio: Boolean,
    val startOnBoot: Boolean,
)

/** Small key-value store; everything stays on the TV. */
class MirrorSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("tellyporter", Context.MODE_PRIVATE)

    private val defaultName: String = systemDeviceName(context)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<MirrorConfig> = _state.asStateFlow()

    /** Stable, locally-administered pseudo MAC used as the AirPlay device ID. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: generateDeviceId().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    /** Names offered in Settings: the TV's own name first, then a few common rooms. */
    val nameChoices: List<String>
        get() = listOf(defaultName, "Living Room TV", "Bedroom TV", "TellyPorter").distinct()

    fun update(transform: (MirrorConfig) -> MirrorConfig) {
        val next = transform(_state.value)
        prefs.edit()
            .putString(KEY_NAME, next.deviceName)
            .putString(KEY_RESOLUTION, next.resolution.name)
            .putInt(KEY_FPS, next.fps)
            .putBoolean(KEY_PIN, next.requirePin)
            .putBoolean(KEY_AUDIO, next.audio)
            .putBoolean(KEY_BOOT, next.startOnBoot)
            .apply()
        _state.value = next
    }

    private fun read() = MirrorConfig(
        deviceName = prefs.getString(KEY_NAME, null) ?: defaultName,
        resolution = prefs.getString(KEY_RESOLUTION, null)
            ?.let { runCatching { Resolution.valueOf(it) }.getOrNull() } ?: Resolution.P1080,
        fps = prefs.getInt(KEY_FPS, 30),
        requirePin = prefs.getBoolean(KEY_PIN, false),
        audio = prefs.getBoolean(KEY_AUDIO, true),
        startOnBoot = prefs.getBoolean(KEY_BOOT, false),
    )

    private fun generateDeviceId(): String {
        val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
        // Locally administered, unicast.
        bytes[0] = ((bytes[0].toInt() or 0x02) and 0xFE).toByte()
        return bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
    }

    private companion object {
        const val KEY_NAME = "device_name"
        const val KEY_RESOLUTION = "resolution"
        const val KEY_FPS = "fps"
        const val KEY_PIN = "require_pin"
        const val KEY_AUDIO = "audio"
        const val KEY_BOOT = "start_on_boot"
        const val KEY_DEVICE_ID = "device_id"

        fun systemDeviceName(context: Context): String {
            val name = runCatching {
                Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            }.getOrNull()
            return name?.takeIf { it.isNotBlank() } ?: Build.MODEL ?: "Android TV"
        }
    }
}
