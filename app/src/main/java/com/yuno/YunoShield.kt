package com.yuno

import java.util.Locale

/**
 * Privacy-first, on-device comment screening.
 *
 * This is a conservative signal detector, not a verdict about a person.
 * It does not upload text, identify users, or take irreversible moderation actions.
 */
object YunoShield {
    enum class Mode { VIEWER, CHANNEL_OWNER }
    enum class Risk { NONE, LOW, REVIEW, HIGH }
    enum class Label {
        HARASSMENT,
        HATE_OR_DEHUMANIZATION,
        POSSIBLE_GROOMING_PATTERN,
        EXPLICIT_SEXUAL_REQUEST,
        POSSIBLE_MINOR_CONTEXT,
        FICTIONAL_CONTEXT,
        CRITICISM_OR_ANALYSIS
    }
    enum class Action { SHOW, SOFTEN, HIDE_LOCALLY, HOLD_FOR_HUMAN_REVIEW }

    data class Settings(
        val enabled: Boolean = false,
        val mode: Mode = Mode.VIEWER,
        val hideHarassment: Boolean = true,
        val hideHate: Boolean = true,
        val flagPossibleGrooming: Boolean = true,
        val flagSexualMinorReferences: Boolean = true,
        val softenRatherThanHide: Boolean = false,
        val customBlockedTerms: Set<String> = emptySet(),
    )

    data class Assessment(
        val risk: Risk,
        val labels: Set<Label>,
        val reasons: List<String>,
        val action: Action,
        /** Always false: a text-only heuristic must never declare a person guilty. */
        val establishesGuilt: Boolean = false,
    )

    private val fictionMarkers = listOf(
        "en esta historia", "en la novela", "en el fanfic", "personaje ficticio",
        "escena ficticia", "roleplay", "rol de", "fictional character", "in this story",
        "in the novel", "in the fanfic", "fictional scene", "screenplay"
    )
    private val analysisMarkers = listOf(
        "critico", "critica", "analisis", "denuncio", "investigacion", "fuentes",
        "contexto", "documentado", "criticism", "analysis", "reporting", "evidence"
    )
    private val harassmentMarkers = listOf(
        "te voy a encontrar", "te voy a hacer daño", "ojala te mueras", "vete a morir",
        "kill yourself", "i will find you", "i will hurt you", "you deserve to die"
    )
    private val hateMarkers = listOf(
        "no son humanos", "hay que exterminarlos", "deberian desaparecer",
        "subhuman", "exterminate them", "they are not human"
    )
    private val secrecyMarkers = listOf(
        "no le digas a tus padres", "que sea nuestro secreto", "no se lo cuentes a nadie",
        "don't tell your parents", "keep this secret", "our little secret"
    )
    private val isolationMarkers = listOf(
        "tus padres no te entienden", "aléjate de tus amigos", "no confies en ellos",
        "your parents don't understand", "stay away from your friends", "don't trust them"
    )
    private val offPlatformMarkers = listOf(
        "escribeme por privado", "pasa a whatsapp", "hablame por telegram",
        "send me your number", "move to whatsapp", "message me privately",
        "add me on snapchat", "move to discord"
    )
    private val sexualMinorMarkers = listOf(
        "manda fotos intimas", "envia una foto desnuda", "send nudes",
        "send me a nude", "show me your body"
    )
    private val minorContextMarkers = listOf(
        "tengo 13 anos", "tengo 14 anos", "tengo 15 anos", "tengo 16 anos", "tengo 17 anos",
        "soy menor", "soy menor de edad", "im 13", "im 14", "im 15", "im 16", "im 17",
        "i am a minor", "underage", "im under 18", "i am under 18"
    )

