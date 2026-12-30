package com.localdoc.ai.data.parser

import com.localdoc.ai.domain.model.DocumentFormat
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DocumentParserFactory @Inject constructor(
    private val pdfParser: PdfDocumentParser,
    private val epubParser: EpubDocumentParser,
    private val docxParser: DocxDocumentParser,
    private val textParsers: TextDocumentParsers
) {
    fun parserFor(format: DocumentFormat): DocumentParser {
        return when (format) {
            DocumentFormat.PDF -> pdfParser
            DocumentFormat.EPUB -> epubParser
            DocumentFormat.DOCX -> docxParser
            DocumentFormat.TXT,
            DocumentFormat.MD,
            DocumentFormat.CSV,
            DocumentFormat.HTML -> textParsers
        }
    }
}
