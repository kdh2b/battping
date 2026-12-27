package top.kdh2b.battping

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 재부팅(잠금 풀기 전 포함)·앱 업데이트 뒤 서버 다시 켜기. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (Prefs.enabled(ctx)) try { PingService.start(ctx) } catch (_: Exception) {}
        }
    }
}
