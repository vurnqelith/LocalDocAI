package com.localdoc.ai.presentation.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.presentation.theme.FormatCsvColor
import com.localdoc.ai.presentation.theme.FormatDocxColor
import com.localdoc.ai.presentation.theme.FormatEpubColor
import com.localdoc.ai.presentation.theme.FormatHtmlColor
import com.localdoc.ai.presentation.theme.FormatMdColor
import com.localdoc.ai.presentation.theme.FormatPdfColor
import com.localdoc.ai.presentation.theme.FormatTxtColor

fun DocumentFormat.badgeColor(): Color = when (this) {
    DocumentFormat.PDF -> FormatPdfColor
    DocumentFormat.EPUB -> FormatEpubColor
    DocumentFormat.DOCX -> FormatDocxColor
    DocumentFormat.TXT -> FormatTxtColor
    DocumentFormat.MD -> FormatMdColor
    DocumentFormat.CSV -> FormatCsvColor
    DocumentFormat.HTML -> FormatHtmlColor
}

@Composable
fun FormatBadge(
    format: DocumentFormat,
    modifier: Modifier = Modifier
) {
    val color = format.badgeColor()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.16f)
    ) {
        Text(
            text = format.displayLabel,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
