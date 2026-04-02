package com.sdnt.balenotifier

import android.content.Context

object BaleSessionStore {
    private const val PREFS = "bale_notifier_prefs"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_MONITORING_ENABLED = "monitoring_enabled"
    private const val KEY_LAST_EVENT = "last_event"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveAccessToken(context: Context, token: String) {
        prefs(context).edit().putString(KEY_ACCESS_TOKEN, token.trim()).apply()
    }

    fun getAccessToken(context: Context): String? {
        return prefs(context).getString(KEY_ACCESS_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun setMonitoringEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MONITORING_ENABLED, enabled).apply()
    }

    fun isMonitoringEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_MONITORING_ENABLED, false)
    }

    fun setLastEvent(context: Context, text: String) {
        prefs(context).edit().putString(KEY_LAST_EVENT, text.trim()).apply()
    }

    fun getLastEvent(context: Context): String? {
        return prefs(context).getString(KEY_LAST_EVENT, null)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
