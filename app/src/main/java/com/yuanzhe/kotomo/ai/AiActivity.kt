package com.yuanzhe.kotomo.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.UserManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.settings.KotomoTheme
import com.yuanzhe.kotomo.settings.LocalSettingsDark
import com.yuanzhe.kotomo.settings.SettingsStore

/**
 * Hosts writing suggestions and Japanese dictionary explanations in a foreground task.
 * The launch intent and saved instance state never carry the source, prompt or result.
 * Only an explicit confirmation can return a suggestion to the keyboard.
 */
class AiActivity : ComponentActivity() {
    private val store by lazy { SettingsStore.get(this) }
    private val memory by lazy { KeyboardMemory.get(this) }
    private val session by lazy { ViewModelProvider(this)[AiSession::class.java] }
    private var writing: AiRequest? = null
    private var explanation: AiExplainRequest? = null
    private val sourceApp get() = writing?.app ?: explanation?.app.orEmpty()

    /** Captures the exact hand-off once, including across a fold or rotation. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (session.generation != AiHandoff.generation) return finish()
        writing = AiHandoff.request
        explanation = AiHandoff.explainRequest
        if (!allowed()) return finish()
        val request = writing
        val word = explanation
        if (session.language == null) session.select(request?.language ?: checkNotNull(word).outputLanguage)
        enableEdgeToEdge()
        setContent {
            val settings by store.flow.collectAsStateWithLifecycle()
            val apps by memory.flow.collectAsStateWithLifecycle()
            if (session.generation != AiHandoff.generation || !settings.ai.enabled || settings.incognito || apps.app(sourceApp).incognito) {
                LaunchedEffect(Unit) { closeScreen() }
                return@setContent
            }
            BackHandler { closeScreen() }
            KotomoTheme(settings.expressive, settings.appearance, { choice -> store.set { it.copy(appearance = choice) } }) {
                val dark = LocalSettingsDark.current
                DisposableEffect(dark) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                    onDispose {}
                }
                val language = checkNotNull(session.language)
                if (request != null) {
                    AiScreen(
                        request, language, session.action, session.state,
                        onLanguage = session::select, onAction = { start(action = it) },
                        onRetry = { start() }, onDownload = { start(download = true) },
                        onStop = { session.stop() }, onCopy = ::copyResult,
                        onReplace = { text ->
                            if (foreground() && session.canTransfer(text)) {
                                AiHandoff.confirm(request, text)
                                closeScreen()
                            }
                        },
                        onClose = ::closeScreen,
                    )
                } else if (word != null) {
                    AiExplainScreen(
                        word, language, session.state,
                        onLanguage = { if (language != it) { session.select(it); start() } },
                        onRetry = { start() }, onDownload = { start(download = true) },
                        onStop = { session.stop() }, onCopy = ::copyResult, onClose = ::closeScreen,
                    )
                }
            }
        }
    }

    /** Requires the original request and current privacy settings, including per-app incognito. */
    private fun allowed(): Boolean {
        val same = writing?.let { it === AiHandoff.request } ?: explanation?.let { it === AiHandoff.explainRequest }
        return same == true && getSystemService(UserManager::class.java).isUserUnlocked &&
            store.current.ai.enabled && !store.current.incognito && !memory.current.app(sourceApp).incognito
    }

    /** Checks the live activity immediately before an inference, download or transfer. */
    private fun foreground() = !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && allowed()

    /** Starts only a dictionary request on first focus. Writing always waits for an action. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || isFinishing) return
        if (!allowed()) return closeScreen()
        if (explanation != null && session.state == AiState.Idle && foreground()) start()
    }

    /** Creates a client for this operation only. The keyboard never owns a model. */
    private fun start(action: AiAction? = session.action, download: Boolean = false) {
        if (!foreground()) return
        val language = checkNotNull(session.language)
        val request = writing
        val word = explanation
        if (request != null && action == null) return
        session.start(lifecycleScope, action, ::foreground) {
            if (word != null || language.chinese) {
                GenAiPrompt().use { client ->
                    runModel(download, ::foreground, client::status, client::download) {
                        if (word != null) {
                            val raw = client.explain(word.copy(outputLanguage = language))
                            listOfNotNull(explanationOutput(raw)?.takeIf { it.safe })
                        } else {
                            val source = checkNotNull(request).text
                            writingSuggestions(source, client.write(checkNotNull(action), source, language), language)
                        }
                    }
                }
            } else {
                val source = checkNotNull(request).text
                val operation = checkNotNull(action)
                GenAi(applicationContext, language).use { client ->
                    runModel(download, ::foreground, { client.status(operation) }, { client.download(operation, it) }) {
                        writingSuggestions(source, client.run(operation, source), language)
                    }
                }
            }
        }
    }

    /** Copies the exact current plain-text body at the user's request. */
    private fun copyResult(text: String) {
        if (!foreground() || !session.canTransfer(text)) return
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.ai_copied, Toast.LENGTH_SHORT).show()
    }

    /** Drops pending work before returning focus to the host. A confirmed result survives until take. */
    private fun closeScreen() {
        if (isFinishing) return
        session.stop()
        if (writing != null && writing === AiHandoff.request && AiHandoff.result != null) {
            // Keep just the numeric generation in the timer, never the activity, editor or text.
            val id = session.generation
            android.os.Handler(mainLooper).postDelayed({ AiHandoff.expireConfirmation(id) }, RETURN_TIMEOUT_MS)
        }
        (writing ?: explanation)?.let(AiHandoff::dropUnconfirmed)
        finish()
    }

    /** Stops in-flight requests on loss of foreground without automatically retrying on resume. */
    override fun onPause() {
        session.stop(AiFailure.BACKGROUND)
        super.onPause()
    }

    /** Avoids leaving a request in a hidden task, while keeping the live session across rotation. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) closeScreen()
    }

    /** A superseded activity can only release its own unconfirmed request. */
    override fun onDestroy() {
        if (!isChangingConfigurations) (writing ?: explanation)?.let(AiHandoff::dropUnconfirmed)
        super.onDestroy()
    }

    private companion object {
        const val RETURN_TIMEOUT_MS = 10_000L
    }
}
