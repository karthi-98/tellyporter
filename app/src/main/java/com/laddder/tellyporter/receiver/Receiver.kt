package com.laddder.tellyporter.receiver

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.laddder.tellyporter.settings.MirrorConfig
import com.laddder.tellyporter.settings.MirrorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

enum class Phase { Starting, Ready, Connecting, Mirroring, Error }

data class ReceiverState(
    val phase: Phase = Phase.Starting,
    val deviceName: String = "",
    val ipAddress: String? = null,
    val port: Int = 0,
    /** Names the TV is announced under, by service type (for Diagnostics). */
    val announced: Map<String, String> = emptyMap(),
    val clientName: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val pin: String? = null,
    val error: String? = null,
    /** One-line message shown briefly on the Ready screen, e.g. after a dropped connection. */
    val notice: String? = null,
)

data class LogLine(val time: String, val level: Int, val tag: String, val message: String) {
    companion object {
        const val INFO = 1
        const val WARN = 2
        const val ERROR = 3
    }
}

/**
 * Owns the native AirPlay receiver: starts and stops it, publishes its services and
 * exposes everything the UI needs as [StateFlow]s.
 */
class Receiver(private val context: Context, private val settings: MirrorSettings) : NativeBridge.Listener {

    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tellyporter-receiver") }
    private val advertiser = ServiceAdvertiser(
        context,
        onRegistered = ::onAnnounced,
        onFailed = ::onAnnounceFailed,
        log = { appendLog(LogLine.INFO, "Wi-Fi", it) },
    )
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var announceTimeout: ScheduledFuture<*>? = null
    private val announcedServices = mutableSetOf<Int>()

    @Volatile
    private var running = false
    private var runningConfig: MirrorConfig? = null

