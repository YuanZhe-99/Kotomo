package com.yuanzhe.kotomo.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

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

/** Shares the four writing languages with the independent word explanation picker. */
typealias ExplainLanguage = AiLanguage

/**
 * One Japanese word explanation request handed from Kotomo's dictionary view to [AiActivity].
 *
 * Inputs: [word] is the headword (base lemma), [reading] its kana reading, [pos] its localized
 * part of speech, [context] an optional surrounding sentence/surface from the composition, and
 * [outputLanguage] the initial explanation language. [app] identifies the source for privacy
 * checks in the foreground activity and is never part of the prompt.
 */
data class AiExplainRequest(
    val word: String,
    val reading: String,
    val pos: String,
    val context: String,
    val outputLanguage: ExplainLanguage,
    val app: String = "",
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
    /** Invalidates retained screens and late callbacks without capturing a previous editor's text. */
    internal var generation by mutableLongStateOf(0L)
        private set

    /** The writing-help request the AI screen works on, or null. */
    var request: AiRequest? = null
        private set

    /** The word-explanation request the AI screen works on, or null. */
    var explainRequest: AiExplainRequest? = null
        private set

    /** The text the person confirmed with Replace, or null. */
    var result: String? = null
        private set

    /** Lets the keyboard release a suspended dictionary if closing the activity never restores focus. */
    private var explanationClosed: (() -> Unit)? = null

    /** Starts a new writing-help hand-off with [r], dropping any older one. */
    fun begin(r: AiRequest) {
        clear()
        request = r
    }

    /** Starts a new dictionary word-explanation hand-off with [r], dropping any older one. */
    fun beginExplain(r: AiExplainRequest, onClosed: (() -> Unit)? = null) {
        clear()
        explainRequest = r
        explanationClosed = onClosed
    }

    /** Accepts the first changed suggestion from this exact screen request, even across equal inputs. */
    fun confirm(owner: AiRequest, text: String) {
        if (request !== owner || result != null || text.isBlank() || text == owner.text) return
        result = text
    }

    /**
     * Returns the request with its confirmed result and clears both, or null when nothing was
     * confirmed.
     */
    fun take(): Pair<AiRequest, String>? {
        val r = request ?: return null
        val text = result ?: return null
        clear()
        return r to text
    }

    /** Forgets an unclaimed confirmation if its editor never resumed. */
    internal fun expireConfirmation(id: Long) {
        if (id == generation && result != null) clear()
    }

    /** Discards all transient input and output when the session is invalidated. */
    fun clear() {
        if (request != null || explainRequest != null) generation++
        request = null
        explainRequest = null
        result = null
        val notify = explanationClosed
        explanationClosed = null
        notify?.invoke()
    }

    /**
     * Drops only the closing screen's unconfirmed input. A delayed close from an older screen
     * cannot cancel a newer request, even when its content is identical.
     */
    fun dropUnconfirmed(owner: Any) {
        if (explainRequest === owner || (request === owner && result == null)) clear()
    }
}
