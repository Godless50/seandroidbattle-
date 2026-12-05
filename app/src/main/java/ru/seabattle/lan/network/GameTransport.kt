package ru.seabattle.lan.network

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

interface GameTransport {
    val label: String
    fun send(message: NetMessage)
    fun close()
}

interface TransportListener {
    fun onConnected(transport: GameTransport, isHost: Boolean)
    fun onMessage(message: NetMessage)
    fun onDisconnected(reason: String)
    fun onError(error: String)
}

class StreamTransport(
    override val label: String,
    private val inputStream: InputStream,
    private val outputStream: OutputStream,
    private val closeable: Closeable,
    private val listener: TransportListener
) : GameTransport {

    private val closed = AtomicBoolean(false)
    private val writerExecutor = Executors.newSingleThreadExecutor()
    private val writer = PrintWriter(OutputStreamWriter(outputStream, Charsets.UTF_8), true)

    fun startReading() {
        Thread {
            try {
                val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
                while (!closed.get()) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.decode(line)
                    if (msg != null) {
                        listener.onMessage(msg)
                    }
                }
                if (!closed.get()) {
                    close()
                    listener.onDisconnected("Соперник отключился")
                }
            } catch (e: Exception) {
                if (!closed.get()) {
                    close()
                    listener.onDisconnected("Соединение разорвано")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    override fun send(message: NetMessage) {
        if (closed.get()) return
        val encoded = Protocol.encode(message)
        writerExecutor.execute {
            try {
                writer.println(encoded)
                writer.flush()
            } catch (_: Exception) {
                if (!closed.get()) {
                    close()
                    listener.onDisconnected("Ошибка отправки данных")
                }
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            writerExecutor.shutdownNow()
            try {
                closeable.close()
            } catch (_: Exception) {
            }
        }
    }
}