    /** True between start() and stop(): the receiver should be up whenever there is a network. */
    private var wanted = false
    /** The network + IPv4 address the receiver was announced on, e.g. "102/192.168.1.20". */
    private var announcedOn: String? = null
    private var networkCheck: ScheduledFuture<*>? = null
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    init {
        // Re-announce after Wi-Fi reconnects or the TV gets a new address; otherwise the
        // iPhone keeps looking for the TV on the old network and never finds it.
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleNetworkCheck()
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = scheduleNetworkCheck()
            override fun onLost(network: Network) = scheduleNetworkCheck()
        })
    }

    private val _state = MutableStateFlow(ReceiverState())
    val state: StateFlow<ReceiverState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<LogLine>>(emptyList())
    val log: StateFlow<List<LogLine>> = _log.asStateFlow()

    /** Called when an iPhone starts connecting, so the service can bring the app forward. */
    var onSessionStarting: (() -> Unit)? = null

    fun start() = worker.execute {
        wanted = true
        startBlocking()
    }

    fun stop() = worker.execute {
        wanted = false
        stopBlocking()
    }

    /** Adds a warning to the Diagnostics log. */
    fun note(message: String) = appendLog(LogLine.WARN, "Receiver", message)

    /** Network events come in bursts; act once things have settled. */
    private fun scheduleNetworkCheck() = worker.execute {
        networkCheck?.cancel(false)
        networkCheck = worker.schedule(::checkNetwork, 2, TimeUnit.SECONDS)
    }

    private fun checkNetwork() {
        if (!wanted) return
        val key = networkKey()
        if (key == null) {
            if (running) appendLog(LogLine.WARN, "Wi-Fi", "Disconnected; waiting for Wi-Fi")
            return
        }
        val phase = _state.value.phase
        if (running && key == announcedOn) return
        if (!running && phase != Phase.Error && phase != Phase.Starting) return
        appendLog(LogLine.INFO, "Wi-Fi", "Network changed; announcing the TV again")
        stopBlocking()
        startBlocking()
    }

    private fun networkKey(): String? = runCatching {
        val network = connectivity.activeNetwork ?: return null
        val ip = localIp() ?: return null
        "$network/$ip"
    }.getOrNull()

    /** Applies settings: restarts only when something the iPhone sees has changed. */
    fun applySettings(config: MirrorConfig) = worker.execute {
        val current = runningConfig ?: return@execute
        runCatching { NativeBridge.nativeSetAudioEnabled(config.audio) }
        val needsRestart = current.deviceName != config.deviceName ||
            current.resolution != config.resolution ||
            current.fps != config.fps ||
            current.requirePin != config.requirePin
        if (running && needsRestart && _state.value.phase != Phase.Mirroring) {
            appendLog(LogLine.INFO, "Settings", "Restarting with new settings")
            stopBlocking()
            startBlocking()
        } else {
            runningConfig = current.copy(audio = config.audio, startOnBoot = config.startOnBoot)
        }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    private fun startBlocking() {
        if (running) return
        val config = settings.state.value
        val ip = localIp()
        _state.update {
            ReceiverState(phase = Phase.Starting, deviceName = config.deviceName, ipAddress = ip)
        }
        appendLog(LogLine.INFO, "Receiver", "Starting \"${config.deviceName}\" on ${ip ?: "no network"}")
        acquireLocks()
        announcedServices.clear()

        val port = try {
            NativeBridge.listener = this
            val files = context.filesDir
            NativeBridge.nativeStart(
                name = config.deviceName,
                deviceId = settings.deviceId,
                keyFile = File(files, "airplay_key.pem").absolutePath,
                clientsFile = File(files, "paired_clients.txt").absolutePath,
                width = config.resolution.width,
                height = config.resolution.height,
                fps = config.fps,
                requirePin = config.requirePin,
            )
        } catch (t: Throwable) {
            // UnsatisfiedLinkError etc.: show it on the TV instead of crashing silently.
            Log.e(TAG, "native start crashed", t)
            fail("The receiver could not load on this TV: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        if (port <= 0) {
            fail("Could not start the receiver (code $port).")
            return
        }
        runCatching { NativeBridge.nativeSetAudioEnabled(config.audio) }
        running = true
        runningConfig = config
        announcedOn = networkKey()
        _state.update { it.copy(port = port) }
        // Stays "Starting" until both services are announced on Wi-Fi.
        announceTimeout = worker.schedule({
            if (running && _state.value.phase == Phase.Starting) {
                fail("This TV could not announce itself on Wi-Fi. Check that it is connected, then try again.")
            }
        }, 15, TimeUnit.SECONDS)
    }

    private fun fail(message: String) {
        appendLog(LogLine.ERROR, "Receiver", message)
        if (running) stopBlocking() else releaseLocks()
        _state.update { it.copy(phase = Phase.Error, error = message) }
    }

    private fun stopBlocking() {
        announceTimeout?.cancel(false)
        announceTimeout = null
        if (!running) return
        runCatching { NativeBridge.nativeStop() }
        advertiser.unregisterAll()
        releaseLocks()
        running = false
        runningConfig = null
        announcedOn = null
        announcedServices.clear()
        _state.update { ReceiverState(phase = Phase.Starting, deviceName = it.deviceName, ipAddress = it.ipAddress) }
        appendLog(LogLine.INFO, "Receiver", "Stopped")
    }

    private fun onAnnounced(service: Int, publishedName: String) = worker.execute {
        if (!running) return@execute
        announcedServices += service
        _state.update { it.copy(announced = it.announced + (ServiceAdvertiser.typeOf(service) to publishedName)) }
        if (announcedServices.containsAll(listOf(NativeBridge.SERVICE_RAOP, NativeBridge.SERVICE_AIRPLAY)) &&
            _state.value.phase == Phase.Starting
        ) {
            announceTimeout?.cancel(false)
            _state.update { it.copy(phase = Phase.Ready, ipAddress = localIp()) }
            appendLog(LogLine.INFO, "Receiver", "Ready on port ${_state.value.port}")
        }
    }

    private fun onAnnounceFailed(service: Int, errorCode: Int) = worker.execute {
        if (running) fail("This TV could not announce itself on Wi-Fi (error $errorCode).")
    }

    private fun acquireLocks() {
        if (multicastLock == null) {
            multicastLock = wifi.createMulticastLock("tellyporter-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock == null) {
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wifi.createWifiLock(mode, "tellyporter-stream").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        multicastLock?.takeIf { it.isHeld }?.release()
        multicastLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }

    private fun localIp(): String? = runCatching {
        val props = connectivity.getLinkProperties(connectivity.activeNetwork) ?: return null
        props.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address }?.hostAddress
    }.getOrNull()

    private fun appendLog(level: Int, tag: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _log.update { (it + LogLine(time, level, tag, message)).takeLast(MAX_LOG) }
    }

    // ---- NativeBridge.Listener (native threads) ---------------------------------------

    override fun onRegisterService(service: Int, name: String, port: Int, txt: Map<String, String>) {
        advertiser.register(service, name, port, txt)
    }

    override fun onUnregisterService(service: Int) {
        advertiser.unregister(service)
    }

    override fun onClientConnecting(name: String, model: String) {
        appendLog(LogLine.INFO, "Receiver", "${name.ifBlank { "iPhone" }} ($model) is connecting")
        _state.update {
            if (it.phase == Phase.Mirroring) it
            else it.copy(phase = Phase.Connecting, clientName = name.ifBlank { "iPhone" }, notice = null)
        }
        onSessionStarting?.invoke()
    }

    override fun onConnectionCount(count: Int) {
        if (count == 0) {
            _state.update {
                if (it.phase == Phase.Starting || it.phase == Phase.Error) it
                else it.copy(phase = Phase.Ready, clientName = null, pin = null, videoWidth = 0, videoHeight = 0)
            }
        }
    }

    override fun onMirrorStarted(width: Int, height: Int) {
        _state.update {
            it.copy(
                phase = Phase.Mirroring,
                pin = null,
                videoWidth = if (width > 0) width else it.videoWidth,
                videoHeight = if (height > 0) height else it.videoHeight,
            )
        }
        onSessionStarting?.invoke()
    }

    override fun onMirrorStopped() {
        appendLog(LogLine.INFO, "Receiver", "Mirroring stopped")
        _state.update {
            if (it.phase == Phase.Mirroring) it.copy(phase = Phase.Ready, videoWidth = 0, videoHeight = 0)
            else it
        }
    }

    override fun onVideoSize(width: Int, height: Int) {
        _state.update { it.copy(videoWidth = width, videoHeight = height) }
    }

    override fun onShowPin(pin: String) {
        _state.update { it.copy(pin = pin) }
        onSessionStarting?.invoke()
    }

    override fun onConnectionLost() {
        _state.update {
            it.copy(
                phase = Phase.Ready, clientName = null, pin = null, videoWidth = 0, videoHeight = 0,
                notice = "Connection lost. Ready for a new connection.",
            )
        }
    }

    override fun onLog(level: Int, tag: String, message: String) {
        appendLog(level, tag, message)
    }

    private companion object {
        const val TAG = "TellyPorter.Receiver"
        const val MAX_LOG = 80
    }
}
