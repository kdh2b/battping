package top.kdh2b.battping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

/** Updater.UpdateInfo.parse / isSafeFileName 단위 시험(org.json 시험 의존 사용). */
class UpdateInfoTest {

    private val sha = "0123456789abcdef".repeat(4) // 64자 16진수

    private val good =
        """{"versionName":"0.2.0","versionCode":3,"file":"battping-0.2.0.apk","size":123456,"sha256":"$sha"}"""

    @Test
    fun parsesValidLatestJson() {
        val u = UpdateInfo.parse(good)
        assertNotNull(u)
        u!!
        assertEquals("0.2.0", u.versionName)
        assertEquals(3L, u.versionCode)
        assertEquals("battping-0.2.0.apk", u.file)
        assertEquals(123456L, u.size)
        assertEquals(sha, u.sha256)
    }

    @Test
    fun upperCaseSha256IsLowerCased() {
        val u = UpdateInfo.parse(good.replace(sha, sha.uppercase()))
        assertNotNull(u)
        assertEquals(sha, u!!.sha256)
    }

    @Test
    fun sizeFieldIsOptional() {
        val noSize =
            """{"versionName":"0.2.0","versionCode":3,"file":"battping-0.2.0.apk","sha256":"$sha"}"""
        val u = UpdateInfo.parse(noSize)
        assertNotNull(u)
        assertEquals(0L, u!!.size)
    }

    @Test
    fun rejectsMalformedJson() {
        assertNull(UpdateInfo.parse("not json at all"))
        assertNull(UpdateInfo.parse(""))
        // 필수 필드 빠짐 → null (JSONObject.getString/getLong 이 예외를 던짐)
        assertNull(UpdateInfo.parse("""{"versionCode":3,"file":"a.apk","sha256":"$sha"}"""))
        assertNull(UpdateInfo.parse("""{"versionName":"0.2.0","file":"a.apk","sha256":"$sha"}"""))
        assertNull(UpdateInfo.parse("""{"versionName":"0.2.0","versionCode":3,"sha256":"$sha"}"""))
        assertNull(UpdateInfo.parse("""{"versionName":"0.2.0","versionCode":3,"file":"a.apk"}"""))
    }

    @Test
    fun rejectsBadSha256() {
        assertNull(UpdateInfo.parse(good.replace(sha, sha.dropLast(1)))) // 63자
        assertNull(UpdateInfo.parse(good.replace(sha, sha + "a")))       // 65자
        assertNull(UpdateInfo.parse(good.replace(sha, "z".repeat(64))))  // 16진수 아님
    }

    @Test
    fun rejectsUnsafeFileNames() {
        val names = listOf(
            "../evil.apk",      // 상위 폴더
            "..\\evil.apk",     // 역슬래시 경로
            "sub/dir.apk",      // 하위 폴더
            "evil.exe",         // APK 아님
            "a.apk.exe",        // .apk 로 끝나지 않음
            "a..b.apk",         // .. 포함
            "bad name.apk",     // 공백
            "한글.apk",          // 허용 문자 밖
        )
        for (n in names) {
            assertFalse("거절해야: $n", UpdateInfo.isSafeFileName(n))
            assertNull("parse 도 거절해야: $n", UpdateInfo.parse(good.replace("battping-0.2.0.apk", n)))
        }
    }

    @Test
    fun rejectsTooLongFileNames() {
        assertTrue(UpdateInfo.isSafeFileName("a".repeat(95) + ".apk"))   // 99자 통과
        assertFalse(UpdateInfo.isSafeFileName("a".repeat(96) + ".apk"))  // 100자 거절
    }

    @Test
    fun onlyGithubHttpsIsAllowed() {
        for (u in listOf(BuildConfig.UPDATE_URL, Updater.baseUrl() + "battping-0.2.0.apk", "https://release-assets.githubusercontent.com/x?y=1"))
            assertTrue("허용해야: $u", Updater.isAllowedUrl(URL(u)))
        for (u in listOf("http://github.com/x", "https://github.com.evil.example/x", "https://evil.example/github.com", "https://github.com:8443/x", "https://github.com@evil.example/x", "https://raw.githubusercontent.com/x"))
            assertFalse("거절해야: $u", Updater.isAllowedUrl(URL(u)))
    }

    @Test
    fun acceptsOrdinaryFileNames() {
        for (n in listOf("battping-0.2.0.apk", "app.v1.2_3-beta.apk", "A0.apk")) {
            assertTrue("허용해야: $n", UpdateInfo.isSafeFileName(n))
        }
    }
}
