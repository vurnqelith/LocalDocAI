package com.localdoc.ai.data.llm

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufHeaderMetadata(
    val modelName: String,
    val architecture: String,
    val quantization: String,
    val parameterCount: Long,
    val trainingContextLength: Int,
    val chatTemplate: String
)

/**
 * Zero-weight-allocation binary GGUF v2/v3 header parser written in pure Kotlin.
 * Parses directly from a SAF ContentResolver InputStream so users get instant metadata
 * (architecture, quantization, parameter count, context length, chat template) before
 * deciding to copy or load a multi-GB .gguf file on a 6GB RAM device.
 */
object GgufMetadataParser {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian
    private const val MAX_KV_INSPECT = 512

    fun parse(inputStream: InputStream, fallbackFileName: String): GgufHeaderMetadata {
        val buffered = BufferedInputStream(inputStream, 64 * 1024)
        val dis = DataInputStream(buffered)

        val magic = readIntLE(dis)
        require(magic == GGUF_MAGIC) { "Selected file is not a valid GGUF model (bad magic header)." }

        val version = readIntLE(dis)
        require(version == 2 || version == 3) { "Unsupported GGUF version: $version (expected v2 or v3)." }

        val _tensorCount = readLongLE(dis)
        val kvCount = readLongLE(dis)

        var name = ""
        var arch = ""
        var quant = ""
        var paramCount = 0L
        var contextLength = 0
        var chatTemplate = ""

        val limit = minOf(kvCount, MAX_KV_INSPECT.toLong()).toInt()
        for (i in 0 until limit) {
            val key = try {
                readString(dis, maxLen = 1024)
            } catch (_: EOFException) {
                break
            }
            val type = try {
                readIntLE(dis)
            } catch (_: EOFException) {
                break
            }

            try {
                when {
                    key == "general.name" && type == TYPE_STRING -> {
                        name = readString(dis, maxLen = 4096)
                    }
                    key == "general.architecture" && type == TYPE_STRING -> {
                        arch = readString(dis, maxLen = 256)
                    }
                    key == "general.file_type" && type == TYPE_UINT32 -> {
                        quant = ftypeToLabel(readIntLE(dis))
                    }
                    key == "general.parameter_count" && type == TYPE_UINT64 -> {
                        paramCount = readLongLE(dis)
                    }
                    key == "tokenizer.chat_template" && type == TYPE_STRING -> {
                        chatTemplate = readString(dis, maxLen = 65536)
                    }
                    key.endsWith(".context_length") && type == TYPE_UINT32 -> {
                        contextLength = readIntLE(dis)
                    }
                    else -> skipValue(dis, type)
                }
            } catch (_: EOFException) {
                break
            }
        }

        val inferredQuant = quant.ifBlank { inferQuantFromFileName(fallbackFileName) }
        val inferredParams = if (paramCount > 0L) paramCount else inferParamsFromFileName(fallbackFileName)

        return GgufHeaderMetadata(
            modelName = name.ifBlank { fallbackFileName.substringBeforeLast('.') },
            architecture = arch.ifBlank { "unknown" },
            quantization = inferredQuant,
            parameterCount = inferredParams,
            trainingContextLength = if (contextLength > 0) contextLength else 4096,
            chatTemplate = chatTemplate
        )
    }

    private fun readIntLE(dis: DataInputStream): Int {
        val b = ByteArray(4)
        dis.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readLongLE(dis: DataInputStream): Long {
        val b = ByteArray(8)
        dis.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readString(dis: DataInputStream, maxLen: Int): String {
        val len = readLongLE(dis)
        if (len < 0L || len > 16L * 1024L * 1024L) {
            throw EOFException("Invalid GGUF string length: $len")
        }
        if (len > maxLen) {
            skipFully(dis, len)
            return ""
        }
        val bytes = ByteArray(len.toInt())
        dis.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun skipValue(dis: DataInputStream, type: Int) {
        when (type) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> skipFully(dis, 1)
            TYPE_UINT16, TYPE_INT16 -> skipFully(dis, 2)
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> skipFully(dis, 4)
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> skipFully(dis, 8)
            TYPE_STRING -> {
                val len = readLongLE(dis)
                if (len < 0L || len > 256L * 1024L * 1024L) throw EOFException("Bad string skip length")
                skipFully(dis, len)
            }
            TYPE_ARRAY -> {
                val elemType = readIntLE(dis)
                val count = readLongLE(dis)
                if (count < 0L || count > 2_000_000L) throw EOFException("Bad array count")
                // Fast bulk skip for primitive arrays (e.g., token score arrays with 128K entries)
                val elemSize = primitiveByteSize(elemType)
                if (elemSize > 0) {
                    skipFully(dis, count * elemSize)
                } else {
                    for (j in 0L until count) {
                        skipValue(dis, elemType)
                    }
                }
            }
            else -> throw EOFException("Unknown GGUF value type: $type")
        }
    }

    private fun primitiveByteSize(type: Int): Long = when (type) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1L
        TYPE_UINT16, TYPE_INT16 -> 2L
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4L
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8L
        else -> -1L
    }

    private fun skipFully(dis: DataInputStream, count: Long) {
        var remaining = count
        while (remaining > 0L) {
            val skipped = dis.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (dis.read() == -1) throw EOFException()
                remaining--
            }
        }
    }

    private fun ftypeToLabel(ftype: Int): String = when (ftype) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q8_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        21 -> "Q2_K_S"
        22 -> "IQ3_XS"
        23 -> "IQ3_XXS"
        24 -> "IQ1_S"
        25 -> "IQ4_NL"
        26 -> "IQ3_S"
        27 -> "IQ3_M"
        28 -> "IQ2_S"
        29 -> "IQ2_M"
        30 -> "IQ4_XS"
        31 -> "IQ1_M"
        32 -> "BF16"
        else -> "UNKNOWN"
    }

    private fun inferQuantFromFileName(fileName: String): String {
        val match = Regex("(IQ\\d_[A-Z]+|Q\\d_K_[SML]|Q\\d_\\d|Q\\d_K|F16|F32|BF16)", RegexOption.IGNORE_CASE)
            .find(fileName)
        return match?.value?.uppercase() ?: "GGUF"
    }

    private fun inferParamsFromFileName(fileName: String): Long {
        val match = Regex("(\\d+(?:\\.\\d+)?)\\s*([BM])(?:[^a-zA-Z]|$)", RegexOption.IGNORE_CASE).find(fileName)
            ?: return 0L
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
        return when (match.groupValues[2].uppercase()) {
            "B" -> (value * 1_000_000_000.0).toLong()
            "M" -> (value * 1_000_000.0).toLong()
            else -> 0L
        }
    }

    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12
}
