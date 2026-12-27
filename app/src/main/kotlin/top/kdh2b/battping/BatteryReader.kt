package top.kdh2b.battping

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

object BatteryReader {
    fun read(ctx: Context): PingHttp.Battery? {
        val sticky = try {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) { null }
        // charging = 충전기(전원)가 꽂혀 있음. 스마트 플러그가 전원을 켰는지 보는 용도라 「충전 중」 상태값 대신 연결 여부.
        val charging = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        // 상태 표시줄과 같은 값(ACTION_BATTERY_CHANGED)을 먼저, 없으면 BatteryManager 속성. 둘 다 안 되면 null → 503
        var pct = Int.MIN_VALUE
        if (sticky != null) {
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) pct = Math.round(level * 100f / scale)
        }
        if (pct !in 0..100) pct = ctx.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: Int.MIN_VALUE
        return if (pct in 0..100) PingHttp.Battery(pct, charging) else null
    }
}
