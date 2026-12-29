package com.yuanzhe.kotomo.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.annotation.StringRes
import com.yuanzhe.kotomo.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Lazy pronunciation reader using only installed, offline voices for Japanese, Chinese and English.
 *
 * Notes:
 * - Instantiates [TextToSpeech] lazily on first [speak] request so keyboard startup pays zero cost.
 * - Uses transient ducking audio focus (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) so background music is
 *   never killed, and always passes the exact selected kana reading so alternate readings such as
 *   `いく` and `ゆく` pronounce faithfully.
 */
class JapaneseSpeaker(private val context: Context) {
    /** Observable UI state for the pronunciation speaker button and inline notices. */
    data class State(
        val active: Boolean = false,
        @param:StringRes val noticeResId: Int? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var tts: TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var unavailable = false
    private var pending: Pair<String, Locale>? = null
    private var active: Pair<String, Locale>? = null
    @Volatile private var activeId: String? = null
    private var focusRequest: AudioFocusRequest? = null
    private val nextId = AtomicLong(0L)

    /** Clears the transient status notice shown to the user. */
    fun clearNotice() {
        if (_state.value.noticeResId != null) {
            _state.value = _state.value.copy(noticeResId = null)
        }
    }

    /**
     * Pronounces a Japanese reading or a Chinese or English word. Tapping the active word again stops
     * playback instead of queuing duplicate speech; switching to a different reading flushes and
     * speaks immediately.
     */
    fun speak(kana: String, locale: Locale = Locale.JAPAN) {
        val text = kana.trim()
        if (text.isEmpty()) return
        val request = text to locale
        if (_state.value.active && (active == request || pending == request)) {
            stop()
            return
        }
        if (_state.value.active) stop()

        if (isMediaMuted()) {
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_muted)
            return
        }

        if (unavailable) {
            _state.value = State(noticeResId = R.string.study_voice_missing)
            return
        }

        if (tts == null && !initializing) {
            initializing = true
            pending = request
            _state.value = State(active = true, noticeResId = null)
            startEngine()
            return
        }

        if (!ready) {
            pending = request
            _state.value = State(active = true, noticeResId = null)
            return
        }

        performSpeak(request)
    }

    /** Stops ongoing speech and abandons transient audio focus. */
    fun stop() {
        pending = null
        active = null
        activeId = null
        runCatching { tts?.stop() }
        abandonFocus()
        _state.value = State(active = false, noticeResId = null)
    }

    /** Shuts down the underlying [TextToSpeech] client (call from IME service `onDestroy`). */
    fun shutdown() {
        stop()
        ready = false
        initializing = false
        runCatching { tts?.shutdown() }
        tts = null
    }

    /** Connects to Android speech services on the first explicit request. */
    private fun startEngine() {
        val created = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                onInit(status)
            }
        }.getOrNull()
        if (created == null) {
            initializing = false
            unavailable = true
            pending = null
            _state.value = State(noticeResId = R.string.study_voice_missing)
        } else {
            tts = created
        }
    }

    /** Plays the pending request only if the panel has not already canceled it. */
    private fun onInit(status: Int) {
        initializing = false
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            unavailable = true
            pending = null
            _state.value = State(noticeResId = R.string.study_voice_missing)
            return
        }

        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeId) return
                _state.value = State(active = true, noticeResId = null)
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeId) return
                activeId = null
                active = null
                abandonFocus()
                _state.value = State(active = false, noticeResId = null)
            }

            @Deprecated("Deprecated in API 21")
            override fun onError(utteranceId: String?) {
                onError(utteranceId, -1)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null || utteranceId != activeId) return
                activeId = null
                active = null
                abandonFocus()
                _state.value = State(noticeResId = R.string.study_voice_missing)
            }
        })

        ready = true
        val queued = pending
        pending = null
        if (queued != null) {
            performSpeak(queued)
        } else {
            _state.value = State(active = false, noticeResId = null)
        }
    }

    /** Refuses playback before passing any text to a speech engine lacking an installed local voice. */
    private fun performSpeak(request: Pair<String, Locale>) {
        val engine = tts ?: return
        if (!selectOfflineVoice(engine, request.second)) {
            _state.value = State(noticeResId = R.string.study_voice_missing)
            return
        }
        requestFocus()
        val id = "kotomo-study-${nextId.incrementAndGet()}"
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
        }
        activeId = id
        active = request
        _state.value = State(active = true, noticeResId = null)
        val result = runCatching {
            engine.speak(request.first, TextToSpeech.QUEUE_FLUSH, params, id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            activeId = null
            active = null
            abandonFocus()
            _state.value = State(noticeResId = R.string.study_voice_missing)
        }
    }

    /** Prefers an exact region match and never falls back to a network or uninstalled voice. */
    private fun selectOfflineVoice(engine: TextToSpeech, locale: Locale): Boolean {
        val voices = runCatching { engine.voices }.getOrNull() ?: return false
        val best = voices
            .asSequence()
            .filter { it.locale?.language == locale.language && !it.isNetworkConnectionRequired &&
                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
            .sortedWith(
                compareByDescending<Voice> { it.locale == locale }
                    .thenByDescending { it.quality }
                    .thenBy { it.latency },
            )
            .firstOrNull() ?: return false
        return runCatching { engine.setVoice(best) == TextToSpeech.SUCCESS && engine.voice?.name == best.name }.getOrDefault(false)
    }

    private fun isMediaMuted(): Boolean {
        val am = audioManager ?: return false
        return runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }.getOrDefault(false)
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .build()
            focusRequest = req
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest
            focusRequest = null
            if (req != null) runCatching { am.abandonAudioFocusRequest(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }
}
