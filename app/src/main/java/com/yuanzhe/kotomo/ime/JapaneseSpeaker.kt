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
 * Lazy Japanese pronunciation reader backed by Android's offline-capable [TextToSpeech] engine.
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
    private var pendingKana: String? = null
    private var activeKana: String? = null
    private var focusRequest: AudioFocusRequest? = null
    private val nextId = AtomicLong(0L)

    /** Clears the transient status notice shown to the user. */
    fun clearNotice() {
        if (_state.value.noticeResId != null) {
            _state.value = _state.value.copy(noticeResId = null)
        }
    }

    /**
     * Pronounces [kana] in Japanese (`ja-JP`). Repeated taps while the same [kana] is speaking stop
     * playback instead of queuing duplicate speech; switching to a different reading flushes and
     * speaks immediately.
     */
    fun speak(kana: String) {
        val text = kana.trim()
        if (text.isEmpty()) return

        if (_state.value.active && activeKana == text) {
            stop()
            return
        }

        if (isMediaMuted()) {
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_muted)
            return
        }

        if (unavailable) {
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
            return
        }

        if (tts == null && !initializing) {
            initializing = true
            pendingKana = text
            _state.value = State(active = true, noticeResId = null)
            startEngine()
            return
        }

        if (!ready) {
            pendingKana = text
            _state.value = State(active = true, noticeResId = null)
            return
        }

        performSpeak(text)
    }

    /** Stops ongoing speech and abandons transient audio focus. */
    fun stop() {
        pendingKana = null
        activeKana = null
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

    private fun startEngine() {
        val created = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                onInit(status)
            }
        }.getOrNull()
        if (created == null) {
            initializing = false
            unavailable = true
            pendingKana = null
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
        } else {
            tts = created
        }
    }

    private fun onInit(status: Int) {
        initializing = false
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            unavailable = true
            pendingKana = null
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
            return
        }

        val langStatus = runCatching { engine.setLanguage(Locale.JAPAN) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langStatus == TextToSpeech.LANG_MISSING_DATA || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
            unavailable = true
            pendingKana = null
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
            return
        }

        selectBestJapaneseVoice(engine)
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
                _state.value = State(active = true, noticeResId = null)
            }

            override fun onDone(utteranceId: String?) {
                activeKana = null
                abandonFocus()
                _state.value = State(active = false, noticeResId = null)
            }

            @Deprecated("Deprecated in API 21")
            override fun onError(utteranceId: String?) {
                onError(utteranceId, -1)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                activeKana = null
                abandonFocus()
                _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
            }
        })

        ready = true
        val queued = pendingKana
        pendingKana = null
        if (!queued.isNullOrEmpty()) {
            performSpeak(queued)
        } else {
            _state.value = State(active = false, noticeResId = null)
        }
    }

    private fun performSpeak(kana: String) {
        val engine = tts ?: return
        requestFocus()
        val id = "kotomo-jp-${nextId.incrementAndGet()}"
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
        }
        activeKana = kana
        _state.value = State(active = true, noticeResId = null)
        val result = runCatching {
            engine.speak(kana, TextToSpeech.QUEUE_FLUSH, params, id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            activeKana = null
            abandonFocus()
            _state.value = State(active = false, noticeResId = R.string.jp_dict_tts_unavailable)
        }
    }

    private fun selectBestJapaneseVoice(engine: TextToSpeech) {
        val voices = runCatching { engine.voices }.getOrNull() ?: return
        val best = voices
            .asSequence()
            .filter { it.locale?.language == "ja" }
            .sortedWith(
                compareBy<Voice> { it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.latency },
            )
            .firstOrNull()
        if (best != null) {
            runCatching { engine.voice = best }
        }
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
