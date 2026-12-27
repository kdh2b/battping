package top.kdh2b.battping

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PingHttp 단위 시험. SmartThings 허브 드라이버(aeb.lua)가 기대하는 응답 모양을 맞추는 게 목적.
 * 드라이버: POST /api/ping (content-length: 0, accept: application/json) → 200 →
 * JSON 의 battery(0~100 정수)를 읽는다(LuaSocket 이 만드는 머리 그대로).
 */
class PingHttpTest {

    private val battery = PingHttp.Battery(72, false)

    /** PingServer.readHead 처럼 요청줄부터 빈 줄 앞까지만 만든다. */
    private fun head(requestLine: String, vararg headers: String): String =
        if (headers.isEmpty()) requestLine
        else requestLine + "\r\n" + headers.joinToString("\r\n")

    private fun post(vararg headers: String): PingHttp.Response =
        PingHttp.respond(head("POST /api/ping HTTP/1.1", *headers), battery, "0.1.0")

    @Test
    fun postPingReturns200AndDriverReadableJson() {
        val r = post("Host: 192.168.1.23:8788", "content-length: 0", "accept: application/json")
        assertEquals(200, r.code)
        val o = JSONObject(r.body)
        assertEquals(72, o.getInt("battery"))
        assertEquals(false, o.getBoolean("charging"))
        assertTrue(o.getString("bridgeVersion").startsWith("battping-"))
        assertEquals("battping-0.1.0", o.getString("bridgeVersion"))
    }

    @Test
    fun getAndQueryStringBothReturn200() {
        assertEquals(200, PingHttp.respond(head("GET /api/ping HTTP/1.1", "Host: h"), battery, "0.1.0").code)
        assertEquals(200, PingHttp.respond(head("GET /api/ping?x=1 HTTP/1.1", "Host: h"), battery, "0.1.0").code)
        assertEquals(
            200,
            PingHttp.respond(head("POST /api/ping?x=1&y=2 HTTP/1.1", "content-length: 0"), battery, "0.1.0").code,
        )
    }

    @Test
    fun unknownPathIs404() {
        assertEquals(404, PingHttp.respond(head("POST /api/other HTTP/1.1"), battery, "0").code)
        assertEquals(404, PingHttp.respond(head("GET / HTTP/1.1"), battery, "0").code)
        assertEquals(404, PingHttp.respond(head("GET /api/pingx HTTP/1.1"), battery, "0").code)
        assertEquals(404, PingHttp.respond(head("GET /api/ping/ HTTP/1.1"), battery, "0").code)
    }

    @Test
    fun putAndDeleteAre405() {
        assertEquals(405, PingHttp.respond(head("PUT /api/ping HTTP/1.1"), battery, "0").code)
        assertEquals(405, PingHttp.respond(head("DELETE /api/ping HTTP/1.1"), battery, "0").code)
    }

    @Test
    fun malformedRequestLineIs400() {
        assertEquals(400, PingHttp.respond(head("POST /api/ping"), battery, "0").code)              // 조각 2개
        assertEquals(400, PingHttp.respond(head("POST /api/ping HTTP/2.0"), battery, "0").code)     // HTTP/2
        assertEquals(400, PingHttp.respond(head("GET /api/ping HTTP/1.1 junk"), battery, "0").code) // 조각 4개
        assertEquals(400, PingHttp.respond(head(""), battery, "0").code)                            // 빈 줄
    }

    @Test
    fun contentLengthHeaderParsing() {
        // 요청줄 + 머리 한 줄짜리로 contentLength 만 확인
        fun cl(h: String?) =
            PingHttp.contentLength("POST /api/ping HTTP/1.1" + (h?.let { "\r\n$it" } ?: ""))
        assertEquals(0, cl(null)) // 헤더 없음(GET 통과의 근거)
        assertEquals(5, cl("content-length: 5"))
        assertEquals(5, cl("CONTENT-LENGTH: 5")) // 대소문자 섞임
        assertEquals(5, cl("Content-Length: 5"))
        assertEquals(5, cl("CoNtEnT-lEnGtH: 5"))
        assertEquals(5, cl("content-length:   5   ")) // 값 앞뒤 공백
        assertEquals(5, cl("content-length : 5"))     // 이름 뒤 공백
        assertEquals(5, cl("host: 1.2.3.4:80\r\ncontent-length: 5\r\naccept: application/json"))
        assertEquals(-1, cl("content-length: -3"))          // 음수
        assertEquals(-1, cl("content-length: abc"))         // 숫자 아님
        assertEquals(-1, cl("content-length: 5.5"))         // 소수
        assertEquals(-1, cl("content-length: 9999999999"))  // Int 범위 밖
        assertEquals(5, cl("content-length: 5\r\ncontent-length: 7")) // 중복 시 첫 줄 우선(동작 문서화)
    }

