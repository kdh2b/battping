package top.kdh2b.battping

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * 전경 서비스: PingServer 를 띄워 두고, 설정에 따라 CPU·와이파이를 깨워 둔다.
 * 화면이 꺼진 채 몇 주씩 허브 요청(5분마다)에 응답해야 하므로 배터리 최적화 제외와 함께 쓴다.
 */
class PingService : Service() {
    private var server: PingServer? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Prefs.enabled(this)) { stopEverything(); stopSelf(); return START_NOT_STICKY }
        val port = Prefs.port(this)
        startInForeground(port)
        if (server == null || ServerState.port != port || intent?.action == ACTION_RESTART) {
            server?.stop()
            server = PingServer(this, port, versionName()).also { it.start() }
        }
        applyLocks(Prefs.keepAwake(this))
        return START_STICKY
    }

    private fun startInForeground(port: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "배터리 핑 서버", NotificationManager.IMPORTANCE_MIN).apply {
                description = "허브가 배터리 잔량을 읽을 수 있도록 켜 두는 알림"; setShowBadge(false)
            })
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_ping)
            .setContentTitle("배터리 핑 켜짐")
            .setContentText("포트 $port 에서 배터리 잔량을 알려 줍니다")
            .setOngoing(true).setContentIntent(open).build()
        if (Build.VERSION.SDK_INT >= 29) {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            startForeground(NOTI_ID, n, type)
        } else startForeground(NOTI_ID, n)
    }

    private fun applyLocks(on: Boolean) {
        if (on) {
            if (wake == null) wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "battping:server").apply { setReferenceCounted(false); acquire() }
            if (wifi == null) {
                // HIGH_PERF 는 안드 14+ 에서 효과 없음(LOW_LATENCY 는 화면 켜짐 조건이라 이 용도에 안 맞음) → 13 이하에서만
                if (Build.VERSION.SDK_INT < 34) {
                    @Suppress("DEPRECATION")
                    wifi = applicationContext.getSystemService(WifiManager::class.java)
                        ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "battping:wifi")?.apply { setReferenceCounted(false); acquire() }
                }
            }
        } else releaseLocks()
    }

    private fun releaseLocks() {
        try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        try { wifi?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        wake = null; wifi = null
    }

    private fun stopEverything() { server?.stop(); server = null; releaseLocks() }

    override fun onDestroy() { stopEverything(); super.onDestroy() }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }

    companion object {
        const val CH = "server"
        const val NOTI_ID = 1
        const val ACTION_STOP = "top.kdh2b.battping.STOP"
        const val ACTION_RESTART = "top.kdh2b.battping.RESTART"

        fun start(ctx: Context, action: String? = null) {
            val i = Intent(ctx, PingService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, PingService::class.java)) }
    }
}
