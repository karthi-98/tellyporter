package com.laddder.tellyporter.receiver

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Publishes the _airplay._tcp and _raop._tcp services through Android's own mDNS
 * responder. The TXT records come from UxPlay (see android_dnssd.c) unchanged.
 */
class ServiceAdvertiser(
    context: Context,
    private val onRegistered: (service: Int, publishedName: String) -> Unit,
    private val onFailed: (service: Int, errorCode: Int) -> Unit,
    private val log: (String) -> Unit,
) {

    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val active = mutableMapOf<Int, NsdManager.RegistrationListener>()

    @Synchronized
    fun register(service: Int, name: String, port: Int, txt: Map<String, String>) {
        unregister(service)
        val type = typeOf(service)
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = type
            setPort(port)
            txt.forEach { (key, value) ->
                runCatching { setAttribute(key, value) }
                    .onFailure { log("TXT key \"$key\" rejected: ${it.message}") }
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                log("Announced ${info.serviceName} ($type)")
                onRegistered(service, info.serviceName)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                log("Announcing $type failed (error $errorCode)")
                synchronized(this@ServiceAdvertiser) { active.remove(service) }
                onFailed(service, errorCode)
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                log("Withdrawing $type failed (error $errorCode)")
            }
        }
        active[service] = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure {
                active.remove(service)
                log("Announcing $type failed: ${it.message}")
                onFailed(service, -1)
            }
    }

    @Synchronized
    fun unregister(service: Int) {
        val listener = active.remove(service) ?: return
        runCatching { nsd.unregisterService(listener) }
    }

    @Synchronized
    fun unregisterAll() {
        active.keys.toList().forEach(::unregister)
    }

    companion object {
        fun typeOf(service: Int) = if (service == NativeBridge.SERVICE_RAOP) "_raop._tcp" else "_airplay._tcp"
    }
}
