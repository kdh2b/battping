package top.kdh2b.battping

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var body: LinearLayout
    private val tick = object : Runnable { override fun run() { render(); main.postDelayed(this, 2000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Updater.cleanup(this)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(24)) }
        setContentView(ScrollView(this).apply { addView(body) })
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        if (Prefs.enabled(this)) PingService.start(this)
    }

    override fun onResume() { super.onResume(); main.post(tick) }
    override fun onPause() { main.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() { io.shutdown(); super.onDestroy() }

    private fun render() {
        body.removeAllViews()
        body.addView(text("배터리 핑", 24f, bold = true))
        body.addView(text("판 ${Updater.versionLabel(this)} · 홈어시스턴트·스마트홈 허브에 이 기기의 배터리 잔량을 알려 줍니다", 13f, color = Color.GRAY))
        gap()

        val b = BatteryReader.read(this)
        body.addView(text("배터리 ${b?.percent?.let { "$it%" } ?: "읽기 실패"}${if (b?.charging == true) " · 충전 중" else ""}", 20f, bold = true))
        val on = Prefs.enabled(this)
        val st = when {
            !on -> "서버 꺼짐"
            ServerState.running -> "서버 켜짐 · 포트 ${ServerState.port}"
            ServerState.error != null -> ServerState.error!!
            else -> "서버 켜는 중…"
        }
        body.addView(text(st, 16f, color = if (on && ServerState.running) Color.rgb(46, 125, 91) else Color.rgb(180, 60, 40)))
        val last = if (ServerState.lastAt > 0) SimpleDateFormat("M/d HH:mm:ss", Locale.KOREA).format(Date(ServerState.lastAt)) else "아직 없음"
        if (ServerState.startedAt > 0) body.addView(text("서버 시작 ${SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(ServerState.startedAt))}", 14f))
        body.addView(text("받은 요청 ${ServerState.requests}번 · 마지막 $last${ServerState.lastFrom?.let { " ($it)" } ?: ""}", 14f))
        gap()

        body.addView(text("설정에 넣을 주소", 15f, bold = true))
        val ips = ipv4s()
        if (ips.isEmpty()) body.addView(text("네트워크 연결 없음", 14f, color = Color.GRAY))
        ips.forEach { body.addView(text("IP $it   포트 ${Prefs.port(this)}", 18f)) }
        body.addView(text("홈어시스턴트(또는 허브) 설정에 이 IP·포트를 넣습니다. 공유기에서 이 기기 IP 를 고정해 두세요. 설명서: github.com/kdh2b/battping", 13f, color = Color.GRAY))
        gap()

        body.addView(button(if (on) "서버 끄기" else "서버 켜기") {
            Prefs.setEnabled(this, !on)
            if (!on) PingService.start(this) else PingService.stop(this)
            render()
        })
        body.addView(button("포트 바꾸기 (지금 ${Prefs.port(this)})") { askPort() })
        val awake = Prefs.keepAwake(this)
        body.addView(button("화면 꺼져도 깨어 있기: ${if (awake) "켬" else "끔"}") {
            Prefs.setKeepAwake(this, !awake); PingService.start(this); render()
        })
        val pm = getSystemService(PowerManager::class.java)
        val exempt = pm.isIgnoringBatteryOptimizations(packageName)
        body.addView(button(if (exempt) "배터리 최적화 제외됨 ✓" else "배터리 최적화에서 빼기 (꼭 하세요)") { if (!exempt) askBatteryExempt() })
        gap()
        body.addView(button("업데이트 확인") { checkUpdate() })
    }

    private fun askPort() {
        val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(Prefs.port(this@MainActivity).toString()) }
        AlertDialog.Builder(this).setTitle("포트 (1024~65535)").setView(e)
            .setPositiveButton("저장") { _, _ ->
                val p = e.text.toString().toIntOrNull()
                if (p == null || !Prefs.validPort(p)) Toast.makeText(this, "1024~65535 사이 숫자", Toast.LENGTH_SHORT).show()
                else { Prefs.setPort(this, p); PingService.start(this, PingService.ACTION_RESTART); render() }
            }.setNegativeButton("취소", null).show()
    }

    @Suppress("BatteryLife")
    private fun askBatteryExempt() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (_: Exception) { Toast.makeText(this, "설정 → 배터리에서 직접 빼 주세요", Toast.LENGTH_LONG).show() }
        }
    }

    private fun ipv4s(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" } }
            .filter { it.isNotEmpty() }
    } catch (_: Exception) { emptyList() }

    private fun checkUpdate() {
        io.execute {
            val c = Updater.check(this)
            main.post {
                when (c) {
                    is Updater.Check.UpToDate -> Toast.makeText(this, "최신 판이에요(${Updater.versionLabel(this)})", Toast.LENGTH_SHORT).show()
                    is Updater.Check.Failed -> Toast.makeText(this, "확인 실패: ${c.reason}", Toast.LENGTH_SHORT).show()
                    is Updater.Check.Newer -> AlertDialog.Builder(this)
                        .setMessage("새 판 ${c.info.versionName} 이 있어요 — 지금 받을까요?")
                        .setPositiveButton("받기") { _, _ -> download(c.info) }
                        .setNegativeButton("나중에", null).show()
                }
            }
        }
    }

    private fun download(info: UpdateInfo) {
        if (!Updater.canInstall(this)) {
            Toast.makeText(this, "「이 앱의 설치 허용」을 켠 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show()
            Updater.openInstallPermission(this); return
        }
        Toast.makeText(this, "받는 중…", Toast.LENGTH_SHORT).show()
        io.execute {
            try {
                val f = Updater.download(this, info)
                main.post { Updater.install(this, f) }
            } catch (e: Exception) {
                main.post { Toast.makeText(this, "받기 실패: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun gap() = body.addView(View(this), LinearLayout.LayoutParams(1, dp(16)))
    private fun text(s: String, size: Float, bold: Boolean = false, color: Int = Color.rgb(30, 30, 30)) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(3), 0, dp(3))
    }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { onClick() } }
}
