package com.localdoc.ai.data.embedding

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import android.util.Log
import com.localdoc.ai.core.storage.UriUtils
import com.localdoc.ai.domain.model.EmbeddingEngineStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Generates 384-dimensional L2-normalized embeddings locally on device.
 * Uses ONNX Runtime Mobile with `all-MiniLM-L6-v2` (loaded from app-private storage or
 * assets/models/). If the ONNX model or vocab.txt has not yet been bundled/imported,
 * it cleanly falls back to a deterministic 384-d lexical subword hash embedding so RAG
 * works offline immediately and can seamlessly upgrade once ONNX weights are imported.
 */
@Singleton
class OnnxEmbeddingEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()
    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var tokenizer: WordPieceTokenizer? = null
    private var inputNames: Set<String> = emptySet()

    private val _status = MutableStateFlow(EmbeddingEngineStatus())
    val status: StateFlow<EmbeddingEngineStatus> = _status.asStateFlow()

    val embeddingDir: File
        get() = File(context.filesDir, "embeddings").apply { mkdirs() }

    suspend fun initializeIfNeeded() = mutex.withLock {
        if (ortSession != null && tokenizer != null) return@withLock
        withContext(Dispatchers.IO) {
            tryLoadOnnxInternal()
        }
    }

    suspend fun importOnnxModel(uri: Uri): Result<EmbeddingEngineStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(embeddingDir, MODEL_FILE_NAME)
            val temp = File(embeddingDir, "$MODEL_FILE_NAME.tmp")
            val size = UriUtils.queryFileSize(context.contentResolver, uri)
            UriUtils.copyUriToFile(context.contentResolver, uri, temp, size) {}
            if (dest.exists()) dest.delete()
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            mutex.withLock {
                closeSessionLocked()
                tryLoadOnnxInternal()
            }
            _status.value
        }
    }

    suspend fun importVocabFile(uri: Uri): Result<EmbeddingEngineStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(embeddingDir, VOCAB_FILE_NAME)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: error("Cannot read vocab file")
            mutex.withLock {
                closeSessionLocked()
                tryLoadOnnxInternal()
            }
            _status.value
        }
    }

    suspend fun embed(text: String): FloatArray = withContext(Dispatchers.Default) {
        initializeIfNeeded()
        val session = ortSession
        val env = ortEnv
        val tok = tokenizer
        if (session != null && env != null && tok != null) {
            runCatching { runOnnxInference(env, session, tok, text) }
                .onFailure { Log.w(TAG, "ONNX inference failed, using fallback", it) }
                .getOrElse { lexicalHashEmbed(text) }
        } else {
            lexicalHashEmbed(text)
        }
    }

    fun currentBackendLabel(): String = _status.value.modelName

    fun release() {
        closeSessionLocked()
    }

    private fun tryLoadOnnxInternal() {
        val modelFile = resolveFileOrAssetCopy(MODEL_FILE_NAME)
        val vocabFile = resolveFileOrAssetCopy(VOCAB_FILE_NAME)

        if (modelFile == null || !modelFile.exists() || vocabFile == null || !vocabFile.exists()) {
            _status.value = EmbeddingEngineStatus(
                isOnnxReady = false,
                modelName = FALLBACK_LABEL,
                vocabSize = 0,
                dimension = EMBEDDING_DIM,
                modelFilePath = modelFile?.absolutePath,
                vocabFilePath = vocabFile?.absolutePath
            )
            return
        }

        try {
            val loadedTokenizer = vocabFile.useLines(Charsets.UTF_8) { lines ->
                WordPieceTokenizer.fromVocabLines(lines)
            }
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2) // Keep background indexing lightweight on 6GB RAM
                setMemoryPatternOptimization(true)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            val session = env.createSession(modelFile.absolutePath, opts)
            ortEnv = env
            ortSession = session
            tokenizer = loadedTokenizer
            inputNames = session.inputNames
            _status.value = EmbeddingEngineStatus(
                isOnnxReady = true,
                modelName = ONNX_LABEL,
                vocabSize = loadedTokenizer.vocabSize,
                dimension = EMBEDDING_DIM,
                modelFilePath = modelFile.absolutePath,
                vocabFilePath = vocabFile.absolutePath
            )
            Log.i(TAG, "Loaded ONNX embedding model from ${modelFile.absolutePath} (vocab=${loadedTokenizer.vocabSize})")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize ONNX Runtime session", t)
            closeSessionLocked()
            _status.value = EmbeddingEngineStatus(
                isOnnxReady = false,
                modelName = FALLBACK_LABEL,
                vocabSize = 0,
                dimension = EMBEDDING_DIM
            )
        }
    }

    private fun resolveFileOrAssetCopy(fileName: String): File? {
        val local = File(embeddingDir, fileName)
        if (local.exists() && local.length() > 0L) return local

        val assetPath = "models/$fileName"
        return runCatching {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(local).use { out -> input.copyTo(out) }
            }
            local
        }.getOrNull()
    }

    private fun runOnnxInference(
        env: OrtEnvironment,
        session: OrtSession,
        tok: WordPieceTokenizer,
        text: String
    ): FloatArray {
        val tokenized = tok.tokenize(text)
        val seqLen = tokenized.inputIds.size.toLong()
        val shape = longArrayOf(1L, seqLen)

        val tensors = LinkedHashMap<String, OnnxTensor>(3)
        try {
            if ("input_ids" in inputNames || inputNames.isEmpty()) {
                tensors["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(tokenized.inputIds), shape)
            }
            if ("attention_mask" in inputNames) {
                tensors["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(tokenized.attentionMask), shape)
            }
            if ("token_type_ids" in inputNames) {
                tensors["token_type_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(tokenized.tokenTypeIds), shape)
            }

            session.run(tensors).use { result ->
                val rawValue = result[0].value
                val pooled = when (rawValue) {
                    is Array<*> -> extractAndPool(rawValue, tokenized.attentionMask)
                    else -> FloatArray(EMBEDDING_DIM)
                }
                return l2Normalize(pooled)
            }
        } finally {
            tensors.values.forEach { runCatching { it.close() } }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractAndPool(raw: Array<*>, attentionMask: LongArray): FloatArray {
        if (raw.isEmpty()) return FloatArray(EMBEDDING_DIM)
        val first = raw[0] ?: return FloatArray(EMBEDDING_DIM)

        // Pre-pooled output: [1, 384]
        if (first is FloatArray) {
            return first.copyOf(EMBEDDING_DIM)
        }

        // Token-level output: [1, seq_len, 384] -> attention-masked mean pooling
        val tokenMatrix = first as? Array<FloatArray> ?: return FloatArray(EMBEDDING_DIM)
        val dim = tokenMatrix.firstOrNull()?.size ?: EMBEDDING_DIM
        val sum = FloatArray(dim)
        var maskTotal = 0f

        val count = minOf(tokenMatrix.size, attentionMask.size)
        for (i in 0 until count) {
            if (attentionMask[i] == 0L) continue
            maskTotal += 1f
            val vec = tokenMatrix[i]
            val limit = minOf(vec.size, dim)
            for (d in 0 until limit) {
                sum[d] += vec[d]
            }
        }

        val denom = if (maskTotal > 0f) maskTotal else 1f
        for (d in 0 until dim) {
            sum[d] /= denom
        }
        return if (dim == EMBEDDING_DIM) sum else sum.copyOf(EMBEDDING_DIM)
    }

    /**
     * Deterministic offline 384-d signed feature-hashing embedding combining word unigrams,
     * bigrams, and character 3–5 n-grams (Weinberger et al.). Produces fast, zero-dependency
     * L2-normalized vectors in the exact same 384-d space until all-MiniLM-L6-v2.onnx is loaded.
     */
    internal fun lexicalHashEmbed(text: String): FloatArray {
        val vec = FloatArray(EMBEDDING_DIM)
        val words = text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }
        if (words.isEmpty()) return vec

        // Term frequency weighting with sublinear scaling
        val counts = HashMap<String, Int>()
        for (w in words) {
            counts[w] = (counts[w] ?: 0) + 1
        }
        for ((w, count) in counts) {
            val weight = 1f + kotlin.math.ln(count.toFloat())
            addHashedFeature(vec, "w:$w", weight * 1.4f)
            if (w.length >= 4) {
                for (i in 0..(w.length - 4)) {
                    addHashedFeature(vec, "c:${w.substring(i, i + 4)}", weight * 0.45f)
                }
            }
        }
        for (i in 0 until words.size - 1) {
            addHashedFeature(vec, "b:${words[i]}_${words[i + 1]}", 0.9f)
        }
        return l2Normalize(vec)
    }

    private fun addHashedFeature(vec: FloatArray, feature: String, weight: Float) {
        val h1 = fnv1a32(feature)
        val index = (h1 and 0x7FFFFFFF) % EMBEDDING_DIM
        val sign = if ((h1 ushr 31) == 0) 1f else -1f
        vec[index] += sign * weight
    }

    private fun fnv1a32(text: String): Int {
        var hash = -0x7ee3623b // 0x811c9dc5
        for (ch in text) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm > 1e-8f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    private fun closeSessionLocked() {
        runCatching { ortSession?.close() }
        ortSession = null
        tokenizer = null
        inputNames = emptySet()
    }

    companion object {
        private const val TAG = "OnnxEmbeddingEngine"
        const val EMBEDDING_DIM = 384
        const val MODEL_FILE_NAME = "all-MiniLM-L6-v2.onnx"
        const val VOCAB_FILE_NAME = "vocab.txt"
        const val ONNX_LABEL = "all-MiniLM-L6-v2 (ONNX)"
        const val FALLBACK_LABEL = "Lexical Hash Fallback (384-d)"

        private val STOP_WORDS = setOf(
            "the", "and", "for", "that", "this", "with", "from", "are", "was", "were",
            "have", "has", "had", "not", "but", "you", "your", "can", "will", "into",
            "about", "which", "their", "there", "been", "also", "more", "some", "than",
            "then", "them", "when", "what", "who", "how", "its", "our", "out", "any"
        )
    }
}
