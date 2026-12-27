package top.kdh2b.battping

/**
 * 아주 작은 HTTP 응답기(안드로이드에 기대지 않는 순수 함수 — 단위 시험 대상).
 * SmartThings 허브의 AEB Battery 드라이버가 `POST /api/ping` 을 보내고 응답 JSON 의 `battery`(0~100 정수)만 읽는다.
 * AEB(Android EdgeBridge) 의 같은 주소를 흉내 낸다. GET 도 받아 브라우저로 확인할 수 있게 한다.
 */
object PingHttp {
    const val MAX_HEAD_BYTES = 8192
    const val MAX_BODY_BYTES = 4096

    data class Battery(val percent: Int, val charging: Boolean)
    data class Response(val code: Int, val body: String) {
        fun bytes(): ByteArray {
            val b = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $code ${reason(code)}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${b.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n"
            return head.toByteArray(Charsets.US_ASCII) + b
        }
    }

    fun reason(code: Int) = when (code) {
        200 -> "OK"; 400 -> "Bad Request"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
        413 -> "Payload Too Large"; 503 -> "Service Unavailable"; else -> "Error"
    }

    /** 요청 머리에서 Content-Length(없으면 0, 이상하면 -1). */
    fun contentLength(head: String): Int {
        for (line in head.split("\r\n").drop(1)) {
            val i = line.indexOf(':')
            if (i > 0 && line.substring(0, i).trim().equals("content-length", ignoreCase = true)) {
                return line.substring(i + 1).trim().toIntOrNull()?.takeIf { it >= 0 } ?: -1
            }
        }
        return 0
    }

    fun hasHeader(head: String, name: String) = head.split("\r\n").drop(1).any {
        val i = it.indexOf(':'); i > 0 && it.substring(0, i).trim().equals(name, ignoreCase = true)
    }

    /** head = 요청 줄부터 빈 줄 앞까지. battery = null 이면 잔량을 못 읽은 것. */
    fun respond(head: String, battery: Battery?, version: String): Response {
        val requestLine = head.substringBefore("\r\n")
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) return error(400, "bad request")
        val method = parts[0]
        val path = parts[1].substringBefore('?')
        if (path != "/api/ping") return error(404, "not found")
        if (method != "POST" && method != "GET") return error(405, "method not allowed")
        if (hasHeader(head, "transfer-encoding")) return error(400, "chunked body not supported")
        val len = contentLength(head)
        if (len < 0) return error(400, "bad content-length")
        if (len > MAX_BODY_BYTES) return error(413, "body too large")
        if (battery == null || battery.percent !in 0..100) return error(503, "battery unavailable")
        val v = version.filter { it.isLetterOrDigit() || it in ".-_" }
        return Response(200, "{\"battery\":${battery.percent},\"charging\":${battery.charging},\"bridgeVersion\":\"battping-$v\"}")
    }

    private fun error(code: Int, msg: String) = Response(code, "{\"error\":\"$msg\"}")
}
