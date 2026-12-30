package com.localdoc.ai.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.RamPressureLevel
import com.localdoc.ai.domain.model.RamSnapshot
import com.localdoc.ai.presentation.theme.StatusCritical
import com.localdoc.ai.presentation.theme.StatusModerate
import com.localdoc.ai.presentation.theme.StatusSafe

/**
 * Compact live RAM monitor pill placed inside the TopAppBar so users on 6GB RAM
 * devices can monitor used / free memory continuously during model loads and generation.
 */
@Composable
fun RamMonitorBadge(
    snapshot: RamSnapshot,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val dotColor by animateColorAsState(
        targetValue = when (snapshot.pressureLevel) {
            RamPressureLevel.NORMAL -> StatusSafe
            RamPressureLevel.MODERATE -> StatusModerate
            RamPressureLevel.CRITICAL -> StatusCritical
        },
        label = "ramDotColor"
    )

    val label = if (snapshot.totalBytes > 0L) {
        "${Formatters.formatGigabytesShort(snapshot.usedBytes)} / ${Formatters.formatGigabytesShort(snapshot.totalBytes)}"
    } else {
        "RAM"
    }

    val freeLabel = if (snapshot.availableBytes > 0L) {
        " (${Formatters.formatGigabytesShort(snapshot.availableBytes)} free)"
    } else {
        ""
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f)),
        onClick = { onClick?.invoke() },
        enabled = onClick != null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = "RAM $label",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (freeLabel.isNotBlank() && snapshot.pressureLevel != RamPressureLevel.NORMAL) {
                Text(
                    text = if (snapshot.pressureLevel == RamPressureLevel.CRITICAL) "LOW" else "WARN",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = dotColor
                )
            }
        }
    }
}
