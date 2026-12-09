package com.trusttomorrow.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** 테스트용 아주 작은 HTTP 서버 (java.net만 사용) */
class FakeHttpServer(private val handler: (Req) -> Res) {
    data class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String) {
        fun header(name: String) = headers[name.lowercase()]
    }
    data class Res(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    @Volatile private var running = true

    init {
        thread(isDaemon = true) {
            while (running) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(s) }; runCatching { s.close() } }
            }
        }
    }

    private fun readLine(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    private fun serve(s: Socket) {
        val input = BufferedInputStream(s.getInputStream())
        val first = readLine(input)
        if (first.isBlank()) return
        val (method, path) = first.split(" ").let { it[0] to it[1] }
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(body, read, len - read)
            if (n < 0) break
            read += n
        }
        val res = handler(Req(method, path, headers, body.decodeToString()))
        val out = res.body.toByteArray()
        val reason = when (res.status) { 200 -> "OK"; 201 -> "Created"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; else -> "Status" }
        val head = StringBuilder("HTTP/1.1 ${res.status} $reason\r\n")
        head.append("Date: Wed, 09 Dec 2026 08:00:00 GMT\r\n")
        head.append("Content-Type: application/json\r\n")
        if (res.status == 401) head.append("WWW-Authenticate: Bearer\r\n")
        res.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
        head.append("Content-Length: ${out.size}\r\nConnection: close\r\n\r\n")
        s.getOutputStream().apply { write(head.toString().toByteArray()); write(out); flush() }
    }

    fun stop() {
        running = false
        socket.close()
    }
}