    fun assess(text: String, settings: Settings): Assessment {
        if (!settings.enabled || text.isBlank()) {
            return Assessment(Risk.NONE, emptySet(), emptyList(), Action.SHOW)
        }

        val normalized = normalize(text)
        val labels = linkedSetOf<Label>()
        val reasons = mutableListOf<String>()
        val fictional = fictionMarkers.any { normalize(it) in normalized }
        val analysis = analysisMarkers.any { normalize(it) in normalized }

        val harassment = harassmentMarkers.any { normalize(it) in normalized }
        val hate = hateMarkers.any { normalize(it) in normalized }
        val secrecy = secrecyMarkers.any { normalize(it) in normalized }
        val isolation = isolationMarkers.any { normalize(it) in normalized }
        val offPlatform = offPlatformMarkers.any { normalize(it) in normalized }
        val sexualRequest = sexualMinorMarkers.any { normalize(it) in normalized }
        val minorContext = minorContextMarkers.any { normalize(it) in normalized }

        if (harassment) {
            labels += Label.HARASSMENT
            reasons += "Amenaza o ataque personal explícito."
        }
        if (hate) {
            labels += Label.HATE_OR_DEHUMANIZATION
            reasons += "Lenguaje de deshumanización o violencia contra un grupo."
        }
        if (fictional) {
            labels += Label.FICTIONAL_CONTEXT
            reasons += "El texto parece situarse explícitamente en una obra o escena ficticia."
        }
        if (analysis && !harassment && !hate) {
            labels += Label.CRITICISM_OR_ANALYSIS
            reasons += "Hay señales de crítica, denuncia o análisis; eso no equivale por sí solo a acoso."
        }

        // A single phrase like "write me privately" is not enough. Grooming is a
        // pattern across messages and context; combine multiple distinct signals.
        val groomingSignals = listOf(secrecy, isolation, offPlatform).count { it }
        if (settings.flagPossibleGrooming && groomingSignals >= 2 && !fictional) {
            labels += Label.POSSIBLE_GROOMING_PATTERN
            reasons += "Combinación de señales de secreto, aislamiento o traslado a un canal privado. Requiere contexto y revisión humana."
        }
        if (sexualRequest && !fictional) {
            labels += Label.EXPLICIT_SEXUAL_REQUEST
            reasons += "Petición sexual explícita; por sí sola no demuestra que haya un menor involucrado."
            if (settings.flagSexualMinorReferences && minorContext) {
                labels += Label.POSSIBLE_MINOR_CONTEXT
                reasons += "El mismo texto menciona una posible edad menor de 18 años. Requiere revisión humana."
            }
        }

        val risk = when {
            Label.EXPLICIT_SEXUAL_REQUEST in labels && Label.POSSIBLE_MINOR_CONTEXT in labels -> Risk.HIGH
            Label.POSSIBLE_GROOMING_PATTERN in labels -> Risk.REVIEW
            harassment || hate -> Risk.REVIEW
            else -> Risk.NONE
        }

        val customBlocked = settings.customBlockedTerms.any { term ->
            term.isNotBlank() && normalize(term) in normalized
        }
        val action = when {
            settings.mode == Mode.CHANNEL_OWNER &&
                (risk == Risk.HIGH || risk == Risk.REVIEW || customBlocked) -> Action.HOLD_FOR_HUMAN_REVIEW
            customBlocked && settings.mode == Mode.VIEWER -> Action.HIDE_LOCALLY
            settings.mode == Mode.VIEWER && settings.softenRatherThanHide &&
                (harassment || hate || risk == Risk.REVIEW || risk == Risk.HIGH) -> Action.SOFTEN
            settings.mode == Mode.VIEWER &&
                ((settings.hideHarassment && harassment) || (settings.hideHate && hate) ||
                    (settings.flagPossibleGrooming && risk == Risk.REVIEW) ||
                    (settings.flagSexualMinorReferences && risk == Risk.HIGH)) -> Action.HIDE_LOCALLY
            else -> Action.SHOW
        }

        return Assessment(risk, labels, reasons, action)
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
}
