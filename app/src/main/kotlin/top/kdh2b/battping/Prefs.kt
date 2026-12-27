package top.kdh2b.battping

import android.content.Context

/** 설정은 기기 보호 저장소 — 재부팅 뒤 잠금을 풀기 전에도 서비스가 읽는다. */
object Prefs {
    const val DEFAULT_PORT = 8089   // AEB(8088)와 같이 돌 수 있게 기본은 8089
    private fun sp(ctx: Context) = ctx.createDeviceProtectedStorageContext()
        .getSharedPreferences("battping", Context.MODE_PRIVATE)

    fun port(ctx: Context) = sp(ctx).getInt("port", DEFAULT_PORT)
    fun setPort(ctx: Context, p: Int) = sp(ctx).edit().putInt("port", p).apply()
    fun enabled(ctx: Context) = sp(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("enabled", on).apply()
    fun keepAwake(ctx: Context) = sp(ctx).getBoolean("keepAwake", true)
    fun setKeepAwake(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("keepAwake", on).apply()

    fun validPort(p: Int) = p in 1024..65535
}
