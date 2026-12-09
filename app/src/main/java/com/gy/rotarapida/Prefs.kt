package com.gy.rotarapida

import android.content.Context
import android.os.SystemClock

object Prefs {
    private const val FILE = "rota_rapida"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_GROUP = "group"
    private const val KEY_STATUS = "status"
    private const val KEY_NEIGHBORHOODS_V55 = "neighborhoods_v55"
    private const val KEY_MESSAGE_NAME_V56 = "message_name_v56"
    private const val KEY_MESSAGE_ID_V56 = "message_id_v56"
    private const val KEY_MESSAGE_MODAL_V56 = "message_modal_v56"
    private const val KEY_FLOATING_OVERLAY_ENABLED = "floating_overlay_enabled"
    private const val KEY_LAST_MESSAGE = "last_message"
    private const val KEY_SEARCH_ARMED = "search_armed"
    private const val KEY_NEEDS_PRIME = "needs_prime"

    private const val KEY_SPEED_DIAGNOSTIC = "speed_diagnostic"
    private const val KEY_SPEED_DIAGNOSTIC_ACTIVE = "speed_diagnostic_active"
    private const val KEY_SPEED_DIAGNOSTIC_START = "speed_diagnostic_start"
    private const val KEY_V8525_OCR_RESULT = "v8525_ocr_result"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun groupName(context: Context): String =
        prefs(context).getString(KEY_GROUP, "")?.trim().orEmpty()

    fun setGroupName(context: Context, value: String) {
        prefs(context).edit().putString(KEY_GROUP, value.trim()).apply()
    }

    fun status(context: Context): String =
        prefs(context).getString(KEY_STATUS, "Aguardando configuração.").orEmpty()

    fun setStatus(context: Context, value: String) {
        val p = prefs(context)
        p.edit().putString(KEY_STATUS, value).apply()

        val lower = value.lowercase()
        val startsImageDiagnostic =
            lower.startsWith("imagem nova detectada")

        val now = SystemClock.elapsedRealtime()

        if (startsImageDiagnostic) {
            p.edit()
                .putBoolean(KEY_SPEED_DIAGNOSTIC_ACTIVE, true)
                .putLong(KEY_SPEED_DIAGNOSTIC_START, now)
                .putString(
                    KEY_SPEED_DIAGNOSTIC,
                    "===== DIAGNOSTICO IMAGEM v0.19 MEDIA10 STATUSLEAN ADMIN ULTRA DIRECT FAST =====\n[+0ms] $value"
                )
                .apply()
            return
        }

        if (!p.getBoolean(KEY_SPEED_DIAGNOSTIC_ACTIVE, false)) return

        // Os 20 avisos repetem o mesmo resultado e nao ajudam a analisar a
        // velocidade. Guardamos somente o primeiro ENVIADO e encerramos o trace.
        val isAlertSpam =
            lower.startsWith("enviado:") &&
            !lower.contains("aviso 1/20")

        if (isAlertSpam) return

        val started = p.getLong(KEY_SPEED_DIAGNOSTIC_START, now)
        val elapsed = (now - started).coerceAtLeast(0L)
        val old = p.getString(KEY_SPEED_DIAGNOSTIC, "").orEmpty()

        // Evita duplicar o mesmo status em eventos consecutivos.
        val lastLine = old.substringAfterLast('\n')
        val normalizedLast = lastLine.substringAfter("] ", "")
        if (normalizedLast == value) return

        var updated = if (old.isBlank()) {
            "===== DIAGNOSTICO IMAGEM v0.19 BAIRRO FIRST GAIOLA NARROW SEND READY MEDIA10 STATUSLEAN =====\n[+${elapsed}ms] $value"
        } else {
            "$old\n[+${elapsed}ms] $value"
        }

        // SharedPreferences nao precisa carregar um log infinito.
        if (updated.length > 14000) {
            updated = updated.takeLast(14000)
        }

        val editor = p.edit().putString(KEY_SPEED_DIAGNOSTIC, updated)
        if (lower.startsWith("enviado:") && lower.contains("aviso 1/20")) {
            editor.putBoolean(KEY_SPEED_DIAGNOSTIC_ACTIVE, false)
        }
        editor.apply()
    }

    fun lastMessage(context: Context): String =
        prefs(context).getString(
            KEY_LAST_MESSAGE,
            "Mensagem enviada:\nNenhuma rota enviada ainda."
        ).orEmpty()

    fun setLastMessage(context: Context, value: String) {
        prefs(context).edit().putString(KEY_LAST_MESSAGE, value).apply()
    }

