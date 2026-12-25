package com.shounak.localmeshai.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver triggered when the device finishes booting.
 * Restores and verifies the periodic background update check job if automatic updates are enabled.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            Log.d("BootCompletedReceiver", "Device boot completed ($action). Verifying update check schedule.")
            val appContext = context.applicationContext
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val appSettings = AppSettings.getInstance(appContext)
                    if (appSettings.settings.value.autoCheckUpdates) {
                        AppUpdateManager.scheduleBackgroundUpdateCheck(appContext, force = true)
                    }
                } catch (t: Throwable) {
                    Log.w("BootCompletedReceiver", "Failed to verify update check schedule", t)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
