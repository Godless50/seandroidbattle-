package ru.seabattle.lan.network

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredHost(
    val name: String,
    val ip: String,
    val port: Int,
    val lastSeenMs: Long
)

class WifiManagerHelper {
    companion object {
        const val DEFAULT_TCP_PORT = 45454
        const val UDP_DISCOVERY_PORT = 45455
        private const val BEACON_PREFIX = "SEABATTLE_V1"
    }

    private var serverSocket: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private val broadcasting = AtomicBoolean(false)
    private val discovering = AtomicBoolean(false)

    fun getLocalIpAddress(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            return fallback
        } catch (_: Exception) {
            return null
        }
    }

    fun startHost(
        deviceName: String,
        onPortReady: (ip: String, port: Int) -> Unit,
        listener: TransportListener
    ) {
        stopPending()
        Thread {
            try {
                val srv = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(DEFAULT_TCP_PORT))
                    }
                } catch (_: Exception) {
                    ServerSocket(0)
                }
                serverSocket = srv
                val actualPort = srv.localPort
                val localIp = getLocalIpAddress() ?: "Неизвестен (проверьте Wi-Fi)"
                onPortReady(localIp, actualPort)

                startUdpBroadcast(deviceName, actualPort)

                val clientSocket = srv.accept()
                broadcasting.set(false)
                try {
                    srv.close()
                } catch (_: Exception) {
                }
                serverSocket = null

                clientSocket.tcpNoDelay = true
                val transport = StreamTransport(
                    label = "Wi-Fi",
                    inputStream = clientSocket.getInputStream(),
                    outputStream = clientSocket.getOutputStream(),
                    closeable = clientSocket,
                    listener = listener
                )
                listener.onConnected(transport, isHost = true)
                transport.startReading()
                transport.send(NetMessage.Hello(deviceName))
            } catch (e: Exception) {
                broadcasting.set(false)
                if (serverSocket != null) {
                    listener.onError("Не удалось создать Wi-Fi игру: ${e.localizedMessage}")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun startUdpBroadcast(deviceName: String, tcpPort: Int) {
        broadcasting.set(true)
        Thread {
            val payload = "$BEACON_PREFIX|$tcpPort|${deviceName.replace("|", " ")}".toByteArray(Charsets.UTF_8)
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                while (broadcasting.get()) {
                    val targets = mutableSetOf<InetAddress>()
                    try {
                        targets.add(InetAddress.getByName("255.255.255.255"))
                    } catch (_: Exception) {
                    }
                    try {
                        val interfaces = NetworkInterface.getNetworkInterfaces()
                        while (interfaces != null && interfaces.hasMoreElements()) {
                            val iface = interfaces.nextElement()
                            if (!iface.isUp || iface.isLoopback) continue
                            for (ifaceAddr in iface.interfaceAddresses) {
                                ifaceAddr.broadcast?.let { targets.add(it) }
                            }
                        }
                    } catch (_: Exception) {
                    }

                    for (target in targets) {
                        try {
                            val packet = DatagramPacket(payload, payload.size, target, UDP_DISCOVERY_PORT)
                            socket.send(packet)
                        } catch (_: Exception) {
                        }
                    }
                    Thread.sleep(1100)
                }
            } catch (_: Exception) {
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun startDiscovery(onHostsChanged: (List<DiscoveredHost>) -> Unit) {
        stopPending()
        discovering.set(true)
        val hosts = ConcurrentHashMap<String, DiscoveredHost>()
        Thread {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1500
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                discoverySocket = sock
                val buf = ByteArray(512)
                while (discovering.get()) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val parts = text.split("|")
                        if (parts.size >= 3 && parts[0] == BEACON_PREFIX) {
                            val port = parts[1].toIntOrNull() ?: DEFAULT_TCP_PORT
                            val name = parts[2]
                            val ip = packet.address.hostAddress ?: continue
                            hosts[ip] = DiscoveredHost(name, ip, port, System.currentTimeMillis())
                        }
                    } catch (_: Exception) {
                        // Receive timeout is expected to prune stale hosts
                    }
                    val now = System.currentTimeMillis()
                    hosts.entries.removeIf { now - it.value.lastSeenMs > 5000 }
                    onHostsChanged(hosts.values.sortedBy { it.name })
                }
            } catch (_: Exception) {
            } finally {
                try {
                    discoverySocket?.close()
                } catch (_: Exception) {
                }
                discoverySocket = null
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun connectToHost(
        ip: String,
        port: Int,
        deviceName: String,
        listener: TransportListener
    ) {
        stopPending()
        Thread {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(ip.trim(), port), 5000)
                socket.tcpNoDelay = true
                val transport = StreamTransport(
                    label = "Wi-Fi",
                    inputStream = socket.getInputStream(),
                    outputStream = socket.getOutputStream(),
                    closeable = socket,
                    listener = listener
                )
                listener.onConnected(transport, isHost = false)
                transport.startReading()
                transport.send(NetMessage.Hello(deviceName))
            } catch (e: Exception) {
                listener.onError("Не удалось подключиться к $ip:$port (${e.localizedMessage})")
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stopPending() {
        broadcasting.set(false)
        discovering.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            discoverySocket?.close()
        } catch (_: Exception) {
        }
        discoverySocket = null
    }
}
