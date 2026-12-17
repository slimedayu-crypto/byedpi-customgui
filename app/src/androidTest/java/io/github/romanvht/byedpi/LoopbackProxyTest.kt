package io.github.romanvht.byedpi

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.romanvht.byedpi.core.ByeDpiProxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Run the packaged JNI library on the device without starting VPN or contacting any website. */
@RunWith(AndroidJUnit4::class)
class LoopbackProxyTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private fun listener() = ServerSocket(0, 8, loopback).apply { soTimeout = 3000 }

    private fun connect(port: Int): Socket {
        val address = InetSocketAddress(loopback, port)
        repeat(100) {
            val socket = Socket()
            try {
                socket.connect(address, 800)
                socket.soTimeout = 3000
                socket.tcpNoDelay = true
                return socket
            } catch (_: ConnectException) {
                socket.close()
                SystemClock.sleep(30)
            }
        }
        error("Local proxy did not start")
    }

    private fun Socket.readBytes(count: Int): ByteArray =
        ByteArray(count).also { DataInputStream(getInputStream()).readFully(it) }

    private fun assertTraffic(client: Socket, server: ServerSocket) {
        server.accept().use { peer ->
            peer.soTimeout = 3000
            client.getOutputStream().write(42)
            assertEquals(42, peer.getInputStream().read())
            peer.getOutputStream().write(43)
            assertEquals(43, client.getInputStream().read())
        }
    }

    @Test fun partialHandshakesAndBidirectionalTraffic() {
        val proxy = ByeDpiProxy()
        listener().use { target ->
            val port = listener().use { it.localPort }
            val engine = thread(name = "proxy-test", isDaemon = true) {
                proxy.startProxy(arrayOf("ciadpi", "--ip", "socks://127.0.0.1", "--ip", "http://127.0.0.1",
                    "--port", port.toString(), "--no-ipv6", "--conn-ip", "0.0.0.0"))
            }
            try {
                connect(port).use { client ->
                    val out = client.getOutputStream()
                    out.write(5)
                    SystemClock.sleep(45)
                    out.write(byteArrayOf(1, 0))
                    assertArrayEquals(byteArrayOf(5, 0), client.readBytes(2))
                    out.write(byteArrayOf(5, 1, 0, 3, 9))
                    SystemClock.sleep(45)
                    out.write("localhost".toByteArray())
                    out.write(byteArrayOf((target.localPort shr 8).toByte(), target.localPort.toByte()))
                    assertArrayEquals(byteArrayOf(5, 0), client.readBytes(10).copyOf(2))
                    assertTraffic(client, target)
                }
                connect(port).use { client ->
                    val host = "127.0.0.1:${target.localPort}"
                    client.getOutputStream().write("CON".toByteArray())
                    SystemClock.sleep(45)
                    client.getOutputStream().write("NECT $host HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
                    assertEquals("HTTP/1.1 200 OK\r\n\r\n", String(client.readBytes(19)))
                    assertTraffic(client, target)
                }
            } finally {
                proxy.stopProxy()
                engine.join(3000)
            }
            assertFalse("Proxy did not stop", engine.isAlive)
        }
    }
}
