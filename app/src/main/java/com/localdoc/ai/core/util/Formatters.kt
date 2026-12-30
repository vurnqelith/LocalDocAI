package com.localdoc.ai.core.util

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {
    private val oneDecimal = DecimalFormat("0.0")
    private val twoDecimals = DecimalFormat("0.00")

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> "${twoDecimals.format(bytes / gb)} GB"
            bytes >= mb -> "${oneDecimal.format(bytes / mb)} MB"
            bytes >= kb -> "${oneDecimal.format(bytes / kb)} KB"
            else -> "$bytes B"
        }
    }

    fun formatGigabytesShort(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return "${oneDecimal.format(gb)}G"
    }

    fun formatParameterCount(params: Long): String {
        if (params <= 0L) return "Unknown"
        return when {
            params >= 1_000_000_000L -> "${oneDecimal.format(params / 1_000_000_000.0)}B"
            params >= 1_000_000L -> "${oneDecimal.format(params / 1_000_000.0)}M"
            params >= 1_000L -> "${oneDecimal.format(params / 1_000.0)}K"
            else -> "$params"
        }
    }

    fun formatDateTime(epochMillis: Long): String {
        val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        return formatter.format(Date(epochMillis))
    }

    fun formatRelativeAge(epochMillis: Long): String {
        val diffMs = (System.currentTimeMillis() - epochMillis).coerceAtLeast(0L)
        val minutes = diffMs / 60_000L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            hours < 24 -> "${hours}h ago"
            days < 7 -> "${days}d ago"
            else -> formatDateTime(epochMillis)
        }
    }

    fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_')
            .take(64)
            .ifBlank { "localdoc_export" }
    }
}
