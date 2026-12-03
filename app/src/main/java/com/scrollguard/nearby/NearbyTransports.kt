package com.scrollguard.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/**
 * A nearby transport: the child [serve]s, the parent [connect]s. Every transport only moves
 * bytes; authentication and encryption are always [NearbySession]'s job.
 */
interface NearbyTransport {
    val kind: TransportKind
    /** True when the radio/network and runtime permissions needed right now are available. */
    fun isAvailable(context: Context): Boolean
    /** Child: accept connections, handing each [Link] to [onLink] on a background thread. */
    fun serve(context: Context, pairingId: String, onLink: (Link) -> Unit): Closeable?
    /** Parent: find and connect to the paired child, or null if it is not reachable now. */
    suspend fun connect(context: Context, pairingId: String, timeoutMs: Long): Link?
}

private class SocketLink(private val s: Socket, override val kind: TransportKind) : Link {
    override val input get() = s.getInputStream()
    override val output get() = s.getOutputStream()
    override val description = "${kind.name} ${s.inetAddress?.hostAddress}"
    override fun close() = s.close()
}

private class BtLink(private val s: BluetoothSocket) : Link {
    override val kind = TransportKind.BLUETOOTH
    override val input get() = s.inputStream
    override val output get() = s.outputStream
    override val description = "BLUETOOTH"
    override fun close() = s.close()
}

/**
 * IP transport discovered with DNS-SD (NSD): same Wi-Fi router, a phone's mobile hotspot (no
 * mobile data needed), or a local-only hotspot — any network on which both phones have an IP
 * address. The service name carries only the non-secret pairing id prefix.
 */
object LanTransport : NearbyTransport {
    private const val TAG = "LanTransport"
    private const val SERVICE_TYPE = "_minutemine._tcp."
    override val kind = TransportKind.LAN

    private fun serviceName(pairingId: String) = "mm-" + pairingId.take(12)

    override fun isAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } || isHotspotHost(context)
    }

    /** A phone hosting a hotspot has no Wi-Fi client network, but its peers can still reach it. */
    @SuppressLint("PrivateApi")
    private fun isHotspotHost(context: Context): Boolean = runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wm.javaClass.getMethod("isWifiApEnabled").invoke(wm) as Boolean
    }.getOrDefault(false)

    override fun serve(context: Context, pairingId: String, onLink: (Link) -> Unit): Closeable {
        val server = ServerSocket(0)
        Log.i(TAG, "listening on port ${server.localPort}")
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { Log.i(TAG, "advertised ${info.serviceName}") }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { Log.w(TAG, "advertise failed $code") }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
        }
        runCatching {
            nsd.registerService(NsdServiceInfo().apply {
                serviceName = serviceName(pairingId); serviceType = SERVICE_TYPE; port = server.localPort
            }, NsdManager.PROTOCOL_DNS_SD, reg)
        }.onFailure { Log.w(TAG, "NSD registration unavailable", it) }
        thread(name = "mm-lan-accept", isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.soTimeout = 15_000
                thread(name = "mm-lan-session", isDaemon = true) { runCatching { onLink(SocketLink(s, kind)) }; runCatching { s.close() } }
            }
        }
        return Closeable {
            runCatching { nsd.unregisterService(reg) }
            runCatching { server.close() }
        }
    }

    override suspend fun connect(context: Context, pairingId: String, timeoutMs: Long): Link? {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val wanted = serviceName(pairingId)
        val found = CompletableDeferred<NsdServiceInfo>()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("mm-nsd").apply { setReferenceCounted(false); runCatching { acquire() } }
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) { found.completeExceptionally(IllegalStateException("discovery $code")) }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            @Suppress("DEPRECATION")
            override fun onServiceFound(info: NsdServiceInfo) {
                if (!info.serviceName.startsWith(wanted)) return
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "resolve failed $code") }
                    override fun onServiceResolved(i: NsdServiceInfo) { found.complete(i) }
                })
            }
        }
        return try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
            val info = withTimeoutOrNull(timeoutMs) { runCatching { found.await() }.getOrNull() } ?: return null
            @Suppress("DEPRECATION") val host = info.host ?: return null
            val s = Socket()
            s.connect(InetSocketAddress(host, info.port), 5_000)
            s.soTimeout = 15_000
            SocketLink(s, kind)
        } catch (e: Exception) {
            Log.w(TAG, "LAN connect failed", e); null
        } finally {
            runCatching { nsd.stopServiceDiscovery(discovery) }
            runCatching { lock.release() }
        }
    }
}

/**
 * Bluetooth Classic RFCOMM. Uses an *insecure* RFCOMM socket deliberately: no OS-level pairing
 * dialog is needed because the link is authenticated and encrypted end-to-end by
 * [NearbySession]. The parent tries the phones already known to Bluetooth (bonded devices);
 * only the one holding the pairing secret completes the handshake.
 */
object BluetoothTransport : NearbyTransport {
    private const val TAG = "BluetoothTransport"
    private val SERVICE_UUID: UUID = UUID.fromString("6d696e75-7465-4d69-6e65-4e6561726279")
    override val kind = TransportKind.BLUETOOTH

    private fun hasConnectPermission(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun adapter(context: Context) =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    override fun isAvailable(context: Context): Boolean =
        hasConnectPermission(context) && adapter(context)?.isEnabled == true

    @SuppressLint("MissingPermission") // checked by isAvailable
    override fun serve(context: Context, pairingId: String, onLink: (Link) -> Unit): Closeable? {
        if (!isAvailable(context)) return null
        val server: BluetoothServerSocket = runCatching {
            adapter(context)!!.listenUsingInsecureRfcommWithServiceRecord("MinuteMine", SERVICE_UUID)
        }.getOrElse { Log.w(TAG, "RFCOMM listen failed", it); return null }
        thread(name = "mm-bt-accept", isDaemon = true) {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(name = "mm-bt-session", isDaemon = true) { runCatching { onLink(BtLink(s)) }; runCatching { s.close() } }
            }
        }
        return Closeable { runCatching { server.close() } }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(context: Context, pairingId: String, timeoutMs: Long): Link? {
        if (!isAvailable(context)) return null
        val a = adapter(context) ?: return null
        runCatching { a.cancelDiscovery() }
        val deadline = System.currentTimeMillis() + timeoutMs
        for (device in a.bondedDevices.orEmpty()) {
            if (System.currentTimeMillis() > deadline) break
            val s = runCatching { device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID) }.getOrNull() ?: continue
            if (runCatching { s.connect() }.isSuccess) return BtLink(s)
            runCatching { s.close() }
        }
        return null
    }
}
