package com.gy.rotarapida

internal data class AnswerCheck(val answers:Map<String,String>, val errors:List<String>)

internal fun validateAnswers(files:Set<String>, priorities:List<String>, draft:String):AnswerCheck {
    val answers=linkedMapOf<String,String>()
    val errors=mutableListOf<String>()
    if(files.isEmpty()) return AnswerCheck(answers,listOf("Nenhuma imagem selecionada. Toque em Selecionar imagens ou Selecionar em Arquivos."))
    if(priorities.isEmpty()) errors+="Informe pelo menos um bairro na lista de prioridades."
    val seen=mutableSetOf<String>()
    draft.lines().forEachIndexed { index, raw ->
        if(raw.isBlank()) return@forEachIndexed
        val fields=raw.split('|')
        val file=fields.first()
        val value=fields.drop(1).map { it.trim() }
        val reason=when {
            file !in files -> "arquivo não selecionado"
            !seen.add(file) -> "gabarito repetido"
            value==listOf("-") -> null
            value.isEmpty() || value==listOf("?") || value.first().isBlank() -> "falta o gabarito. Use bairro|gaiola ou -"
            value.size!=2 -> "use arquivo|bairro|gaiola ou arquivo|-"
            value[0] !in priorities -> "bairro '${value[0]}' ausente das prioridades"
            !Regex("[A-Z][0-9]{2}").matches(value[1]) -> "gaiola '${value[1]}' inválida. Use uma letra maiúscula e dois dígitos, como B03"
            else -> null
        }
        if(reason!=null) errors+="Linha ${index+1}, $file — $reason."
        else answers[file]=value.joinToString("|")
    }
    (files-seen).forEach { errors+="$it — falta a linha do gabarito." }
    return AnswerCheck(answers,errors)
}
