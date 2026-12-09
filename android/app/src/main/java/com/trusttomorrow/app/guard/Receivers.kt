package com.trusttomorrow.app.guard

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 부팅하면 감시자를 다시 켠다 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            GuardService.start(context)
        }
    }
}

/** 기기 관리자 / Device Owner 등록용 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "보호를 끄면 어제의 내가 정한 일정이 지켜지지 않는다."
}
