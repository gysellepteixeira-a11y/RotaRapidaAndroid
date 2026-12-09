package com.gy.rotarapida

import android.content.Context

object Prefs {
    private const val FILE = "rota_rapida"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_GROUP = "group"
    private const val KEY_STATUS = "status"
    private const val KEY_V8525_EXPERIMENTAL = "v8525_experimental_enabled"
    private const val KEY_LAST_SENT_SIGNATURE = "last_sent_signature"
    private const val KEY_LAST_SENT_WALL_MS = "last_sent_wall_ms"
    private const val KEY_SENT_ROUTE_PREFIX = "sent_route."

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun isV8525ExperimentalEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_V8525_EXPERIMENTAL, false)

    fun setV8525ExperimentalEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_V8525_EXPERIMENTAL, value).apply()
    }

    fun lastSent(context: Context): Pair<String, Long> =
        prefs(context).getString(KEY_LAST_SENT_SIGNATURE, "").orEmpty() to
            prefs(context).getLong(KEY_LAST_SENT_WALL_MS, 0L)

    fun setLastSent(context: Context, signature: String, wallMs: Long) {
        prefs(context).edit()
            .putString(KEY_LAST_SENT_SIGNATURE, signature)
            .putLong(KEY_LAST_SENT_WALL_MS, wallMs)
            .apply()
    }

    fun routeSentAt(context: Context, signature: String): Long =
        prefs(context).getLong(KEY_SENT_ROUTE_PREFIX + signature, 0L)

    fun markRouteSent(context: Context, signature: String, wallMs: Long) {
        prefs(context).edit().putLong(KEY_SENT_ROUTE_PREFIX + signature, wallMs).apply()
    }

    fun groupName(context: Context): String =
        prefs(context).getString(KEY_GROUP, "")?.trim().orEmpty()

    fun setGroupName(context: Context, value: String) {
        prefs(context).edit().putString(KEY_GROUP, value.trim()).apply()
    }

    fun status(context: Context): String =
        prefs(context).getString(KEY_STATUS, "Aguardando configuração.").orEmpty()

    fun setStatus(context: Context, value: String) {
        prefs(context).edit().putString(KEY_STATUS, value).apply()
    }
}