    @Test
    fun badContentLengthIs400AndOversizeIs413() {
        assertEquals(400, post("content-length: -3").code)
        assertEquals(400, post("content-length: abc").code)
        assertEquals(413, post("content-length: 4097").code)  // 상한+1
        assertEquals(413, post("content-length: 999999").code)
        assertEquals(200, post("content-length: 4096").code)  // 상한 딱 값은 통과
    }

    @Test
    fun batteryMissingOrOutOfRangeIs503() {
        val h = head("POST /api/ping HTTP/1.1", "content-length: 0")
        assertEquals(503, PingHttp.respond(h, null, "0.1.0").code)
        assertEquals(503, PingHttp.respond(h, PingHttp.Battery(101, false), "0.1.0").code)
        assertEquals(503, PingHttp.respond(h, PingHttp.Battery(-1, true), "0.1.0").code)
        assertEquals(200, PingHttp.respond(h, PingHttp.Battery(0, false), "0.1.0").code)   // 경계 포함
        assertEquals(200, PingHttp.respond(h, PingHttp.Battery(100, true), "0.1.0").code)  // 경계 포함
        JSONObject(PingHttp.respond(h, null, "0.1.0").body) // 503 본문도 JSON
    }

    @Test
    fun responseBytesAreWellFormedHttp() {
        val bytes = post("content-length: 0").bytes()
        val text = String(bytes, Charsets.ISO_8859_1) // 머리는 ASCII
        val sep = text.indexOf("\r\n\r\n")
        assertTrue("머리·본문 사이 빈 줄 필요", sep > 0)
        val lines = text.substring(0, sep).split("\r\n")
        assertEquals("HTTP/1.1 200 OK", lines.first())
        val header = lines.drop(1).associate {
            it.substringBefore(":").lowercase() to it.substringAfter(":").trim()
        }
        assertEquals("close", header["connection"])
        assertEquals("application/json; charset=utf-8", header["content-type"])
        val body = bytes.copyOfRange(sep + 4, bytes.size)
        assertEquals("Content-Length 가 실제 본문 바이트 수와 같아야", body.size.toString(), header["content-length"])
        val o = JSONObject(String(body, Charsets.UTF_8))
        assertEquals(72, o.getInt("battery"))
    }

    @Test
    fun versionWithQuotesAndSpacesStaysValidJson() {
        val r = PingHttp.respond(
            head("POST /api/ping HTTP/1.1", "content-length: 0"),
            battery,
            "0.1.0\" ; rm -rf /\n{}",
        )
        assertEquals(200, r.code)
        val v = JSONObject(r.body).getString("bridgeVersion") // JSON 이 깨지지 않는다
        assertTrue(v.startsWith("battping-"))
        assertFalse(v.contains("\""))
        assertFalse(v.contains(" "))
    }

    @Test
    fun luaSocketStyleRequestSucceeds() {
        // LuaSocket(socket.http) 이 실제로 보내는 머리 모양: Host, User-Agent, TE: trailers,
        // 드라이버가 넣는 content-length: 0 · accept, 마지막 Connection: close.
        val luasocketHead =
            "POST /api/ping HTTP/1.1\r\n" +
                "Host: 192.168.1.23:8788\r\n" +
                "User-Agent: LuaSocket 3.0\r\n" +
                "TE: trailers\r\n" +
                "content-length: 0\r\n" +
                "accept: application/json\r\n" +
                "TE: trailers\r\n" +
                "Connection: close"
        val r = PingHttp.respond(luasocketHead, PingHttp.Battery(88, true), "0.1.0")
        assertEquals(200, r.code)
        val o = JSONObject(r.body)
        assertEquals(88, o.getInt("battery"))
        assertEquals(true, o.getBoolean("charging"))
    }

    @Test
    fun chunkedRequestBodyIsRejected() {
        val r = PingHttp.respond(head("POST /api/ping HTTP/1.1", "Transfer-Encoding: chunked"), battery, "0.1.0")
        assertEquals(400, r.code)
    }
}
