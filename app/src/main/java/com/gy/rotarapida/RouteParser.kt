package com.gy.rotarapida

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

data class ScreenText(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerY: Int get() = (top + bottom) / 2
}

data class RouteResult(
    val neighborhood: String,
    val cage: String,
    val priorityIndex: Int
)

object RouteParser {
    private val v79Marks=Regex("""\p{Mn}+""")
    private val v79NonAlnum=Regex("""[^a-z0-9\s]""")
    private val v79Spaces=Regex("""\s+""")

    data class PlainParseDiagV34(
        val totalNs:Long=0L,
        val linePrepNs:Long=0L,
        val priorityNs:Long=0L,
        val cageNs:Long=0L,
        val winnerNs:Long=0L,
        val rawTexts:Int=0,
        val lines:Int=0,
        val priorityCalls:Int=0,
        val cageCalls:Int=0,
        val candidates:Int=0
    )

    @Volatile var lastPlainParseDiagV34=PlainParseDiagV34()
        private set

    private data class PriorityRule(
        val name: String,
        val requiredTokens: List<String>
    )

    private val stopTokensV55 = setOf("de", "da", "do", "das", "dos", "e")

    private fun buildPriorityRuleV55(name: String): PriorityRule {
        val normalized = normalize(name)

        // Preserve the tolerant matching already validated in v51/v54 for the
        // default neighborhoods. Custom names use token-prefix matching below.
        val required = when (normalized) {
            "valparaiso" -> listOf("valpar")
            "colina de laranjeiras" -> listOf("colina")
            "praia da baleia" -> listOf("bale")
            "morada de laranjeiras" -> listOf("morada")
            "eurico" -> listOf("euric")
            "manoel plaza" -> listOf("plaza")
            "rosario" -> listOf("rosar")
            "rosario de fatima" -> listOf("rosar")
            "mata da praia" -> listOf("mata", "praia")
            "republica" -> listOf("republic")
            else -> {
                val tokens = normalized
                    .split(" ")
                    .filter { it.isNotBlank() && it !in stopTokensV55 }
                    .map { token ->
                        if (token.length >= 6) token.take(5) else token
                    }
                if (tokens.isEmpty()) listOf(normalized) else tokens
            }
        }

        return PriorityRule(name.trim(), required)
    }

    @Volatile
    private var priorities: List<PriorityRule> = listOf(
        "Eurico",
        "Rosario",
        "Manoel Plaza",
        "Mata da Praia",
        "Praia da Baleia",
        "Morada de Laranjeiras"
    ).map(::buildPriorityRuleV55)

    fun configurePriorities(names: List<String>) {
        val clean = names
            .map { it.trim() }
            .filter { it.isNotBlank() }

        if (clean.isNotEmpty()) {
            priorities = clean.map(::buildPriorityRuleV55)
        }
    }

    fun matchPriority(text: String): Pair<Int, String>? =
        priorityFor(text)


    private val cageRegex =
        Regex("""(?<![A-Z0-9])([A-Z])[-.\s]?(\d{2})(?![A-Z0-9])""")

    private val cageIFallbackRegex =
        Regex("""(?<![A-Z0-9])1[-.\s](\d{2})(?![A-Z0-9])""")

    fun normalize(value: String): String {
        // V79: no changes to Unicode normalization or matching rules.
        if (value.all { it.code <= 127 }) {
            val out=StringBuilder(value.length)
            var pending=false
            for (raw in value) {
                val ch=if(raw in 'A'..'Z') (raw.code+32).toChar() else raw
                if (ch in 'a'..'z' || ch in '0'..'9') {
                    if (pending && out.isNotEmpty()) out.append(' ')
                    out.append(ch)
                    pending=false
                } else if (out.isNotEmpty()) {
                    pending=true
                }
            }
            return out.toString()
        }
        val decomposed = Normalizer.normalize(
            value.lowercase(Locale.ROOT).trim(),
            Normalizer.Form.NFD
        )
        return decomposed
            .replace(v79Marks, "")
            .replace(v79NonAlnum, " ")
            .replace(v79Spaces, " ")
            .trim()
    }

