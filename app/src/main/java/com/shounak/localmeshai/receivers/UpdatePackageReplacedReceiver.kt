package com.shounak.localmeshai.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shounak.localmeshai.utils.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver triggered by Android OS when a new version of Solus is installed over an existing one.
 * Cleans up any downloaded APK installer files left in the cache.
 */
class UpdatePackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Log.d("UpdateReceiver", "Solus package replaced. Cleaning up installer files and rescheduling background check.")
            val appContext = context.applicationContext
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    AppUpdateManager.onPackageReplaced(appContext)
                } catch (t: Throwable) {
                    Log.w("UpdateReceiver", "Package replaced cleanup failed", t)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
