package com.docreader.app.model

import java.util.Locale

enum class DocumentType(
    val badge: String,
    val displayName: String,
    val badgeColorHex: String
) {
    PDF("PDF", "PDF 文档", "#D32F2F"),
    DOCX("DOCX", "Word 文档", "#1976D2"),
    DOC("DOC", "Word (旧版)", "#1565C0"),
    XLSX("XLSX", "Excel 表格", "#2E7D32"),
    CSV("CSV", "表格数据", "#388E3C"),
    PPTX("PPTX", "PPT 演示", "#E65100"),
    MARKDOWN("MD", "Markdown", "#6A1B9A"),
    HTML("HTML", "网页文档", "#00838F"),
    TEXT("TXT", "纯文本", "#546E7A"),
    UNKNOWN("FILE", "文档", "#616161");

    companion object {
        fun detect(fileName: String?, mimeType: String?): DocumentType {
            val ext = fileName
                ?.substringAfterLast('.', "")
                ?.lowercase(Locale.ROOT)
                .orEmpty()

            when (ext) {
                "pdf" -> return PDF
                "docx" -> return DOCX
                "doc" -> return DOC
                "xlsx" -> return XLSX
                "csv", "tsv" -> return CSV
                "pptx" -> return PPTX
                "md", "markdown", "mdown", "mkd" -> return MARKDOWN
                "html", "htm" -> return HTML
                "txt", "log", "json", "xml", "yaml", "yml", "ini", "conf", "kt", "java", "py", "js", "ts", "c", "cpp", "h", "css", "sh" -> return TEXT
            }

            val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
            return when {
                mime == "application/pdf" -> PDF
                mime.contains("wordprocessingml") -> DOCX
                mime == "application/msword" -> DOC
                mime.contains("spreadsheetml") -> XLSX
                mime == "text/csv" || mime == "text/comma-separated-values" || mime == "text/tab-separated-values" -> CSV
                mime.contains("presentationml") -> PPTX
                mime == "text/markdown" || mime == "text/x-markdown" -> MARKDOWN
                mime == "text/html" -> HTML
                mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" -> TEXT
                else -> UNKNOWN
            }
        }
    }
}
