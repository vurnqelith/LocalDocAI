package com.localdoc.ai.data.llm

import android.util.Log
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.LlmEngineStatus
import com.localdoc.ai.domain.model.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class NativeModelInfo(
    val name: String,
    val architecture: String,
    val description: String,
    val chatTemplate: String,
    val parameterCount: Long,
    val trainingContextLength: Int
)

data class PromptMessage(
    val role: MessageRole,
    val content: String
)

data class StreamTokenEvent(
    val token: String = "",
    val isFinished: Boolean = false,
    val tokensPerSecond: Float = 0f,
    val error: String? = null
)

/**
 * Thread-safe Kotlin wrapper around liblocaldoc_llama.so (llama.cpp JNI bridge).
 * All native calls execute on a dedicated single-thread dispatcher so KV cache mutations,
 * model swaps, and streaming generation never race on ARM64 memory.
 */
@Singleton
class LlamaEngine @Inject constructor() {

    fun interface TokenCallback {
        fun onToken(token: String): Boolean
    }

    private val nativeDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LocalDoc-LlamaThread").apply { priority = Thread.NORM_PRIORITY + 1 }
    }.asCoroutineDispatcher()

    private val cancelledFlag = AtomicBoolean(false)

    private val _status = MutableStateFlow(
        LlmEngineStatus(
            nativeLibraryLoaded = isNativeLibraryLoaded,
            lastError = if (isNativeLibraryLoaded) null else nativeLoadErrorMessage
        )
    )
    val status: StateFlow<LlmEngineStatus> = _status.asStateFlow()

    data class LowRamLoadPlan(
        val contextWindow: Int,
        val batchSize: Int,
        val threads: Int,
        val useQ8KvCache: Boolean,
        val notice: String?
    )

    suspend fun loadModel(
        modelId: Long,
        modelName: String,
        modelFilePath: String,
        settings: InferenceSettings,
        availableRamBytes: Long = Long.MAX_VALUE
    ): Result<NativeModelInfo?> = withContext(nativeDispatcher) {
        if (!isNativeLibraryLoaded) {
            val msg = nativeLoadErrorMessage
                ?: "Native llama.cpp library not compiled in this APK. Run ./scripts/setup_llama_cpp.sh and rebuild with NDK."
            _status.update { it.copy(isLoading = false, isModelLoaded = false, lastError = msg) }
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val plan = planForAvailableRam(settings, availableRamBytes)
        _status.update {
            it.copy(
                isLoading = true,
                memoryNotice = plan.notice,
                lastError = null
            )
        }

        runCatching {
            // Release any previously loaded model and nudge ART before allocating native buffers
            nativeStopGeneration()
            nativeUnloadModel()
            System.gc()

            val ok = nativeLoadModel(
                modelFilePath,
                plan.contextWindow,
                plan.threads,
                plan.batchSize,
                plan.useQ8KvCache
            )
            if (!ok) {
                error("Failed to load GGUF model. Close background apps to free RAM or try a smaller Q4_K_M model (0.5B–1B).")
            }
            val info = nativeGetLoadedModelInfo()
            val tmpl = nativeGetLoadedModelTemplate()
            _status.update {
                it.copy(
                    isLoading = false,
                    isModelLoaded = true,
                    activeModelId = modelId,
                    activeModelName = modelName,
                    detectedTemplateName = summarizeTemplate(tmpl, info?.architecture),
                    effectiveContextWindow = plan.contextWindow,
                    memoryNotice = plan.notice,
                    lastError = null
                )
            }
            info
        }.onFailure { err ->
            Log.e(TAG, "loadModel failed", err)
            _status.update {
                it.copy(
                    isLoading = false,
                    isModelLoaded = false,
                    activeModelId = null,
                    activeModelName = null,
                    effectiveContextWindow = null,
                    lastError = err.message ?: "Failed to load model"
                )
            }
        }
    }

    suspend fun unloadModel() = withContext(nativeDispatcher) {
        if (isNativeLibraryLoaded) {
            nativeStopGeneration()
            nativeUnloadModel()
        }
        _status.update {
            it.copy(
                isModelLoaded = false,
                isLoading = false,
                isGenerating = false,
                activeModelId = null,
                activeModelName = null,
                detectedTemplateName = null,
                effectiveContextWindow = null,
                memoryNotice = null
            )
        }
    }

    fun clearKvCache(fullReset: Boolean = false) {
        if (!isNativeLibraryLoaded) return
        runCatching { nativeClearKvCache(fullReset) }
    }

    fun updateThreads(nThreads: Int) {
        if (!isNativeLibraryLoaded) return
        runCatching { nativeUpdateThreads(nThreads) }
    }

    fun stopGeneration() {
        cancelledFlag.set(true)
        if (isNativeLibraryLoaded) {
            runCatching { nativeStopGeneration() }
        }
    }

    fun inspectGgufHeaderNative(path: String): NativeModelInfo? {
        if (!isNativeLibraryLoaded) return null
        return runCatching { nativeInspectGgufHeader(path) }.getOrNull()
    }

    fun generateStream(
        messages: List<PromptMessage>,
        settings: InferenceSettings,
        maxNewTokens: Int = settings.maxNewTokens
    ): Flow<StreamTokenEvent> = callbackFlow {
        if (!isNativeLibraryLoaded) {
            trySend(
                StreamTokenEvent(
                    isFinished = true,
                    error = nativeLoadErrorMessage
                        ?: "Native llama.cpp engine unavailable. Build with ./scripts/setup_llama_cpp.sh and Android NDK."
                )
            )
            close()
            return@callbackFlow
        }

        if (!_status.value.isModelLoaded) {
            trySend(
                StreamTokenEvent(
                    isFinished = true,
                    error = "No GGUF model is loaded. Import and activate a model in Model Manager."
                )
            )
            close()
            return@callbackFlow
        }

        cancelledFlag.set(false)
        _status.update { it.copy(isGenerating = true, lastError = null) }

        val roles = Array(messages.size) { messages[it].role.wireName }
        val contents = Array(messages.size) { messages[it].content }

        val startNs = System.nanoTime()
        var emittedChunks = 0

        val resultCode = try {
            nativeGenerateStream(
                roles,
                contents,
                settings.temperature,
                settings.topP,
                settings.repeatPenalty,
                maxNewTokens,
                TokenCallback { token ->
                    if (cancelledFlag.get()) {
                        false
                    } else {
                        emittedChunks++
                        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.001)
                        val tps = (emittedChunks / elapsedSec).toFloat()
                        trySend(StreamTokenEvent(token = token, tokensPerSecond = tps)).isSuccess
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Generation threw exception", t)
            _status.update { it.copy(isGenerating = false, lastError = t.message) }
            trySend(StreamTokenEvent(isFinished = true, error = t.message ?: "Generation error"))
            close()
            return@callbackFlow
        }

        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.001)
        val finalTps = if (resultCode > 0) (resultCode / elapsedSec).toFloat() else (emittedChunks / elapsedSec).toFloat()

        _status.update { it.copy(isGenerating = false) }
        if (resultCode < 0) {
            val err = when (resultCode) {
                -2 -> "Model is not loaded."
                -3 -> "Prompt tokenization failed."
                -4 -> "Context decode failed (try lowering context window or clearing KV cache)."
                else -> "Native generation error ($resultCode)."
            }
            trySend(StreamTokenEvent(isFinished = true, error = err))
        } else {
            trySend(StreamTokenEvent(isFinished = true, tokensPerSecond = finalTps))
        }
        close()

        awaitClose {
            cancelledFlag.set(true)
            nativeStopGeneration()
            _status.update { it.copy(isGenerating = false) }
        }
    }.flowOn(nativeDispatcher)

    private fun summarizeTemplate(template: String?, arch: String?): String {
        val t = template.orEmpty()
        return when {
            t.contains("<|start_header_id|>") || t.equals("llama3", true) -> "Llama 3 Chat"
            t.contains("<|im_start|>") || t.equals("chatml", true) -> "ChatML (Qwen/Phi)"
            t.contains("<start_of_turn>") || t.equals("gemma", true) -> "Gemma Turn"
            t.contains("<|assistant|>") || t.equals("phi3", true) -> "Phi-3 Chat"
            t.contains("[INST]") || t.contains("mistral", true) -> "Mistral Instruct"
            t.isNotBlank() -> "Embedded GGUF Template"
            !arch.isNullOrBlank() -> "Auto (${arch.replaceFirstChar { it.uppercase() }})"
            else -> "Auto ChatML"
        }
    }

    // JNI bindings implemented in app/src/main/cpp/llama_jni.cpp & gguf_inspector.cpp
    private external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        useQ8KvCache: Boolean
    ): Boolean
    private external fun nativeUnloadModel()
    private external fun nativeClearKvCache(clearData: Boolean)
    private external fun nativeStopGeneration()
    private external fun nativeIsModelLoaded(): Boolean
    private external fun nativeUpdateThreads(nThreads: Int)
    private external fun nativeGetLoadedModelTemplate(): String?
    private external fun nativeGetLoadedModelInfo(): NativeModelInfo?
    private external fun nativeInspectGgufHeader(path: String): NativeModelInfo?
    private external fun nativeGenerateStream(
        roles: Array<String>,
        contents: Array<String>,
        temperature: Float,
        topP: Float,
        repeatPenalty: Float,
        maxNewTokens: Int,
        callback: TokenCallback
    ): Int

    companion object {
        private const val TAG = "LlamaEngine"
        private const val MB = 1024L * 1024L
        const val ULTRA_LOW_RAM_THRESHOLD_BYTES = 1200L * MB
        const val LOW_RAM_THRESHOLD_BYTES = 2200L * MB

        fun planForAvailableRam(settings: InferenceSettings, availableRamBytes: Long): LowRamLoadPlan {
            val freeMb = availableRamBytes / MB
            return when {
                availableRamBytes < ULTRA_LOW_RAM_THRESHOLD_BYTES -> {
                    val ctx = minOf(settings.contextWindow, 512)
                    val threads = minOf(settings.cpuThreads, 2)
                    LowRamLoadPlan(
                        contextWindow = ctx,
                        batchSize = 64,
                        threads = threads,
                        useQ8KvCache = true,
                        notice = "Ultra-Low RAM mode (${freeMb} MB free): $ctx ctx, 64 batch, Q8 KV cache, $threads threads"
                    )
                }
                availableRamBytes < LOW_RAM_THRESHOLD_BYTES -> {
                    val ctx = minOf(settings.contextWindow, 1024)
                    val threads = minOf(settings.cpuThreads, 3)
                    LowRamLoadPlan(
                        contextWindow = ctx,
                        batchSize = 64,
                        threads = threads,
                        useQ8KvCache = true,
                        notice = "Low-RAM mode (${freeMb} MB free): $ctx ctx, 64 batch, Q8 KV cache, $threads threads"
                    )
                }
                else -> {
                    LowRamLoadPlan(
                        contextWindow = settings.contextWindow,
                        batchSize = 128,
                        threads = settings.cpuThreads,
                        useQ8KvCache = true,
                        notice = "Memory-saver mode: ${settings.contextWindow} ctx, Q8 KV cache, mmap ON"
                    )
                }
            }
        }

        private val isNativeLibraryLoaded: Boolean
        private val nativeLoadErrorMessage: String?

        init {
            var loaded = false
            var err: String? = null
            try {
                System.loadLibrary("localdoc_llama")
                loaded = true
            } catch (t: UnsatisfiedLinkError) {
                err = "Native engine (liblocaldoc_llama.so) not bundled in this build. Run scripts/setup_llama_cpp.sh and rebuild with NDK."
                Log.w(TAG, err, t)
            }
            isNativeLibraryLoaded = loaded
            nativeLoadErrorMessage = err
        }
    }
}
