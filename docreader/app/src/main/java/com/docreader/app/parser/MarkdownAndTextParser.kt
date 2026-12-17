package com.docreader.app.parser

import com.docreader.app.model.ReaderTheme
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

object MarkdownAndTextParser {

    private val extensions = listOf(
        TablesExtension.create(),
        StrikethroughExtension.create(),
        TaskListItemsExtension.create()
    )

    private val mdParser: Parser = Parser.builder()
        .extensions(extensions)
        .build()

    private val mdRenderer: HtmlRenderer = HtmlRenderer.builder()
        .extensions(extensions)
        .escapeHtml(true)
        .sanitizeUrls(true)
        .build()

    fun parseMarkdownToHtml(
        bytes: ByteArray,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val markdown = XmlUtils.decodeTextSmart(bytes)
        val document = mdParser.parse(markdown)
        var rendered = mdRenderer.render(document)
        // Wrap GFM tables in responsive scroll container for mobile screens
        rendered = rendered
            .replace("<table>", "<div class=\"table-wrap\"><table>")
            .replace("</table>", "</table></div>")
        return HtmlTemplate.wrapHtml(rendered, theme, fontScalePercent)
    }

    fun parsePlainTextToHtml(
        bytes: ByteArray,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val text = XmlUtils.decodeTextSmart(bytes)
        val escaped = HtmlTemplate.escapeHtml(text)
        val body = "<pre class=\"plain-text\">$escaped</pre>"
        val extraCss = """
            .plain-text {
              background: transparent;
              border: none;
              padding: 0;
              margin: 0;
              white-space: pre-wrap;
              word-break: break-word;
              font-family: inherit;
              font-size: 1em;
              line-height: 1.75;
            }
        """.trimIndent()
        return HtmlTemplate.wrapHtml(body, theme, fontScalePercent, extraCss)
    }

    fun parseLocalHtmlToSafeHtml(
        bytes: ByteArray,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val raw = XmlUtils.decodeTextSmart(bytes)
        // Strip script tags for safe offline viewing
        val sanitized = raw.replace(Regex("(?is)<script[^>]*>.*?</script>"), "")
        return if (sanitized.contains("<html", ignoreCase = true)) {
            sanitized
        } else {
            HtmlTemplate.wrapHtml(sanitized, theme, fontScalePercent)
        }
    }

    val builtInGuideMarkdown: String = """
# 轻阅文档 · 使用指南

欢迎使用 **轻阅文档**！这是一款专为手机阅读体验优化的轻量化全能文档阅读器，采用严格的 **零外部存储残留** 沙盒架构。

## 支持的文档格式

| 格式类型 | 支持后缀 | 移动端阅读特性 |
| :--- | :--- | :--- |
| **Word 文档** | `.docx` / `.doc` | 标题层级、粗斜体样式、列表、表格横向滚动、内嵌图片显示 |
| **Excel 表格** | `.xlsx` / `.csv` / `.tsv` | 多工作表标签切换、冻结行列标题、数值右对齐、中文编码自动识别 |
| **PPT 演示文稿** | `.pptx` | 幻灯片卡片流、文字层级、表格、图片与可折叠演讲者备注 |
| **PDF 文档** | `.pdf` | 系统原生 `PdfRenderer` 高清渲染、缩放调节、页码跳转与夜间反色 |
| **Markdown** | `.md` / `.markdown` | GFM 表格、代码块、任务清单、引用块与护眼排版 |
| **纯文本 / 代码** | `.txt` / `.log` / `.json` / `.xml` | 自动识别 UTF-8 / GB18030 中文编码，告别乱码 |

## 无残留卸载保障

- [x] **零外部存储权限**：不申请 `WRITE_EXTERNAL_STORAGE` 或 `MANAGE_EXTERNAL_STORAGE`
- [x] **纯沙盒运行**：所有临时预览缓存与最近记录均保存在应用私有目录，绝不在 `/sdcard` 创建任何文件夹
- [x] **彻底卸载**：卸载应用时，系统会自动清空全部应用数据与缓存，不留任何残留文件

> 提示：你也可以在手机的「文件管理」、微信或下载目录中，直接点击任意文档并选择 **轻阅文档** 打开！
    """.trimIndent()
}
