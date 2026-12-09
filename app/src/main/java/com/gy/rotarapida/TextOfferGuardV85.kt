package com.gy.rotarapida

internal object TextOfferGuardV85 {
    data class Row(val cage: String, val code: String, val neighborhood: String) {
        val key: String get() = code + ":" + cage
    }

    private val cage = Regex("[A-Z]-?\\d{2}", RegexOption.IGNORE_CASE)
    private val code = Regex("AT\\d{8}[A-Z0-9]{3,24}", RegexOption.IGNORE_CASE)
    private val qty = Regex("\\d{1,6}")
    private val town = Regex("[\\p{L}][\\p{L} .'-]*(?:\\s*;\\s*[\\p{L}][\\p{L} .'-]*)*")
    private val columns = Regex("\\t+| {2,}")
    // If accessibility collapses separators to a single space, identify the
    // municipality boundary using the known Grande Vitoria delivery area.
    private val towns = "(?:Serra|Fund[aã]o|Vit[oó]ria|Vila Velha|Cariacica|Viana|Guarapari|Aracruz|Santa Leopoldina|Santa Teresa|Ibira[cç]u)"
    private val flat = Regex(
        "^([A-Z]-?\\d{2}) +((?:AT)\\d{8}[A-Z0-9]{3,24}) +(\\d{1,6}) +(.+?) +(" +
            towns + "(?: *; *" + towns + ")*) +(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val flatSeven = Regex(
        "^([A-Z]-?\\d{2}) +((?:AT)\\d{8}[A-Z0-9]{3,24}) +(.+?) +(\\d{1,6}) +(\\d{1,6}) +(" +
            towns + "(?: *; *" + towns + ")*) +(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val quoted = Regex(
        "\\b(?:mensagem citada|mensagem respondida|respondeu a|respondendo a|quoted message|replying to|replied to)\\b",
        RegexOption.IGNORE_CASE
    )

    fun rows(raw: String): List<Row> {
        if (raw.isBlank() || quoted.containsMatchIn(raw)) return emptyList()
        val result = ArrayList<Row>()
        for (physical in raw.lineSequence()) {
            val line = physical.trim()
            if (line.length !in 15..1500 || !line.startsWithLetter()) continue
            val fields = if (line.contains('\t')) {
                line.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                val parts = columns.split(line).map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size in 6..7) parts else (
                    flatSeven.matchEntire(line)?.groupValues?.drop(1)
                        ?: flat.matchEntire(line)?.groupValues?.drop(1)
                        ?: continue
                )
            }
            if (fields.size !in 6..7) continue
            val c=fields[0]
            val id=fields[1]
            val count=if(fields.size==6) fields[2] else fields[3]
            val status=if(fields.size==6) fields[3] else fields[2]
            val municipality=fields[fields.size-2]
            val bairro=fields.last()
            if (!cage.matches(c) || !code.matches(id) || !qty.matches(count)) continue
            if(fields.size==7 && !qty.matches(fields[4])) continue
            if (status.isBlank() || status.none { it.isLetter() } ||
                !town.matches(municipality) || bairro.none { it.isLetter() }) continue
            // Reject reply/metadata appended to a supposedly physical table row.
            if (bairro.contains('|') || bairro.contains("...") || bairro.contains('…')) continue
            result.add(Row(c.replace("-", "").uppercase(java.util.Locale.ROOT),
                id.uppercase(java.util.Locale.ROOT), bairro))
        }
        return result
    }
    private fun String.startsWithLetter() = firstOrNull()?.isLetter() == true
}
