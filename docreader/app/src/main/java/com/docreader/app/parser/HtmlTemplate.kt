package com.docreader.app.parser

import com.docreader.app.model.ReaderTheme
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

object HtmlTemplate {

    fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun wrapHtml(
        bodyHtml: String,
        theme: ReaderTheme,
        fontScalePercent: Int,
        extraCss: String = "",
        extraScript: String = ""
    ): String {
        val baseFontPx = (16.0 * fontScalePercent / 100.0).coerceIn(12.0, 30.0)
        val formattedFontPx = String.format(Locale.US, "%.1f", baseFontPx)
        return """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0, user-scalable=yes"/>
<style>
  :root {
    --bg: ${theme.bgHex};
    --surface: ${theme.surfaceHex};
    --text: ${theme.textHex};
    --muted: ${theme.mutedHex};
    --border: ${theme.borderHex};
    --accent: ${theme.accentHex};
    --code-bg: ${theme.codeBgHex};
    --table-header: ${theme.tableHeaderBgHex};
  }
  * { box-sizing: border-box; }
  html, body {
    margin: 0;
    padding: 0;
    background: var(--bg);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "Noto Sans CJK SC", "PingFang SC", "Roboto", sans-serif;
    font-size: ${formattedFontPx}px;
    line-height: 1.7;
    word-wrap: break-word;
    overflow-wrap: break-word;
    -webkit-font-smoothing: antialiased;
  }
  .doc-container {
    padding: 16px 16px 64px 16px;
    max-width: 960px;
    margin: 0 auto;
  }
  h1, h2, h3, h4, h5, h6 {
    color: var(--text);
    line-height: 1.35;
    margin: 1.15em 0 0.5em 0;
    font-weight: 700;
  }
  h1 { font-size: 1.65em; border-bottom: 1px solid var(--border); padding-bottom: 0.3em; }
  h2 { font-size: 1.4em; border-bottom: 1px solid var(--border); padding-bottom: 0.2em; }
  h3 { font-size: 1.2em; }
  p { margin: 0.65em 0; }
  a { color: var(--accent); text-decoration: none; }
  img {
    max-width: 100%;
    height: auto;
    border-radius: 6px;
    display: block;
    margin: 12px auto;
  }
  blockquote {
    margin: 12px 0;
    padding: 8px 14px;
    border-left: 4px solid var(--accent);
    background: var(--surface);
    color: var(--muted);
    border-radius: 0 6px 6px 0;
  }
  pre {
    background: var(--code-bg);
    padding: 12px 14px;
    border-radius: 8px;
    overflow-x: auto;
    border: 1px solid var(--border);
    font-size: 0.88em;
    line-height: 1.5;
  }
  code {
    background: var(--code-bg);
    padding: 2px 5px;
    border-radius: 4px;
    font-family: ui-monospace, "SFMono-Regular", Menlo, Consolas, monospace;
    font-size: 0.9em;
  }
  pre code { background: transparent; padding: 0; }
  ul, ol { padding-left: 1.5em; margin: 0.6em 0; }
  li { margin: 0.25em 0; }
  hr { border: none; border-top: 1px solid var(--border); margin: 18px 0; }
  .table-wrap {
    width: 100%;
    overflow-x: auto;
    margin: 12px 0;
    border: 1px solid var(--border);
    border-radius: 8px;
    -webkit-overflow-scrolling: touch;
  }
  table {
    border-collapse: collapse;
    width: 100%;
    min-width: 320px;
    font-size: 0.92em;
  }
  th, td {
    border: 1px solid var(--border);
    padding: 7px 10px;
    text-align: left;
    vertical-align: top;
  }
  th {
    background: var(--table-header);
    font-weight: 600;
  }
  .notice-banner {
    background: var(--surface);
    border: 1px solid var(--border);
    border-left: 4px solid var(--accent);
    padding: 10px 12px;
    border-radius: 6px;
    color: var(--muted);
    font-size: 0.9em;
    margin-bottom: 14px;
  }
  .empty-state {
    text-align: center;
    color: var(--muted);
    padding: 40px 16px;
  }
  $extraCss
</style>
</head>
<body>
<div class="doc-container">
$bodyHtml
</div>
<script>
$extraScript
</script>
</body>
</html>
        """.trimIndent()
    }
}

object XmlUtils {
    private const val MAX_ENTRY_BYTES = 16 * 1024 * 1024 // 16 MB per entry
    private const val MAX_TOTAL_BYTES = 48 * 1024 * 1024 // 48 MB total uncompressed

    fun readZipEntries(input: InputStream): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var totalBytes = 0L
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val baos = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var entryBytes = 0
                    while (true) {
                        val read = zis.read(buf)
                        if (read <= 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                            break
                        }
                        baos.write(buf, 0, read)
                    }
                    if (entryBytes <= MAX_ENTRY_BYTES && totalBytes <= MAX_TOTAL_BYTES) {
                        val normalized = entry.name.replace('\\', '/').trimStart('/')
                        entries[normalized] = baos.toByteArray()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    fun childElements(node: Node): List<Element> {
        val result = ArrayList<Element>()
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) result.add(child)
        }
        return result
    }

    fun localName(el: Element): String = el.localName ?: el.tagName.substringAfter(':')

    fun attrByLocalName(el: Element, local: String): String? {
        val attrs = el.attributes ?: return null
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            val name = a.localName ?: a.nodeName.substringAfter(':')
            if (name == local) return a.nodeValue
        }
        return null
    }

    fun parseRelationships(relsBytes: ByteArray?): Map<String, String> {
        if (relsBytes == null) return emptyMap()
        val doc = runCatching { parseXml(relsBytes) }.getOrNull() ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        val rels = doc.getElementsByTagName("*")
        for (i in 0 until rels.length) {
            val el = rels.item(i) as? Element ?: continue
            if (localName(el) == "Relationship") {
                val id = el.getAttribute("Id")
                val target = el.getAttribute("Target")
                if (id.isNotBlank() && target.isNotBlank()) {
                    map[id] = target
                }
            }
        }
        return map
    }

    fun resolveZipPath(baseDir: String, target: String): String {
        val cleanTarget = target.replace('\\', '/')
        if (cleanTarget.startsWith("/")) return cleanTarget.trimStart('/')
        val combined = if (baseDir.isEmpty()) cleanTarget else "$baseDir/$cleanTarget"
        val parts = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/")
    }

    fun guessImageMime(path: String): String? {
        return when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            else -> null
        }
    }

    /**
     * Pure-Kotlin Base64 encoder compatible with Android API 24+ and JVM unit tests.
     */
    fun encodeBase64(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val hasB2 = i + 2 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            sb.append(alphabet[b0 shr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (b1 shr 4)])
            sb.append(if (hasB1) alphabet[((b1 and 0x0F) shl 2) or (b2 shr 6)] else '=')
            sb.append(if (hasB2) alphabet[b2 and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    /**
     * Decodes text bytes with BOM detection, strict UTF-8 validation, and GB18030 fallback
     * so Chinese TXT/CSV/MD files created on Windows never display garbled characters.
     */
    fun decodeTextSmart(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            utf8Decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            val gbk = runCatching { Charset.forName("GB18030") }
                .getOrElse { Charsets.UTF_8 }
            String(bytes, gbk)
        }
    }
}
