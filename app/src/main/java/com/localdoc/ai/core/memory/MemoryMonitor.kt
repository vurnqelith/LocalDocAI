package com.localdoc.ai.core.memory

import android.app.ActivityManager
import android.content.Context
import com.localdoc.ai.domain.model.RamPressureLevel
import com.localdoc.ai.domain.model.RamSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors real-time system RAM via ActivityManager.MemoryInfo so users on 6GB RAM
 * devices always see available headroom during model loading and token generation.
 */
@Singleton
class MemoryMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _ramSnapshot = MutableStateFlow(readSnapshot())
    val ramSnapshot: StateFlow<RamSnapshot> = _ramSnapshot.asStateFlow()

    @Volatile
    private var pollingActive = false

    init {
        startPolling(intervalMs = 1500L)
    }

    fun startPolling(intervalMs: Long = 1500L) {
        if (pollingActive) return
        pollingActive = true
        scope.launch {
            while (isActive && pollingActive) {
                _ramSnapshot.value = readSnapshot()
                delay(intervalMs)
            }
        }
    }

    fun stopPolling() {
        pollingActive = false
    }

    fun refreshNow(): RamSnapshot {
        val snap = readSnapshot()
        _ramSnapshot.value = snap
        return snap
    }

    fun readSnapshot(): RamSnapshot {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        val total = info.totalMem
        val avail = info.availMem
        val used = (total - avail).coerceAtLeast(0L)
        val freeFraction = if (total > 0L) avail.toFloat() / total.toFloat() else 1f
        val pressure = when {
            info.lowMemory || avail < 600L * 1024L * 1024L || freeFraction < 0.12f -> RamPressureLevel.CRITICAL
            avail < 1200L * 1024L * 1024L || freeFraction < 0.22f -> RamPressureLevel.MODERATE
            else -> RamPressureLevel.NORMAL
        }
        return RamSnapshot(
            totalBytes = total,
            availableBytes = avail,
            usedBytes = used,
            lowMemory = info.lowMemory,
            thresholdBytes = info.threshold,
            pressureLevel = pressure
        )
    }
}
