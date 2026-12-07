package com.yuanzhe.kotomo.ai

/**
 * One request the keyboard hands to the AI screen: the text, where it sits in the field, and the
 * field it came from.
 *
 * Inputs: [start] and [end] are absolute offsets in the field; [app] and [fieldId] come from the
 * field's EditorInfo, so the answer goes back only to the same field.
 */
data class AiRequest(
    val app: String,
    val fieldId: Int,
    val text: String,
    val start: Int,
    val end: Int,
    val language: AiLanguage,
)

/** Preferred explanation output language shown in [AiActivity]'s word explanation screen. */
enum class ExplainLanguage { ZH_CN, ZH_TW, ENGLISH, JAPANESE }

/**
 * One Japanese word explanation request handed from Kotomo's dictionary view to [AiActivity].
 *
 * Inputs: [word] is the headword (base lemma), [reading] its kana reading, [pos] its localized
 * part of speech, [context] an optional surrounding sentence/surface from the composition, and
 * [outputLanguage] the initial explanation language.
 */
data class AiExplainRequest(
    val word: String,
    val reading: String,
    val pos: String,
    val context: String,
    val outputLanguage: ExplainLanguage,
)

/**
 * Carries an AI request from the keyboard to [AiActivity] and the confirmed result back, or
 * carries an in-memory [AiExplainRequest] for Japanese dictionary word explanation.
 *
 * Notes: main thread; both sides run in the app's main process. Held only in memory: nothing is
 * written to disk, a process restart drops it, and the AI screen drops an unconfirmed request when
 * it closes for good.
 */
object AiHandoff {
    /** The writing-help request the AI screen works on, or null. */
    var request: AiRequest? = null
        private set

    /** The word-explanation request the AI screen works on, or null. */
    var explainRequest: AiExplainRequest? = null
        private set

    /** The text the person confirmed with Replace, or null. */
    var result: String? = null
        private set

    /** Starts a new writing-help hand-off with [r], dropping any older one. */
    fun begin(r: AiRequest) {
        request = r
        explainRequest = null
        result = null
    }

    /** Starts a new dictionary word-explanation hand-off with [r], dropping any older one. */
    fun beginExplain(r: AiExplainRequest) {
        explainRequest = r
        request = null
        result = null
    }

    /** Records the text the person confirmed. */
    fun confirm(text: String) {
        result = text
    }

    /**
     * Returns the request with its confirmed result and clears both, or null when nothing was
     * confirmed.
     */
    fun take(): Pair<AiRequest, String>? {
        val r = request ?: return null
        val text = result ?: return null
        request = null
        result = null
        return r to text
    }

    /** Drops every in-flight hand-off (the person cancelled or closed). */
    fun clear() {
        request = null
        explainRequest = null
        result = null
    }

    /**
     * Drops any unconfirmed hand-off unless a Replace result is waiting for [take].
     * Notes: called when the AI screen is destroyed for good (not for a configuration change), so
     * the text or word does not stay in memory after the screen is gone.
     */
    fun dropUnconfirmed() {
        explainRequest = null
        if (result == null) request = null
    }
}