    fun searchArmed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SEARCH_ARMED, true)

    fun setSearchArmed(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SEARCH_ARMED, value).apply()
    }

    fun needsPrime(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NEEDS_PRIME, false)

    fun setNeedsPrime(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_NEEDS_PRIME, value).apply()
    }
    fun setSpeedDiagnosticReport(context: Context, value: String) {
        prefs(context).edit().putString(KEY_SPEED_DIAGNOSTIC, value).putBoolean(KEY_SPEED_DIAGNOSTIC_ACTIVE, false).apply()
    }

    // Separate snapshot: the legacy V85.1 report overwrites speed_diagnostic at confirmation.
    // Keep the experimental result outside that key and merge it into the final report.
    fun clearExperimentalOcrResult(context: Context) {
        prefs(context).edit().remove(KEY_V8525_OCR_RESULT).apply()
    }

    fun recordExperimentalOcrResult(context: Context, line: String) {
        prefs(context).edit().putString(KEY_V8525_OCR_RESULT, line).apply()
    }

    fun experimentalOcrResult(context: Context): String =
        prefs(context).getString(KEY_V8525_OCR_RESULT, "").orEmpty()

    fun appendExperimentalDiagnostic(context: Context, line: String) {
        val p = prefs(context)
        val old = p.getString(KEY_SPEED_DIAGNOSTIC, "").orEmpty()
        val header = "===== V85.25 WHATSAPP TEST ====="
        val base = if (old.contains(header)) old else if (old.isBlank()) header else "$old\n$header"
        val updated = (base + "\n" + line).takeLast(14000)
        p.edit().putString(KEY_SPEED_DIAGNOSTIC, updated).apply()
    }

    fun speedDiagnostic(context: Context): String =
        prefs(context).getString(
            KEY_SPEED_DIAGNOSTIC,
            "Nenhum diagnostico de imagem ainda."
        ).orEmpty()


    fun floatingOverlayEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FLOATING_OVERLAY_ENABLED, true)

    fun setFloatingOverlayEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_FLOATING_OVERLAY_ENABLED, value).apply()
    }


    private val DEFAULT_NEIGHBORHOODS_V55 = listOf(
        "Eurico",
        "Rosario",
        "Manoel Plaza",
        "Mata da Praia",
        "Praia da Baleia",
        "Morada de Laranjeiras"
    )

    fun defaultNeighborhoods(): List<String> =
        DEFAULT_NEIGHBORHOODS_V55.toList()

    fun neighborhoods(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_NEIGHBORHOODS_V55, null)
        if (raw.isNullOrBlank()) return defaultNeighborhoods()

        return raw
            .split('\u001F')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { defaultNeighborhoods() }
    }

    fun setNeighborhoods(context: Context, values: List<String>) {
        val clean = values
            .map {
                it.replace("\u001F", " ")
                    .replace("\n", " ")
                    .replace("\r", " ")
                    .trim()
            }
            .filter { it.isNotBlank() }

        val finalValues = if (clean.isEmpty()) defaultNeighborhoods() else clean
        prefs(context).edit()
            .putString(KEY_NEIGHBORHOODS_V55, finalValues.joinToString("\u001F"))
            .apply()
    }

    fun resetNeighborhoods(context: Context) {
        setNeighborhoods(context, defaultNeighborhoods())
    }


    fun messageName(context: Context): String =
        prefs(context).getString(
            KEY_MESSAGE_NAME_V56,
            "Felipe lima de Castilho"
        )?.trim().orEmpty().ifBlank { "Felipe lima de Castilho" }

    fun messageId(context: Context): String =
        prefs(context).getString(
            KEY_MESSAGE_ID_V56,
            "1347515"
        )?.trim().orEmpty().ifBlank { "1347515" }

    fun messageModal(context: Context): String =
        prefs(context).getString(
            KEY_MESSAGE_MODAL_V56,
            "Passeio"
        )?.trim().orEmpty().ifBlank { "Passeio" }

    fun setMessageProfile(
        context: Context,
        name: String,
        id: String,
        modal: String
    ) {
        fun clean(value: String): String =
            value
                .replace("\n", " ")
                .replace("\r", " ")
                .trim()

        prefs(context).edit()
            .putString(KEY_MESSAGE_NAME_V56, clean(name))
            .putString(KEY_MESSAGE_ID_V56, clean(id))
            .putString(KEY_MESSAGE_MODAL_V56, clean(modal))
            .apply()
    }

    fun includeFake(context: Context): Boolean =
        prefs(context).getBoolean("include_fake_volumoso", false)

    fun setIncludeFake(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("include_fake_volumoso", enabled).apply()
    }

}
