package com.docreader.app.parser

import com.docreader.app.model.ReaderTheme
import org.w3c.dom.Element
import java.io.InputStream
import java.util.Locale

object DocxParser {

    fun parseToHtml(
        input: InputStream,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val entries = XmlUtils.readZipEntries(input)
        val documentXml = entries["word/document.xml"]
            ?: return HtmlTemplate.wrapHtml(
                "<div class='empty-state'>无法解析此 Word 文件：缺少 word/document.xml 内容。</div>",
                theme,
                fontScalePercent
            )

        val rels = XmlUtils.parseRelationships(entries["word/_rels/document.xml.rels"])
        val doc = XmlUtils.parseXml(documentXml)
        val body = doc.getElementsByTagName("*").let { nodes ->
            var found: Element? = null
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                if (XmlUtils.localName(el) == "body") {
                    found = el
                    break
                }
            }
            found
        } ?: return HtmlTemplate.wrapHtml(
            "<div class='empty-state'>文档正文为空。</div>",
            theme,
            fontScalePercent
        )

        val sb = StringBuilder()
        for (child in XmlUtils.childElements(body)) {
            when (XmlUtils.localName(child)) {
                "p" -> appendParagraph(child, sb, rels, entries)
                "tbl" -> appendTable(child, sb, rels, entries)
            }
        }

        val finalBody = if (sb.isBlank()) {
            "<div class='empty-state'>此 Word 文档不包含可显示的文本或图片。</div>"
        } else {
            sb.toString()
        }

