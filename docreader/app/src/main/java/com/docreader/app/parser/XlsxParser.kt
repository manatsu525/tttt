package com.docreader.app.parser

import com.docreader.app.model.ReaderTheme
import org.w3c.dom.Element
import java.io.InputStream
import java.util.Locale

object XlsxParser {

    data class SheetData(
        val name: String,
        val rows: List<List<String>>,
        val maxCols: Int
    )

    fun parseWorkbook(input: InputStream): List<SheetData> {
        val entries = XmlUtils.readZipEntries(input)
        val sharedStrings = parseSharedStrings(entries["xl/sharedStrings.xml"])
        val workbookBytes = entries["xl/workbook.xml"] ?: return emptyList()
        val rels = XmlUtils.parseRelationships(entries["xl/_rels/workbook.xml.rels"])

        val wbDoc = XmlUtils.parseXml(workbookBytes)
        val sheetTargets = ArrayList<Pair<String, String>>()
        val nodes = wbDoc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "sheet") {
                val name = el.getAttribute("name").ifBlank { "Sheet${sheetTargets.size + 1}" }
                val rId = XmlUtils.attrByLocalName(el, "id")
                val target = rId?.let { rels[it] }
                if (!target.isNullOrBlank()) {
                    sheetTargets.add(name to XmlUtils.resolveZipPath("xl", target))
                }
            }
        }

        if (sheetTargets.isEmpty()) {
            entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .forEachIndexed { idx, path -> sheetTargets.add("Sheet${idx + 1}" to path) }
        }

        return sheetTargets.mapNotNull { (name, path) ->
            val sheetBytes = entries[path] ?: return@mapNotNull null
            parseSheet(name, sheetBytes, sharedStrings)
        }
    }

    fun parseToHtml(
        input: InputStream,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val sheets = parseWorkbook(input)
        if (sheets.isEmpty()) {
            return HtmlTemplate.wrapHtml(
                "<div class='empty-state'>无法解析此 Excel 文件或工作簿为空。</div>",
                theme,
                fontScalePercent
            )
        }
        return renderSheetsHtml(sheets, theme, fontScalePercent)
    }

    fun parseCsvToHtml(
        bytes: ByteArray,
        fileName: String?,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val text = XmlUtils.decodeTextSmart(bytes)
        val delimiter = if (fileName?.lowercase(Locale.ROOT)?.endsWith(".tsv") == true) '\t' else ','
        val rows = parseCsvRows(text, delimiter)
        val maxCols = rows.maxOfOrNull { it.size } ?: 0
        val sheet = SheetData(
            name = fileName?.substringBeforeLast('.')?.ifBlank { "数据表" } ?: "数据表",
            rows = rows,
            maxCols = maxCols
        )
        return renderSheetsHtml(listOf(sheet), theme, fontScalePercent)
    }

    private fun renderSheetsHtml(
        sheets: List<SheetData>,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val sb = StringBuilder()
        if (sheets.size > 1) {
            sb.append("<div class=\"sheet-tabs\" role=\"tablist\">")
            sheets.forEachIndexed { index, sheet ->
                val activeClass = if (index == 0) " active" else ""
                sb.append("<button class=\"sheet-tab$activeClass\" onclick=\"switchSheet($index)\">")
                    .append(HtmlTemplate.escapeHtml(sheet.name))
                    .append("</button>")
            }
            sb.append("</div>\n")
        }

        sheets.forEachIndexed { index, sheet ->
            val displayStyle = if (index == 0) "" else " style=\"display:none;\""
            sb.append("<div class=\"sheet-panel\" id=\"sheet-$index\"$displayStyle>")
            sb.append("<div class=\"sheet-meta\">")
                .append(HtmlTemplate.escapeHtml(sheet.name))
                .append(" · ${sheet.rows.size} 行 × ${sheet.maxCols} 列</div>")
            if (sheet.rows.isEmpty() || sheet.maxCols == 0) {
                sb.append("<div class=\"empty-state\">此工作表为空</div>")
            } else {
                sb.append("<div class=\"table-wrap excel-wrap\"><table class=\"excel-table\">")
                sb.append("<thead><tr><th class=\"row-num\">#</th>")
                for (c in 0 until sheet.maxCols) {
                    sb.append("<th>").append(columnIndexToLetters(c)).append("</th>")
                }
                sb.append("</tr></thead><tbody>\n")
                sheet.rows.forEachIndexed { rIdx, row ->
                    sb.append("<tr><td class=\"row-num\">").append(rIdx + 1).append("</td>")
                    for (c in 0 until sheet.maxCols) {
                        val value = row.getOrNull(c).orEmpty()
                        val isNum = value.isNotEmpty() && value.matches(Regex("^-?\\d+(\\.\\d+)?%?$"))
                        val cls = if (isNum) " class=\"num\"" else ""
                        sb.append("<td$cls>").append(HtmlTemplate.escapeHtml(value)).append("</td>")
                    }
                    sb.append("</tr>\n")
                }
                sb.append("</tbody></table></div>")
            }
            sb.append("</div>\n")
        }

        val extraCss = """
            .doc-container { padding: 10px 10px 48px 10px; max-width: 100%; }
            .sheet-tabs {
              display: flex;
              gap: 8px;
              overflow-x: auto;
              padding: 4px 0 10px 0;
              margin-bottom: 6px;
              border-bottom: 1px solid var(--border);
              -webkit-overflow-scrolling: touch;
            }
            .sheet-tab {
              flex: 0 0 auto;
              padding: 7px 14px;
              border-radius: 999px;
              border: 1px solid var(--border);
              background: var(--surface);
              color: var(--text);
              font-size: 0.9em;
              cursor: pointer;
            }
            .sheet-tab.active {
              background: var(--accent);
              color: #FFFFFF;
              border-color: var(--accent);
              font-weight: 600;
            }
            .sheet-meta {
              font-size: 0.85em;
              color: var(--muted);
              margin: 4px 2px 8px 2px;
            }
            .excel-wrap { max-height: 78vh; overflow: auto; }
            .excel-table { width: max-content; min-width: 100%; font-size: 0.88em; }
            .excel-table thead th {
              position: sticky;
              top: 0;
              z-index: 2;
              text-align: center;
              white-space: nowrap;
            }
            .excel-table td { white-space: pre-wrap; max-width: 260px; }
            .excel-table td.num { text-align: right; font-variant-numeric: tabular-nums; }
            .excel-table .row-num {
              background: var(--table-header);
              color: var(--muted);
              text-align: center;
              font-weight: 600;
              min-width: 36px;
              position: sticky;
              left: 0;
              z-index: 1;
            }
            .excel-table tbody tr:nth-child(even) td:not(.row-num) {
              background: var(--surface);
            }
        """.trimIndent()

        val extraScript = """
            function switchSheet(idx) {
              var panels = document.querySelectorAll('.sheet-panel');
              var tabs = document.querySelectorAll('.sheet-tab');
              for (var i = 0; i < panels.length; i++) {
                panels[i].style.display = (i === idx) ? 'block' : 'none';
              }
              for (var j = 0; j < tabs.length; j++) {
                if (j === idx) tabs[j].classList.add('active');
                else tabs[j].classList.remove('active');
              }
            }
        """.trimIndent()

        return HtmlTemplate.wrapHtml(sb.toString(), theme, fontScalePercent, extraCss, extraScript)
    }

    private fun parseSharedStrings(bytes: ByteArray?): List<String> {
        if (bytes == null) return emptyList()
        val doc = runCatching { XmlUtils.parseXml(bytes) }.getOrNull() ?: return emptyList()
        val list = ArrayList<String>()
        val nodes = doc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "si") {
                val sb = StringBuilder()
                val subNodes = el.getElementsByTagName("*")
                for (j in 0 until subNodes.length) {
                    val sub = subNodes.item(j) as? Element ?: continue
                    if (XmlUtils.localName(sub) == "t") {
                        sb.append(sub.textContent.orEmpty())
                    }
                }
                list.add(sb.toString())
            }
        }
        return list
    }

    private fun parseSheet(
        name: String,
        sheetBytes: ByteArray,
        sharedStrings: List<String>
    ): SheetData {
        val doc = XmlUtils.parseXml(sheetBytes)
        val rowsMap = LinkedHashMap<Int, MutableMap<Int, String>>()
        var maxCol = 0
        var maxRow = 0

        val nodes = doc.getElementsByTagName("*")
        var fallbackRowIdx = 0
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) != "row") continue
            val rowNum = el.getAttribute("r").toIntOrNull()?.minus(1) ?: fallbackRowIdx
            fallbackRowIdx = rowNum + 1
            if (rowNum > 5000) break // Protect mobile memory on huge sheets

            val rowCells = rowsMap.getOrPut(rowNum) { LinkedHashMap() }
            var fallbackColIdx = 0
            for (cell in XmlUtils.childElements(el)) {
                if (XmlUtils.localName(cell) != "c") continue
                val ref = cell.getAttribute("r")
                val colIdx = if (ref.isNotBlank()) parseColIndex(ref) else fallbackColIdx
                fallbackColIdx = colIdx + 1
                if (colIdx > 200) continue

                val value = extractCellValue(cell, sharedStrings)
                if (value.isNotEmpty()) {
                    rowCells[colIdx] = value
                    if (colIdx + 1 > maxCol) maxCol = colIdx + 1
                    if (rowNum + 1 > maxRow) maxRow = rowNum + 1
                }
            }
        }

        val rows = ArrayList<List<String>>(maxRow)
        for (r in 0 until maxRow) {
            val map = rowsMap[r]
            val rowList = List(maxCol) { c -> map?.get(c).orEmpty() }
            rows.add(rowList)
        }
        return SheetData(name = name, rows = rows, maxCols = maxCol)
    }

    private fun extractCellValue(cell: Element, sharedStrings: List<String>): String {
        val type = cell.getAttribute("t")
        var rawValue: String? = null
        var inlineText: String? = null

        for (child in XmlUtils.childElements(cell)) {
            when (XmlUtils.localName(child)) {
                "v" -> rawValue = child.textContent
                "is" -> {
                    val sb = StringBuilder()
                    val tNodes = child.getElementsByTagName("*")
                    for (j in 0 until tNodes.length) {
                        val tEl = tNodes.item(j) as? Element ?: continue
                        if (XmlUtils.localName(tEl) == "t") sb.append(tEl.textContent.orEmpty())
                    }
                    inlineText = sb.toString()
                }
            }
        }

        return when (type) {
            "s" -> {
                val idx = rawValue?.trim()?.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
            }
            "inlineStr" -> inlineText.orEmpty()
            "b" -> if (rawValue?.trim() == "1") "TRUE" else "FALSE"
            "str", "e" -> rawValue.orEmpty()
            else -> formatNumberString(rawValue.orEmpty())
        }
    }

    private fun formatNumberString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val asDouble = trimmed.toDoubleOrNull() ?: return trimmed
        return if (asDouble == asDouble.toLong().toDouble() && !trimmed.contains('E', ignoreCase = true)) {
            asDouble.toLong().toString()
        } else {
            trimmed
        }
    }

    internal fun parseColIndex(cellRef: String): Int {
        var col = 0
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    internal fun columnIndexToLetters(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A' + rem))
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    internal fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var currentRow = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow)
                        currentRow = ArrayList()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow)
                        currentRow = ArrayList()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow)
        }
        return rows.take(5000)
    }
}
