package com.localdoc.ai.core.util

import java.io.File

/**
 * Inspects /sys/devices/system/cpu to identify performance cores on big.LITTLE / ARM SoCs.
 * Running LLM inference solely on performance cores avoids slow efficiency-core stragglers
 * and reduces thermal throttling on 6GB RAM mid-range phones.
 */
object CpuTopology {
    data class CoreInfo(
        val totalCores: Int,
        val performanceCores: Int,
        val recommendedThreads: Int
    )

    fun detect(): CoreInfo {
        val total = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val maxFreqs = mutableListOf<Long>()

        for (cpuIndex in 0 until total) {
            val freqFile = File("/sys/devices/system/cpu/cpu$cpuIndex/cpufreq/cpuinfo_max_freq")
            val freq = runCatching { freqFile.readText().trim().toLong() }.getOrNull()
            if (freq != null && freq > 0L) {
                maxFreqs.add(freq)
            }
        }

        if (maxFreqs.isEmpty()) {
            val recommended = (total / 2).coerceIn(1, 6)
            return CoreInfo(
                totalCores = total,
                performanceCores = recommended,
                recommendedThreads = recommended
            )
        }

        val maxFreq = maxFreqs.max()
        // Any core running at >= 78% of the highest core frequency is treated as a performance/prime core
        val perfThreshold = (maxFreq * 0.78).toLong()
        val perfCount = maxFreqs.count { it >= perfThreshold }.coerceAtLeast(1)
        // Leave room for UI/OS scheduling on 8-core SoCs
        val recommended = when {
            perfCount >= 6 -> perfCount - 1
            perfCount >= 2 -> perfCount
            else -> (total / 2).coerceIn(1, 4)
        }.coerceIn(1, total)

        return CoreInfo(
            totalCores = total,
            performanceCores = perfCount,
            recommendedThreads = recommended
        )
    }
}
