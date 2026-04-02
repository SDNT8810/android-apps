package com.sdnt.balenotifier

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!BaleSessionStore.isMonitoringEnabled(context)) return
        if (BaleSessionStore.getAccessToken(context).isNullOrBlank()) return

        val serviceIntent = Intent(context, BaleMonitorService::class.java)
            .setAction(BaleMonitorService.ACTION_START)
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