        return HtmlTemplate.wrapHtml(
            bodyHtml = finalBody,
            theme = theme,
            fontScalePercent = fontScalePercent,
            extraCss = """
                .docx-list { padding-left: 1.4em; position: relative; }
                .docx-list::before { content: "•"; position: absolute; left: 0.45em; color: var(--accent); font-weight: bold; }
                .docx-center { text-align: center; }
                .docx-right { text-align: right; }
            """.trimIndent()
        )
    }

    private fun appendParagraph(
        p: Element,
        sb: StringBuilder,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>
    ) {
        var headingLevel = 0
        var isList = false
        var alignClass = ""
        val content = StringBuilder()

        for (child in XmlUtils.childElements(p)) {
            when (XmlUtils.localName(child)) {
                "pPr" -> {
                    for (prop in XmlUtils.childElements(child)) {
                        when (XmlUtils.localName(prop)) {
                            "pStyle" -> {
                                val styleVal = XmlUtils.attrByLocalName(prop, "val").orEmpty()
                                headingLevel = detectHeadingLevel(styleVal)
                            }
                            "numPr" -> isList = true
                            "jc" -> {
                                when (XmlUtils.attrByLocalName(prop, "val")?.lowercase(Locale.ROOT)) {
                                    "center" -> alignClass = "docx-center"
                                    "right" -> alignClass = "docx-right"
                                }
                            }
                        }
                    }
                }
                "r" -> appendRun(child, content, rels, entries)
                "hyperlink" -> {
                    val rId = XmlUtils.attrByLocalName(child, "id")
                    val href = rId?.let { rels[it] }
                    val linkInner = StringBuilder()
                    for (sub in XmlUtils.childElements(child)) {
                        if (XmlUtils.localName(sub) == "r") {
                            appendRun(sub, linkInner, rels, entries)
                        }
                    }
                    if (!href.isNullOrBlank() && (href.startsWith("http://") || href.startsWith("https://"))) {
                        content.append("<a href=\"").append(HtmlTemplate.escapeHtml(href)).append("\">")
                            .append(linkInner).append("</a>")
                    } else {
                        content.append(linkInner)
                    }
                }
            }
        }

        if (content.isBlank()) return

        val classes = buildList {
            if (isList && headingLevel == 0) add("docx-list")
            if (alignClass.isNotEmpty()) add(alignClass)
        }.joinToString(" ")
        val classAttr = if (classes.isNotEmpty()) " class=\"$classes\"" else ""

        if (headingLevel in 1..6) {
            sb.append("<h").append(headingLevel).append(classAttr).append(">")
                .append(content)
                .append("</h").append(headingLevel).append(">\n")
        } else {
            sb.append("<p").append(classAttr).append(">")
                .append(content)
                .append("</p>\n")
        }
    }

    private fun appendRun(
        run: Element,
        sb: StringBuilder,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>
    ) {
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        var textColor: String? = null
        val inner = StringBuilder()

        for (child in XmlUtils.childElements(run)) {
            when (XmlUtils.localName(child)) {
                "rPr" -> {
                    for (prop in XmlUtils.childElements(child)) {
                        val valAttr = XmlUtils.attrByLocalName(prop, "val")
                        val enabled = valAttr != "0" && valAttr != "false" && valAttr != "none"
                        when (XmlUtils.localName(prop)) {
                            "b" -> if (enabled) bold = true
                            "i" -> if (enabled) italic = true
                            "u" -> if (enabled) underline = true
                            "strike", "dstrike" -> if (enabled) strike = true
                            "color" -> {
                                if (!valAttr.isNullOrBlank() && valAttr != "auto" && valAttr.matches(Regex("[0-9A-Fa-f]{6}"))) {
                                    textColor = "#$valAttr"
                                }
                            }
                        }
                    }
                }
                "t" -> inner.append(HtmlTemplate.escapeHtml(child.textContent.orEmpty()))
                "tab" -> inner.append("&emsp;")
                "br", "cr" -> inner.append("<br/>")
                "drawing", "pict" -> appendEmbeddedImages(child, inner, rels, entries)
            }
        }

        if (inner.isEmpty()) return

        var formatted = inner.toString()
        if (bold) formatted = "<strong>$formatted</strong>"
        if (italic) formatted = "<em>$formatted</em>"
        if (underline) formatted = "<u>$formatted</u>"
        if (strike) formatted = "<s>$formatted</s>"
        if (textColor != null && !textColor.equals("#000000", ignoreCase = true) && !textColor.equals("#FFFFFF", ignoreCase = true)) {
            formatted = "<span style=\"color:$textColor\">$formatted</span>"
        }
        sb.append(formatted)
    }

    private fun appendEmbeddedImages(
        container: Element,
        sb: StringBuilder,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>
    ) {
        val nodes = container.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "blip") {
                val rId = XmlUtils.attrByLocalName(el, "embed") ?: continue
                val target = rels[rId] ?: continue
                val zipPath = XmlUtils.resolveZipPath("word", target)
                val imgBytes = entries[zipPath] ?: continue
                val mime = XmlUtils.guessImageMime(zipPath) ?: continue
                // Skip huge embedded images (>4MB) to keep mobile WebView responsive
                if (imgBytes.size <= 4 * 1024 * 1024) {
                    val b64 = XmlUtils.encodeBase64(imgBytes)
                    sb.append("<img src=\"data:").append(mime).append(";base64,").append(b64).append("\" alt=\"图片\"/>")
                }
            }
        }
    }

    private fun appendTable(
        tbl: Element,
        sb: StringBuilder,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>
    ) {
        sb.append("<div class=\"table-wrap\"><table>\n")
        var rowIndex = 0
        for (row in XmlUtils.childElements(tbl)) {
            if (XmlUtils.localName(row) != "tr") continue
            sb.append("<tr>")
            for (cell in XmlUtils.childElements(row)) {
                if (XmlUtils.localName(cell) != "tc") continue
                var colSpan = 1
                val cellContent = StringBuilder()
                for (cellChild in XmlUtils.childElements(cell)) {
                    when (XmlUtils.localName(cellChild)) {
                        "tcPr" -> {
                            for (prop in XmlUtils.childElements(cellChild)) {
                                if (XmlUtils.localName(prop) == "gridSpan") {
                                    colSpan = XmlUtils.attrByLocalName(prop, "val")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                }
                            }
                        }
                        "p" -> appendParagraph(cellChild, cellContent, rels, entries)
                        "tbl" -> appendTable(cellChild, cellContent, rels, entries)
                    }
                }
                val tag = if (rowIndex == 0) "th" else "td"
                val spanAttr = if (colSpan > 1) " colspan=\"$colSpan\"" else ""
                sb.append("<").append(tag).append(spanAttr).append(">")
                    .append(cellContent.ifBlank { "&nbsp;" })
                    .append("</").append(tag).append(">")
            }
            sb.append("</tr>\n")
            rowIndex++
        }
        sb.append("</table></div>\n")
    }

    private fun detectHeadingLevel(style: String): Int {
        val lower = style.lowercase(Locale.ROOT)
        return when {
            lower == "title" -> 1
            lower == "subtitle" -> 2
            lower.startsWith("heading") -> lower.removePrefix("heading").trim().toIntOrNull()?.coerceIn(1, 6) ?: 0
            lower.startsWith("标题") -> lower.removePrefix("标题").trim().toIntOrNull()?.coerceIn(1, 6) ?: 0
            lower.matches(Regex("[1-6]")) -> lower.toInt()
            else -> 0
        }
    }

    /**
     * Basic text extraction fallback for legacy binary .doc (OLE2) files.
     */
    fun parseLegacyDocToHtml(
        bytes: ByteArray,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val extracted = extractReadableSegments(bytes)
        val notice = "<div class=\"notice-banner\">提示：当前为旧版二进制 .doc 格式，已启用轻量化纯文本提取模式。如需完整排版、表格与图片效果，建议另存为 .docx 格式后阅读。</div>"
        val body = if (extracted.isEmpty()) {
            "$notice<div class=\"empty-state\">未能从该旧版 .doc 文件中提取到可读文本。</div>"
        } else {
            notice + extracted.joinToString("\n") { "<p>${HtmlTemplate.escapeHtml(it)}</p>" }
        }
        return HtmlTemplate.wrapHtml(body, theme, fontScalePercent)
    }

    private fun extractReadableSegments(bytes: ByteArray): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i + 1 < bytes.size) {
            val code = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            val ch = code.toChar()
            val isReadable = (code in 0x20..0x7E) || (code in 0x4E00..0x9FFF) ||
                (code in 0x3000..0x303F) || (code in 0xFF00..0xFFEF) || ch == '\t'
            if (isReadable) {
                current.append(ch)
            } else {
                val seg = current.toString().trim()
                if (seg.length >= 6 && seg.any { it.isLetterOrDigit() || it.code in 0x4E00..0x9FFF }) {
                    result.add(seg)
                }
                current.clear()
            }
            i += 2
        }
        val tail = current.toString().trim()
        if (tail.length >= 6) result.add(tail)
        return result.distinct().take(500)
    }
}
