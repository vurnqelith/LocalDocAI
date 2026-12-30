package com.localdoc.ai.data.embedding

import com.localdoc.ai.domain.model.DocumentChunk
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

data class ScoredChunk(
    val chunk: DocumentChunk,
    val score: Float
)

/**
 * Low-overhead exact cosine similarity search in pure Kotlin over FloatArray vectors.
 * Because stored embeddings are already L2-normalized, similarity reduces to a tight
 * primitive dot-product loop that evaluates 10,000 384-d chunks in just a few milliseconds.
 */
@Singleton
class VectorSearchEngine @Inject constructor() {

    fun searchTopK(
        queryEmbedding: FloatArray,
        chunks: List<DocumentChunk>,
        topK: Int = 5,
        minScore: Float = 0.05f
    ): List<ScoredChunk> {
        if (chunks.isEmpty() || queryEmbedding.isEmpty() || topK <= 0) return emptyList()

        val queryNorm = norm(queryEmbedding)
        if (queryNorm <= 1e-8f) {
            return chunks.take(topK).map { ScoredChunk(it, 0f) }
        }

        // Maintain a bounded sorted list to avoid allocating a full score copy of large libraries
        val best = ArrayList<ScoredChunk>(topK + 1)

        for (chunk in chunks) {
            val vec = chunk.embedding
            if (vec.isEmpty()) continue
            val sim = cosineSimilarity(queryEmbedding, queryNorm, vec)
            if (sim < minScore && best.size >= topK) continue

            if (best.size < topK || sim > best.last().score) {
                var insertIdx = best.size
                for (i in best.indices) {
                    if (sim > best[i].score) {
                        insertIdx = i
                        break
                    }
                }
                best.add(insertIdx, ScoredChunk(chunk, sim))
                if (best.size > topK) {
                    best.removeAt(best.lastIndex)
                }
            }
        }
        return best
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val na = norm(a)
        if (na <= 1e-8f) return 0f
        return cosineSimilarity(a, na, b)
    }

    private fun cosineSimilarity(a: FloatArray, normA: Float, b: FloatArray): Float {
        val len = minOf(a.size, b.size)
        var dot = 0f
        var sumSqB = 0f
        for (i in 0 until len) {
            val av = a[i]
            val bv = b[i]
            dot += av * bv
            sumSqB += bv * bv
        }
        val normB = sqrt(sumSqB)
        if (normB <= 1e-8f) return 0f
        return (dot / (normA * normB)).coerceIn(-1f, 1f)
    }

    private fun norm(vec: FloatArray): Float {
        var sumSq = 0f
        for (v in vec) sumSq += v * v
        return sqrt(sumSq)
    }
}