    fun extractCage(value: String): String? {
        val upper = value.uppercase(Locale.ROOT).trim()
        val match = cageRegex.find(upper)
        if (match != null) {
            return match.groupValues[1] + match.groupValues[2]
        }

        val iFallback = cageIFallbackRegex.find(upper) ?: return null
        return "I" + iFallback.groupValues[1]
    }

    private fun editDistanceAtMostOne(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false

        var i = 0
        var j = 0
        var edits = 0

        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                i++
                j++
                continue
            }

            edits++
            if (edits > 1) return false

            when {
                a.length > b.length -> i++
                b.length > a.length -> j++
                else -> {
                    i++
                    j++
                }
            }
        }

        if (i < a.length || j < b.length) edits++
        return edits <= 1
    }

    private fun containsTokenApprox(normalized: String, token: String): Boolean {
        if (normalized.contains(token)) return true
        if (token.length < 5) return false

        // v66.2: Rosário de Fátima apareceu numa tabela real acima de Mata da Praia,
        // mas o OCR denso escolheu Mata. A causa mais provável é o ML Kit quebrar
        // "Rosário" dentro da própria palavra (ex.: "Rosa rio"), caso em que a
        // proteção v57 corretamente rejeita a palavra curta "rosa".
        //
        // Para o token específico "rosar", tentamos também a linha sem espaços e
        // aceitamos uma janela de 5 letras com no máximo 1 erro. Isso recupera
        // "rosa rio"/"rosano"/"rosár io" sem reabrir o falso positivo Feu Rosa:
        // "feu rosa" -> "feurosa", que não contém/faz fuzzy com "rosar".
        if (token == "rosar") {
            val compact = normalized.replace(" ", "")
            if (compact.contains(token)) return true

            if (compact.length >= token.length) {
                for (i in 0..(compact.length - token.length)) {
                    val w = compact.substring(i, i + token.length)
                    if (editDistanceAtMostOne(w, token)) return true
                }
            }
        }

        return normalized
            .split(' ')
            .filter { it.isNotBlank() }
            .any { word ->
                // v57 preservado: "rosa" isolado nao casa com "rosar".
                if (word.length < token.length && token.startsWith(word)) {
                    false
                } else {
                    editDistanceAtMostOne(word, token)
                }
            }
    }

    private fun isFeuRosaNormalizedV684(n: String): Boolean {
        if (!n.contains("feu") && !n.contains("fev")) return false
        val words = n.split(' ')
        for (i in 0 until words.size - 1) {
            val first = words[i]
            val second = words[i + 1]
            if ((first == "feu" || first == "fev") &&
                (second.startsWith("rosa") || second.startsWith("roza"))) {
                return true
            }
        }
        return false
    }

    fun isFeuRosaRowV684(text: String): Boolean =
        isFeuRosaNormalizedV684(normalize(text))

    private fun priorityFor(text: String): Pair<Int, String>? {
        val normalized = normalize(text)
        if (normalized.isBlank()) return null

        val feuRosaV684 = isFeuRosaNormalizedV684(normalized)
        priorities.forEachIndexed { index, rule ->
            if (feuRosaV684 && "rosar" in rule.requiredTokens) return@forEachIndexed
            if (rule.requiredTokens.all { token -> containsTokenApprox(normalized, token) }) {
                return index to rule.name
            }
        }

        return null
    }

    /**
     * Primeiro tenta o caso ideal: cada linha contém gaiola + bairro.
     * Isso é o que normalmente acontece quando o WhatsApp expõe a mensagem
     * de texto como um bloco com quebras de linha.
     */
    private fun normalizePlainLineV36(value: String): Pair<String, Boolean> {
        var ascii=true
        for(ch in value){
            if(ch.code>127){
                ascii=false
                break
            }
        }
        if(!ascii)return normalize(value) to false

        val out=StringBuilder(value.length)
        var separatorPending=false
        for(rawCh in value){
            val ch=if(rawCh in 'A'..'Z') (rawCh.code+32).toChar() else rawCh
            val alnum=(ch in 'a'..'z') || (ch in '0'..'9')
            if(alnum){
                if(separatorPending && out.isNotEmpty())out.append(' ')
                out.append(ch)
                separatorPending=false
            }else if(out.isNotEmpty()){
                // On ASCII input, whitespace and punctuation are both separators
                // after the original regex pipeline and collapse to one space.
                separatorPending=true
            }
        }
        return out.toString() to true
    }

    private fun priorityForNormalizedV36(normalized: String): Pair<Int, String>? {
        if(normalized.isBlank())return null
        val feuRosaV684 = isFeuRosaNormalizedV684(normalized)
        priorities.forEachIndexed { index, rule ->
            if (feuRosaV684 && "rosar" in rule.requiredTokens) return@forEachIndexed
            if(rule.requiredTokens.all { normalized.contains(it) }){
                return index to rule.name
            }
        }
        return null
    }

    data class PlainParseDiagV36(
        val normalizeNs:Long=0L,
        val priorityMatchNs:Long=0L,
        val asciiFastCalls:Int=0,
        val unicodeFallbackCalls:Int=0
    )

    @Volatile var lastPlainParseDiagV36=PlainParseDiagV36()
        private set

    fun parsePlainTexts(texts: List<String>): RouteResult? {
        val v34totalStart=System.nanoTime()
        var v34linePrepNs=0L
        var v34priorityNs=0L
        var v34cageNs=0L
        var v34winnerNs=0L
        var v34lines=0
        var v34priorityCalls=0
        var v34cageCalls=0
        var v36normalizeNs=0L
        var v36priorityMatchNs=0L
        var v36asciiFastCalls=0
        var v36unicodeFallbackCalls=0
        val candidates = mutableListOf<Triple<Int, String, String>>()

        for (raw in texts) {
            val v34lineStart=System.nanoTime()
            val lines = raw
                .replace("\r", "\n")
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            v34linePrepNs+=System.nanoTime()-v34lineStart
            v34lines+=lines.size

            for (line in lines) {
                val v36normalizeStart=System.nanoTime()
                val normalizedResult=normalizePlainLineV36(line)
                v36normalizeNs+=System.nanoTime()-v36normalizeStart
                if(normalizedResult.second)v36asciiFastCalls++ else v36unicodeFallbackCalls++

                val v36priorityStart=System.nanoTime()
                val priority=priorityForNormalizedV36(normalizedResult.first)
                v36priorityMatchNs+=System.nanoTime()-v36priorityStart
                v34priorityCalls++
                if(priority==null)continue

                val v34cageStart=System.nanoTime()
                val cage = extractCage(line)
                v34cageNs+=System.nanoTime()-v34cageStart
                v34cageCalls++
                if(cage==null)continue
                candidates += Triple(priority.first, priority.second, cage)
            }
        }

        v34priorityNs=v36normalizeNs+v36priorityMatchNs
        val v34winnerStart=System.nanoTime()
        val result=if(candidates.isEmpty()){
            null
        }else{
            val topPriority = candidates.minOf { it.first }
            val winner=candidates.lastOrNull { it.first == topPriority }
            if(winner==null) null else RouteResult(winner.second,winner.third,winner.first)
        }
        v34winnerNs=System.nanoTime()-v34winnerStart
        val v34totalNs=System.nanoTime()-v34totalStart
        lastPlainParseDiagV34=PlainParseDiagV34(
            totalNs=v34totalNs,
            linePrepNs=v34linePrepNs,
            priorityNs=v34priorityNs,
            cageNs=v34cageNs,
            winnerNs=v34winnerNs,
            rawTexts=texts.size,
            lines=v34lines,
            priorityCalls=v34priorityCalls,
            cageCalls=v34cageCalls,
            candidates=candidates.size
        )
        lastPlainParseDiagV36=PlainParseDiagV36(
            normalizeNs=v36normalizeNs,
            priorityMatchNs=v36priorityMatchNs,
            asciiFastCalls=v36asciiFastCalls,
            unicodeFallbackCalls=v36unicodeFallbackCalls
        )
        return result
    }

    /**
     * Fallback visual: bairro e gaiola podem aparecer em elementos separados.
     * Escolhe PRIMEIRO o bairro de maior prioridade. Só então procura a gaiola
     * na mesma altura. Se essa gaiola não estiver legível, NÃO troca por um
     * bairro de prioridade menor.
     */
    fun parseImageScreenTexts(items: List<ScreenText>): RouteResult? {
        if (items.isEmpty()) return null

        val neighborhoodHits = items.mapNotNull { item ->
            val priority = priorityFor(item.text) ?: return@mapNotNull null
            Triple(priority.first, priority.second, item)
        }

        if (neighborhoodHits.isEmpty()) return null

        val topPriority = neighborhoodHits.minOf { it.first }
        val chosen = neighborhoodHits
            .filter { it.first == topPriority }
            .maxByOrNull { it.third.top }
            ?: return null

        val neighborhoodItem = chosen.third

        // Caso o ML Kit tenha colocado gaiola + bairro no mesmo elemento/linha.
        extractCage(neighborhoodItem.text)?.let { cage ->
            return RouteResult(chosen.second, cage, chosen.first)
        }

        val rowHeight = (neighborhoodItem.bottom - neighborhoodItem.top).coerceAtLeast(1)
        val yTolerance = maxOf(7, (rowHeight * 0.65f).toInt())

        val cages = items.mapNotNull { item ->
            // A coluna Gaiola fica sempre a esquerda da coluna Bairro.
            if (item.left >= neighborhoodItem.left) return@mapNotNull null

            val cage = extractCage(item.text) ?: return@mapNotNull null
            cage to item
        }

        val nearest = cages
            .filter { (_, item) ->
                abs(item.centerY - neighborhoodItem.centerY) <= yTolerance
            }
            .minWithOrNull(
                compareBy<Pair<String, ScreenText>>(
                    { abs(it.second.centerY - neighborhoodItem.centerY) },
                    { it.second.left }
                )
            )

        val cage = nearest?.first ?: return null
        return RouteResult(chosen.second, cage, chosen.first)
    }

    fun parseScreenTexts(items: List<ScreenText>, screenHeight: Int): RouteResult? {
        parsePlainTexts(items.map { it.text })?.let { return it }

        val neighborhoodHits = items.mapNotNull { item ->
            val priority = priorityFor(item.text) ?: return@mapNotNull null
            Triple(priority.first, priority.second, item)
        }

        if (neighborhoodHits.isEmpty()) return null

        val topPriority = neighborhoodHits.minOf { it.first }
        val chosen = neighborhoodHits
            .filter { it.first == topPriority }
            .maxByOrNull { it.third.top }
            ?: return null

        val neighborhoodItem = chosen.third

        extractCage(neighborhoodItem.text)?.let { cage ->
            return RouteResult(chosen.second, cage, chosen.first)
        }

        val yTolerance = maxOf(24, (screenHeight * 0.025).toInt())

        val cages = items.mapNotNull { item ->
            val cage = extractCage(item.text) ?: return@mapNotNull null
            cage to item
        }

        val nearest = cages
            .filter { (_, item) ->
                abs(item.centerY - neighborhoodItem.centerY) <= yTolerance
            }
            .minWithOrNull(
                compareBy<Pair<String, ScreenText>>(
                    { abs(it.second.centerY - neighborhoodItem.centerY) },
                    { it.second.left }
                )
            )

        val cage = nearest?.first ?: return null
        return RouteResult(chosen.second, cage, chosen.first)
    }
}
