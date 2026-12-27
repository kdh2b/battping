package top.kdh2b.battping

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 화면에 보여 줄 서버 상태(서비스와 화면이 같은 프로세스). */
object ServerState {
    @Volatile var running = false
    @Volatile var port = 0
    @Volatile var error: String? = null
    @Volatile var requests = 0L
    @Volatile var lastAt = 0L
    @Volatile var lastFrom: String? = null
    @Volatile var startedAt = 0L
}

/** 0.0.0.0:port 에서 받는 작은 서버. 연결마다 요청 하나 → 응답 → 닫기. */
class PingServer(private val ctx: Context, private val port: Int, private val version: String) {
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    @Volatile private var stopping = false
    private val pool = ThreadPoolExecutor(2, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(16))

    fun start() {
        stopping = false
        thread = Thread({ loop() }, "battping-accept").apply { isDaemon = true; start() }
    }

    fun stop() {
        stopping = true
        try { server?.close() } catch (_: Exception) {}
        thread?.interrupt()
        pool.shutdownNow()
        ServerState.running = false
    }

    private fun loop() {
        while (!stopping) {
            try {
                ServerSocket().use { ss ->
                    ss.reuseAddress = true
                    ss.bind(InetSocketAddress(port), 16)
                    server = ss
                    ServerState.running = true; ServerState.port = port; ServerState.error = null; ServerState.startedAt = System.currentTimeMillis()
                    while (!stopping) {
                        val s = ss.accept()
                        try { pool.execute { handle(s) } } catch (_: Exception) { closeQuietly(s) }
                    }
                }
            } catch (e: Exception) {
                ServerState.running = false
                if (stopping) break
                ServerState.error = "포트 $port 열기 실패: ${e.message} — 30초 뒤 다시"
                try { Thread.sleep(30_000) } catch (_: InterruptedException) { break }
            }
        }
        ServerState.running = false
    }

    private fun handle(s: Socket) {
        try {
            s.soTimeout = 5000
            s.tcpNoDelay = true
            val input = s.getInputStream()
            val head = readHead(input) ?: run {
                s.getOutputStream().write(PingHttp.Response(400, "{\"error\":\"bad request\"}").bytes()); return
            }
            val len = PingHttp.contentLength(head)
            if (len in 1..PingHttp.MAX_BODY_BYTES) drain(input, len)   // 본문은 쓰지 않지만 읽어 둬야 닫을 때 RST 가 안 난다
            val resp = PingHttp.respond(head, BatteryReader.read(ctx), version)
            s.getOutputStream().apply { write(resp.bytes()); flush() }
            if (resp.code == 200) {
                ServerState.requests++
                ServerState.lastAt = System.currentTimeMillis()
                ServerState.lastFrom = s.inetAddress?.hostAddress
            }
            try { s.shutdownOutput() } catch (_: Exception) {}
        } catch (_: Exception) {
        } finally { closeQuietly(s) }
    }

    /** 빈 줄(\r\n\r\n)까지. 너무 길거나 끊기면 null. */
    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var m = 0   // \r\n\r\n 맞춘 길이
        while (buf.size() < PingHttp.MAX_HEAD_BYTES) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            m = when {
                (m == 0 || m == 2) && b == '\r'.code -> m + 1
                (m == 1 || m == 3) && b == '\n'.code -> m + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (m == 4) return buf.toString("ISO-8859-1").dropLast(4)
        }
        return null
    }

    private fun drain(input: InputStream, n: Int) {
        var left = n; val tmp = ByteArray(1024)
        while (left > 0) { val r = input.read(tmp, 0, minOf(tmp.size, left)); if (r < 0) break; left -= r }
    }

    private fun closeQuietly(s: Socket) { try { s.close() } catch (_: Exception) {} }
}
