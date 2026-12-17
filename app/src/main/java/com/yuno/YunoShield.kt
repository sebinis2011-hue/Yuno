package com.yuno

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * Yuno Shield's on-device, explainable first-pass classifier.
 *
 * This is deliberately a triage aid, not an accusation engine. It never reports,
 * bans, deletes, or uploads content. The caller decides whether to show a warning
 * or locally hide a comment. Raw comment text is never persisted here.
 */
object YunoShield {
    enum class Mode { VIEWER, CHANNEL_OWNER }
    enum class Category {
        NONE, SPAM, HARASSMENT, THREAT, POSSIBLE_GROOMING_SIGNAL, NEEDS_HUMAN_REVIEW
    }

    data class Assessment(
        val category: Category,
        val confidence: Int,
        val reasons: List<String>,
        val shouldReview: Boolean,
    )

    private const val PREFS = "yuno_shield"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MODE = "mode"
    private const val KEY_HIDE_SPAM = "hide_spam"
    private const val KEY_HIDE_HARASSMENT = "hide_harassment"
    private const val KEY_HIDE_THREATS = "hide_threats"
    private const val KEY_HIDE_GROOMING = "hide_grooming"

    @Volatile private var prefs: SharedPreferences? = null

    fun install(context: Context) {
        if (prefs == null) synchronized(this) {
            if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    val enabled: Boolean get() = prefs?.getBoolean(KEY_ENABLED, false) ?: false
    fun setEnabled(value: Boolean) { prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply() }

    var mode: Mode
        get() = runCatching { Mode.valueOf(prefs?.getString(KEY_MODE, Mode.VIEWER.name) ?: Mode.VIEWER.name) }
            .getOrDefault(Mode.VIEWER)
        set(value) { prefs?.edit()?.putString(KEY_MODE, value.name)?.apply() }

    fun setLocalHide(category: Category, hide: Boolean) {
        val key = when (category) {
            Category.SPAM -> KEY_HIDE_SPAM
            Category.HARASSMENT -> KEY_HIDE_HARASSMENT
            Category.THREAT -> KEY_HIDE_THREATS
            Category.POSSIBLE_GROOMING_SIGNAL -> KEY_HIDE_GROOMING
            else -> return
        }
        prefs?.edit()?.putBoolean(key, hide)?.apply()
    }

    fun locallyHidden(assessment: Assessment): Boolean {
        if (!enabled) return false
        val p = prefs ?: return false
        val key = when (assessment.category) {
            Category.SPAM -> KEY_HIDE_SPAM
            Category.HARASSMENT -> KEY_HIDE_HARASSMENT
            Category.THREAT -> KEY_HIDE_THREATS
            Category.POSSIBLE_GROOMING_SIGNAL -> KEY_HIDE_GROOMING
            else -> return false
        }
        return p.getBoolean(key, false)
    }

    /**
     * Small multilingual heuristic pass. Grooming signals require multiple contextual
     * indicators; a single word, fictional reference, or discussion of abuse is not enough.
     * The result is always phrased as a possible signal and must be reviewed by a person.
     */
    fun assess(text: String): Assessment {
        val normalized = text.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isBlank()) return Assessment(Category.NONE, 0, emptyList(), false)

        val reasons = mutableListOf<String>()
        val threat = listOf(
            Regex("\\b(te voy a matar|te voy a encontrar|voy a hacerte daño|i will kill you|i will hurt you)\\b"),
            Regex("\\b(mereces que te maten|you deserve to die)\\b")
        ).any { it.containsMatchIn(normalized) }
        if (threat) reasons += "Amenaza directa aparente"

        val harassment = listOf(
            Regex("\\b(cállate|callate|das asco|no vales nada|eres una basura|worthless|you are disgusting)\\b"),
            Regex("\\b(kill yourself|suicídate|suicidate)\\b")
        ).any { it.containsMatchIn(normalized) }
        if (harassment) reasons += "Insulto o ataque personal aparente"

        val spam = listOf(
            Regex("(https?://[^ ]+\\s*){3,}"),
            Regex("\\b(gana dinero rapido|free crypto|giveaway now|suscr[ií]bete y gana)\\b")
        ).any { it.containsMatchIn(normalized) }
        if (spam) reasons += "Patrón frecuente de spam"

        val adultClaim = Regex("\\b(foto(s)? desnuda(s)?|nudes?|contenido sexual|send pics|sexual pics)\\b").containsMatchIn(normalized)
        val secrecy = Regex("\\b(no le digas a tus padres|que esto sea nuestro secreto|don't tell your parents|keep this secret)\\b").containsMatchIn(normalized)
        val isolation = Regex("\\b(habla conmigo en privado|pasa a privado|dm me privately|move to private chat)\\b").containsMatchIn(normalized)
        val ageTarget = Regex("\\b(eres menor|cuantos años tienes|cu[aá]ntos a[nñ]os tienes|how old are you|are you under 18)\\b").containsMatchIn(normalized)
        val groomingSignals = listOf(adultClaim, secrecy, isolation, ageTarget).count { it }
        val grooming = groomingSignals >= 2
        if (grooming) reasons += "Varias señales contextuales que requieren revisión humana"

        // Explicit contextual caveat: discussion, education, prevention, or fiction can
        // contain the same vocabulary. Never auto-hide this category.
        val contextual = Regex("\\b(ficci[oó]n|personaje|novela|pel[ií]cula|serie|prevenci[oó]n|denunciar|educaci[oó]n|fiction|character|movie|series|prevention|report)\\b")
            .containsMatchIn(normalized)
        if (contextual && (grooming || threat || harassment)) {
            return Assessment(Category.NEEDS_HUMAN_REVIEW, 35, reasons + "El texto podría ser ficción, crítica, educación o prevención", true)
        }

        return when {
            grooming -> Assessment(Category.POSSIBLE_GROOMING_SIGNAL, 55 + groomingSignals * 8, reasons, true)
            threat -> Assessment(Category.THREAT, 88, reasons, true)
            harassment -> Assessment(Category.HARASSMENT, 72, reasons, false)
            spam -> Assessment(Category.SPAM, 70, reasons, false)
            else -> Assessment(Category.NONE, 0, emptyList(), false)
        }
    }
}
