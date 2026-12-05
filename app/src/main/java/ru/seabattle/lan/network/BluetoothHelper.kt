package ru.seabattle.lan.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import java.util.UUID

class BluetoothHelper {
    companion object {
        val APP_UUID: UUID = UUID.fromString("8a9e4c10-5b2e-4f8a-9c3d-1e7b2a4d6f80")
        const val SERVICE_NAME = "SeaBattleBT"
    }

    private var serverSocket: BluetoothServerSocket? = null
    private var connectingSocket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    fun startHost(
        adapter: BluetoothAdapter,
        deviceName: String,
        listener: TransportListener
    ) {
        stopPending()
        Thread {
            try {
                val srv = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, APP_UUID)
                serverSocket = srv
                val clientSocket = srv.accept()
                try {
                    srv.close()
                } catch (_: Exception) {
                }
                serverSocket = null

                val transport = StreamTransport(
                    label = "Bluetooth",
                    inputStream = clientSocket.inputStream,
                    outputStream = clientSocket.outputStream,
                    closeable = clientSocket,
                    listener = listener
                )
                listener.onConnected(transport, isHost = true)
                transport.startReading()
                transport.send(NetMessage.Hello(deviceName))
            } catch (e: Exception) {
                if (serverSocket != null) {
                    listener.onError("Ошибка Bluetooth сервера: ${e.localizedMessage}")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(
        adapter: BluetoothAdapter,
        device: BluetoothDevice,
        deviceName: String,
        listener: TransportListener
    ) {
        stopPending()
        Thread {
            try {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
                val socket = device.createRfcommSocketToServiceRecord(APP_UUID)
                connectingSocket = socket
                socket.connect()
                connectingSocket = null

                val transport = StreamTransport(
                    label = "Bluetooth",
                    inputStream = socket.inputStream,
                    outputStream = socket.outputStream,
                    closeable = socket,
                    listener = listener
                )
                listener.onConnected(transport, isHost = false)
                transport.startReading()
                transport.send(NetMessage.Hello(deviceName))
            } catch (e: Exception) {
                try {
                    connectingSocket?.close()
                } catch (_: Exception) {
                }
                connectingSocket = null
                listener.onError("Не удалось подключиться по Bluetooth. Убедитесь, что на втором телефоне нажато «Создать игру».")
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stopPending() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            connectingSocket?.close()
        } catch (_: Exception) {
        }
        connectingSocket = null
    }
}
