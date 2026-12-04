package com.laddder.tellyporter.receiver

import android.view.Surface

/**
 * JNI surface of libtellyporter (src/main/cpp/airplay_jni.c).
 *
 * The on* methods are called from native threads; [Receiver] turns them into UI state.
 * Names and signatures are looked up by JNI_OnLoad, so keep them in sync with the C side.
 */
object NativeBridge {

    interface Listener {
        fun onRegisterService(service: Int, name: String, port: Int, txt: Map<String, String>)
        fun onUnregisterService(service: Int)
        fun onClientConnecting(name: String, model: String)
        fun onConnectionCount(count: Int)
        fun onMirrorStarted(width: Int, height: Int)
        fun onMirrorStopped()
        fun onVideoSize(width: Int, height: Int)
        fun onShowPin(pin: String)
        fun onConnectionLost()
        fun onLog(level: Int, tag: String, message: String)
    }

    const val SERVICE_RAOP = 0
    const val SERVICE_AIRPLAY = 1

    @Volatile
    var listener: Listener? = null

    init {
        System.loadLibrary("tellyporter")
    }

    /** Returns the AirPlay TCP port, or a negative error code. */
    @JvmStatic
    external fun nativeStart(
        name: String,
        deviceId: String,
        keyFile: String,
        clientsFile: String,
        width: Int,
        height: Int,
        fps: Int,
        requirePin: Boolean,
    ): Int

    @JvmStatic
    external fun nativeStop()

    @JvmStatic
    external fun nativeSetSurface(surface: Surface?)

    @JvmStatic
    external fun nativeSetAudioEnabled(enabled: Boolean)

    // ---- called from native code ------------------------------------------------------

    @JvmStatic
    fun onRegisterService(service: Int, name: String, port: Int, keys: Array<String>, values: Array<String>) {
        listener?.onRegisterService(service, name, port, keys.zip(values).toMap())
    }

    @JvmStatic
    fun onUnregisterService(service: Int) {
        listener?.onUnregisterService(service)
    }

    @JvmStatic
    fun onClientConnecting(name: String, model: String) {
        listener?.onClientConnecting(name, model)
    }

    @JvmStatic
    fun onConnectionCount(count: Int) {
        listener?.onConnectionCount(count)
    }

    @JvmStatic
    fun onMirrorStarted(width: Int, height: Int) {
        listener?.onMirrorStarted(width, height)
    }

    @JvmStatic
    fun onMirrorStopped() {
        listener?.onMirrorStopped()
    }

    @JvmStatic
    fun onVideoSize(width: Int, height: Int) {
        listener?.onVideoSize(width, height)
    }

    @JvmStatic
    fun onShowPin(pin: String) {
        listener?.onShowPin(pin)
    }

    @JvmStatic
    fun onConnectionLost() {
        listener?.onConnectionLost()
    }

    @JvmStatic
    fun onLog(level: Int, tag: String, message: String) {
        listener?.onLog(level, tag, message)
    }
}
