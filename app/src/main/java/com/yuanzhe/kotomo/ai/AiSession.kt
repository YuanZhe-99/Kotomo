package com.yuanzhe.kotomo.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The visible stage of the latest request. Only Done can carry transferable text. */
internal sealed interface AiState {
    /** No action requested. */
    data object Idle : AiState
    /** Checking the model for the chosen action and language. */
    data object Checking : AiState
    /** Waiting for an explicit download decision. */
    data object NeedsDownload : AiState
    /** Download progress, indeterminate until the size is known. */
    data class Downloading(val fraction: Float?) : AiState
    /** Generating a result in the foreground. */
    data object Working : AiState
    /** Completed suggestions, empty when the writing already matches. */
    data class Done(val suggestions: List<AiOutput>) : AiState
    /** A recoverable failure or a device limitation. */
    data class Failed(val failure: AiFailure) : AiState
}

/**
 * Keeps the current choice and preview in memory across configuration changes.
 * The activity owns each job. Job cancellation also fences callbacks from non-cooperative clients.
 */
internal class AiSession : ViewModel() {
    /** Only the same hand-off may recover this preview after a configuration change. */
    val generation = AiHandoff.generation
    var language by mutableStateOf<AiLanguage?>(null)
        private set
    var action by mutableStateOf<AiAction?>(null)
        private set
    var state by mutableStateOf<AiState>(AiState.Idle)
        private set
    private var job: Job? = null

    /** Changes language without running a writing action or retaining its previous preview. */
    fun select(next: AiLanguage) {
        if (language == next) return
        stop()
        language = next
        action = null
        state = AiState.Idle
    }

    /** Cancels only an active operation, preserving a finished suggestion through rotation. */
    fun stop(reason: AiFailure = AiFailure.CANCELLED) {
        job?.cancel()
        job = null
        if (state == AiState.Checking || state == AiState.Working || state is AiState.Downloading) {
            state = AiState.Failed(reason)
        }
    }

    /** Accepts only a validated body belonging to the current completed request. */
    fun canTransfer(text: String) = (state as? AiState.Done)?.suggestions?.any { it.safe && it.plain == text } == true

    /** Replaces any running request and rejects late results, including late failures. */
    fun start(scope: CoroutineScope, operation: AiAction?, allowed: () -> Boolean, task: suspend AiSession.() -> AiState) {
        stop()
        action = operation
        state = AiState.Checking
        job = scope.launch {
            val result = try {
                if (allowed()) GenAi.call { task() } else AiState.Failed(AiFailure.BACKGROUND)
            } catch (e: CancellationException) {
                AiState.Failed(AiFailure.CANCELLED)
            } catch (e: AiException) {
                AiState.Failed(e.failure)
            }
            ensureActive()
            state = if (allowed()) result else AiState.Failed(AiFailure.BACKGROUND)
        }
    }

    /**
     * Runs the same explicit-consent flow for the specialised and prompt clients.
     * Status may change while the download is in progress. Each suspension is a new privacy boundary.
     */
    suspend fun runModel(
        approved: Boolean,
        allowed: () -> Boolean,
        status: suspend () -> AiStatus,
        download: suspend ((Long, Long) -> Unit) -> Unit,
        generate: suspend () -> List<AiOutput>,
    ): AiState {
        var availability = status()
        currentCoroutineContext().ensureActive()
        if (availability == AiStatus.DOWNLOADABLE || availability == AiStatus.DOWNLOADING) {
            if (!approved) return AiState.NeedsDownload
            if (!allowed()) return AiState.Failed(AiFailure.BACKGROUND)
            state = AiState.Downloading(null)
            coroutineScope {
                download { done, total ->
                    // Dispatch the specialised client's callbacks to the owning main-thread job.
                    launch {
                        if (state is AiState.Downloading) {
                            state = AiState.Downloading(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null)
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!allowed()) return AiState.Failed(AiFailure.BACKGROUND)
            availability = status()
            currentCoroutineContext().ensureActive()
        }
        if (availability != AiStatus.AVAILABLE) return AiState.Failed(AiFailure.UNAVAILABLE)
        if (!allowed()) return AiState.Failed(AiFailure.BACKGROUND)
        state = AiState.Working
        return AiState.Done(generate())
    }
}

/** Keeps distinct, safe suggestions in model order and distinguishes a rejected answer from no edit. */
internal fun writingSuggestions(source: String, raw: List<String>, language: AiLanguage): List<AiOutput> {
    val parsed = raw.mapNotNull { writingOutput(source, it, language) }
    val accepted = parsed.filter { it.safe && it.plain != source }.distinctBy { it.plain }
    if (accepted.isEmpty() && parsed.none { it.plain == source }) throw AiException(AiFailure.FAILED, null)
    return accepted
}
