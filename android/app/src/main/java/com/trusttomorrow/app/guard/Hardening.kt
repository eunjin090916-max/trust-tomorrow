package com.trusttomorrow.app.guard

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.data.Store

/**
 * 앱을 끄거나 지워서 빠져나가는 길을 막는다. 단계별로:
 * 1. 기기 관리자: 강제 중지, 데이터 삭제, 바로 삭제가 막힌다
 * 2. 보안 설정 쓰기 권한(adb로 부여): 접근성이 꺼지면 다시 켠다
 * 3. Device Owner(adb로 등록): 안전 모드, 시계 변경 금지 + 잠금 시간에 앱 자체를 정지시킨다
 */
object Hardening {
    fun admin(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)

    private fun dpm(ctx: Context) = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun isDeviceOwner(ctx: Context) = dpm(ctx).isDeviceOwnerApp(ctx.packageName)

    fun isAdminActive(ctx: Context) = dpm(ctx).isAdminActive(admin(ctx))

    fun canWriteSecure(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun serviceId(ctx: Context) = "${ctx.packageName}/${BlockerService::class.java.name}"

    fun isAccessibilityOn(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val full = serviceId(ctx)
        val short = "${ctx.packageName}/.guard.BlockerService"
        return list.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    /** 다른 앱 위에 표시: 접근성이 꺼졌을 때 예비 가림막을 띄운다 */
    fun canDrawOverlays(ctx: Context) = Settings.canDrawOverlays(ctx)

    /** 사용 정보 접근: 접근성이 꺼졌을 때 맨 앞 앱을 알아낸다 */
    fun hasUsageAccess(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun isBatteryExempt(ctx: Context) =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    /** 권한이 있으면 꺼진 접근성 서비스를 다시 켠다 */
    fun ensureAccessibility(ctx: Context) {
        if (!canWriteSecure(ctx) || isAccessibilityOn(ctx)) return
        runCatching {
            val cr = ctx.contentResolver
            val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val next = if (cur.isBlank()) serviceId(ctx) else "$cur:${serviceId(ctx)}"
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
    }

    /** Device Owner일 때 항상 거는 제한 */
    fun applyOwnerBaseline(ctx: Context) {
        if (!isDeviceOwner(ctx)) return
        val d = dpm(ctx)
        val a = admin(ctx)
        runCatching { d.addUserRestriction(a, UserManager.DISALLOW_SAFE_BOOT) }
        if (Build.VERSION.SDK_INT >= 28) runCatching { d.addUserRestriction(a, UserManager.DISALLOW_CONFIG_DATE_TIME) }
        if (Build.VERSION.SDK_INT >= 30) runCatching { d.setAutoTimeEnabled(a, true) }
        else @Suppress("DEPRECATION") runCatching { d.setAutoTimeRequired(a, true) }
    }

    /** Device Owner일 때: 잠금/제한 시간에 허용 안 된 앱을 '일시 정지' 상태로 만든다 */
    fun applySuspension(ctx: Context, d: Decision) {
        if (!isDeviceOwner(ctx)) return
        val store = Store(ctx)
        val target: Set<String> = when (d.mode) {
            Mode.FREE -> emptySet()
            Mode.LOCKED -> candidates(ctx)
            Mode.LIMITED -> if (d.apps.isEmpty()) emptySet() else candidates(ctx) - d.apps.toSet()
        }
        val current = store.suspended
        if (target == current) return
        val dpm = dpm(ctx)
        val a = admin(ctx)
        val toRelease = current - target
        val toSuspend = target - current
        val failedRelease = if (toRelease.isEmpty()) emptyArray() else
            runCatching { dpm.setPackagesSuspended(a, toRelease.toTypedArray(), false) }.getOrDefault(toRelease.toTypedArray())
        val failedSuspend = if (toSuspend.isEmpty()) emptyArray() else
            runCatching { dpm.setPackagesSuspended(a, toSuspend.toTypedArray(), true) }.getOrDefault(toSuspend.toTypedArray())
        store.suspended = (current - toRelease + failedRelease.toSet()) + (toSuspend - failedSuspend.toSet())
    }

    private fun candidates(ctx: Context): Set<String> =
        AppCatalog.launchableApps(ctx).map { it.pkg }
            .filter { !AppCatalog.alwaysAllowed(ctx, it) && it != "com.android.settings" }
            .toSet()

    /** 보호 해제 (오늘 일정이 비어 있을 때만 화면에서 허용) */
    fun releaseAll(ctx: Context) {
        val dpm = dpm(ctx)
        val a = admin(ctx)
        if (isDeviceOwner(ctx)) {
            val s = Store(ctx).suspended
            if (s.isNotEmpty()) runCatching { dpm.setPackagesSuspended(a, s.toTypedArray(), false) }
            Store(ctx).suspended = emptySet()
            runCatching { dpm.clearUserRestriction(a, UserManager.DISALLOW_SAFE_BOOT) }
            if (Build.VERSION.SDK_INT >= 28) runCatching { dpm.clearUserRestriction(a, UserManager.DISALLOW_CONFIG_DATE_TIME) }
            @Suppress("DEPRECATION") runCatching { dpm.clearDeviceOwnerApp(ctx.packageName) }
        }
        if (isAdminActive(ctx)) runCatching { dpm.removeActiveAdmin(a) }
    }
}
