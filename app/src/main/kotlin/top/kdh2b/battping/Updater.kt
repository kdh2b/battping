package top.kdh2b.battping

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** 서버 latest.json 의 내용(build-apk.sh 가 만드는 모양 그대로). */
data class UpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val file: String,
    val size: Long,
    val sha256: String,
) {
    companion object {
        /**
         * 모양이 틀리거나 위험하면 null. 특히 file 은 「같은 폴더의 APK 이름」이어야 한다
         * (경로 구분자·`..` 가 있으면 다른 곳을 가리킬 수 있어 거절).
         */
        fun parse(json: String): UpdateInfo? = try {
            val o = JSONObject(json)
            val u = UpdateInfo(
                versionName = o.getString("versionName"),
                versionCode = o.getLong("versionCode"),
                file = o.getString("file"),
                size = o.optLong("size", 0L),
                sha256 = o.getString("sha256").lowercase(),
            )
            if (!isSafeFileName(u.file) || !Regex("[0-9a-f]{64}").matches(u.sha256)) null else u
        } catch (e: Exception) {
            null
        }

        fun isSafeFileName(n: String) =
            n.endsWith(".apk") && n.length < 100 && !n.contains('/') && !n.contains('\\') && !n.contains("..") &&
                Regex("[A-Za-z0-9._-]+").matches(n)
    }
}

/** sha256 이 latest.json 과 다르다 = 받은 파일을 믿을 수 없다 */
class BadChecksumException : Exception("sha256 mismatch")

/**
 * 앱 스스로 업데이트: GitHub 최신 릴리스의 latest.json 을 보고, 더 새 판이면 APK 를 받아 sha256 을 확인한 뒤 시스템 설치 화면을 띄운다.
 *
 * 안전: https 만, 받는 호스트는 GitHub 로 고정(릴리스 파일은 githubusercontent.com 으로 넘겨 준다. 리다이렉트도 매번 같은 조건을 검사),
 * 내려받은 파일은 sha256 이 latest.json 과 같을 때만 설치 화면으로 넘긴다.
 * 이 객체의 네트워크 함수는 모두 블로킹이라 반드시 백그라운드 스레드에서 부른다.
 */
object Updater {
    val HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private const val CACHE_SUBDIR = "update"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    sealed class Check {
        class Newer(val info: UpdateInfo) : Check()
        object UpToDate : Check()
        /** 404·네트워크 오류·이상한 내용 — 조용히 넘어간다 */
        class Failed(val reason: String, val networkError: Boolean) : Check()
    }

    fun installedVersionCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return pi.longVersionCode
    }

    fun installedVersionName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** "0.1.0 (1)" */
    fun versionLabel(ctx: Context) = "${installedVersionName(ctx)} (${installedVersionCode(ctx)})"

    fun baseUrl(): String = BuildConfig.UPDATE_URL.substringBeforeLast('/') + "/"

    fun check(ctx: Context): Check {
        val body = try {
            httpGet(BuildConfig.UPDATE_URL, 64 * 1024, null)?.toString(Charsets.UTF_8)
        } catch (e: Exception) {
            return Check.Failed(e.message ?: "network", true)
        } ?: return Check.Failed("404", false)
        val info = UpdateInfo.parse(body) ?: return Check.Failed("bad json", false)
        return if (info.versionCode > installedVersionCode(ctx)) Check.Newer(info) else Check.UpToDate
    }

    /** 받아서 sha256 을 확인한다. 성공하면 파일, 다르면 지우고 BadChecksumException. */
    fun download(ctx: Context, info: UpdateInfo): File {
        val dir = File(ctx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "battping-${info.versionName}.apk")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            httpGet(baseUrl() + info.file, MAX_APK_BYTES, f) ?: throw IllegalStateException("서버에서 받지 못했어요")
            f.inputStream().use { ins ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        if (hex != info.sha256) {
            f.delete()
            throw BadChecksumException()
        }
        return f
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** 「이 앱의 설치 허용」 설정 화면 */
    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** 설치 화면을 띄운 뒤 다음 실행 때 지운다(앱이 새 판으로 바뀌면 캐시는 어차피 지워지지만 같은 판 재실행 대비). */
    fun cleanup(ctx: Context) {
        File(ctx.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
    }

    /** https + 고정 호스트만 허용 */
    fun isAllowedUrl(u: URL) = u.protocol == "https" && u.host in HOSTS && u.userInfo == null && (u.port == -1 || u.port == 443)

    /**
     * GET. dest 가 null 이면 본문을 바이트로, 아니면 그 파일에 쓰고 빈 배열을 돌려준다. 404 면 null.
     * 리다이렉트는 직접 따라가며 매번 https·호스트를 검사한다.
     */
    private fun httpGet(url: String, maxBytes: Long, dest: File?): ByteArray? {
        var cur = URL(url)
        repeat(4) {
            if (!isAllowedUrl(cur)) throw SecurityException("허용되지 않은 주소")
            val c = cur.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 30_000
                c.setRequestProperty("Cache-Control", "no-cache")
                val code = c.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = c.getHeaderField("Location") ?: throw IllegalStateException("redirect")
                    cur = URL(cur, loc)
                    return@repeat
                }
                if (code == 404) return null
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                c.inputStream.use { ins ->
                    val sink = if (dest != null) dest.outputStream() else java.io.ByteArrayOutputStream()
                    sink.use { out ->
                        val buf = ByteArray(1 shl 16)
                        var total = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw IllegalStateException("too large")
                            out.write(buf, 0, n)
                        }
                    }
                    return if (sink is java.io.ByteArrayOutputStream) sink.toByteArray() else ByteArray(0)
                }
            } finally {
                c.disconnect()
            }
        }
        throw IllegalStateException("too many redirects")
    }
}
