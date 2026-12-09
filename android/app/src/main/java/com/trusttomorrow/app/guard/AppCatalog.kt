package com.trusttomorrow.app.guard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode

data class AppInfo(val pkg: String, val label: String)

/** 어떤 앱을 막고 어떤 앱은 항상 열어 둘지 정한다. */
object AppCatalog {
    private var cacheAt = 0L
    private var launchers: Set<String> = emptySet()
    private var imes: Set<String> = emptySet()
    private var dialer: String? = null

    /** 전화, 긴급 전화, 홈 화면, 이 앱은 어떤 상황에서도 막지 않는다 */
    private val FIXED_ALLOWED = setOf(
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.emergency",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.dialer",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "android",
    )

    private fun refresh(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - cacheAt < 60_000 && cacheAt != 0L) return
        cacheAt = now
        val pm = ctx.packageManager
        launchers = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.toSet()
        imes = runCatching {
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }.toSet()
        }.getOrDefault(emptySet())
        dialer = runCatching { (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage }.getOrNull()
    }

    /** 상태 표시줄, 키보드, 이 앱의 오버레이처럼 '앱이 바뀐 것'으로 보면 안 되는 창 */
    fun isTransient(ctx: Context, pkg: String, cls: String): Boolean {
        refresh(ctx)
        if (pkg == "com.android.systemui") return true
        if (pkg in imes) return true
        if (pkg == ctx.packageName && !cls.endsWith("Activity")) return true
        return false
    }

    fun alwaysAllowed(ctx: Context, pkg: String, cls: String = ""): Boolean {
        refresh(ctx)
        if (pkg == ctx.packageName) return true
        if (pkg in launchers || pkg == dialer || pkg in FIXED_ALLOWED) return true
        if ("incallui" in pkg) return true
        // 이 앱이 보호 기능을 켤 때 여는 설정 화면만 예외
        if (pkg == "com.android.settings" &&
            (cls.contains("DeviceAdminAdd") || cls.contains("RequestIgnoreBatteryOptimizations"))
        ) return true
        return false
    }

    fun isBlocked(ctx: Context, pkg: String, cls: String, d: Decision): Boolean {
        if (d.mode == Mode.FREE) return false
        if (alwaysAllowed(ctx, pkg, cls)) return false
        if (d.mode == Mode.LOCKED) return true
        return d.apps.isNotEmpty() && pkg !in d.apps
    }

    fun launchableApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label }
    }

    fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}
