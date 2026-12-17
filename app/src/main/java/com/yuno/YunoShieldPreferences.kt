package com.yuno

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Local-only preferences and temporary human-review queue for Yuno Shield. */
object YunoShieldPreferences {
    private const val FILE = "yuno_shield_local"
    private var prefs: android.content.SharedPreferences? = null
    var settings by mutableStateOf(YunoShield.Settings())
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val store = prefs ?: return
        settings = YunoShield.Settings(
            enabled = store.getBoolean("enabled", false),
            mode = if (store.getString("mode", "VIEWER") == "CHANNEL_OWNER") YunoShield.Mode.CHANNEL_OWNER else YunoShield.Mode.VIEWER,
            hideHarassment = store.getBoolean("hide_harassment", true),
            hideHate = store.getBoolean("hide_hate", true),
            flagPossibleGrooming = store.getBoolean("flag_grooming", true),
            flagSexualMinorReferences = store.getBoolean("flag_sexual_minor", true),
            softenRatherThanHide = store.getBoolean("soften", false),
        )
    }

    fun update(
        enabled: Boolean? = null,
        mode: YunoShield.Mode? = null,
        hideHarassment: Boolean? = null,
        hideHate: Boolean? = null,
        flagPossibleGrooming: Boolean? = null,
        flagSexualMinorReferences: Boolean? = null,
        softenRatherThanHide: Boolean? = null,
    ) {
        val next = settings.copy(
            enabled = enabled ?: settings.enabled,
            mode = mode ?: settings.mode,
            hideHarassment = hideHarassment ?: settings.hideHarassment,
            hideHate = hideHate ?: settings.hideHate,
            flagPossibleGrooming = flagPossibleGrooming ?: settings.flagPossibleGrooming,
            flagSexualMinorReferences = flagSexualMinorReferences ?: settings.flagSexualMinorReferences,
            softenRatherThanHide = softenRatherThanHide ?: settings.softenRatherThanHide,
        )
        settings = next
        prefs?.edit()
            ?.putBoolean("enabled", next.enabled)
            ?.putString("mode", next.mode.name)
            ?.putBoolean("hide_harassment", next.hideHarassment)
            ?.putBoolean("hide_hate", next.hideHate)
            ?.putBoolean("flag_grooming", next.flagPossibleGrooming)
            ?.putBoolean("flag_sexual_minor", next.flagSexualMinorReferences)
            ?.putBoolean("soften", next.softenRatherThanHide)
            ?.apply()
    }
}

object YunoShieldReviewQueue {
    data class Item(val commentId: String, val author: String, val text: String, val reason: String)
    val items = mutableStateListOf<Item>()
    fun upsert(item: Item) {
        val index = items.indexOfFirst { it.commentId == item.commentId }
        if (index >= 0) items[index] = item else items.add(0, item)
        while (items.size > 100) items.removeAt(items.lastIndex)
    }
    fun dismiss(commentId: String) { items.removeAll { it.commentId == commentId } }
}
