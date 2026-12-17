package com.docreader.app.parser

import com.docreader.app.model.DocumentType
import com.docreader.app.model.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentParsersTest {

    private fun buildZip(files: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in files) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun detectDocumentTypesCorrectly() {
        assertEquals(DocumentType.DOCX, DocumentType.detect("报告.docx", null))
        assertEquals(DocumentType.XLSX, DocumentType.detect("财务表.XLSX", null))
        assertEquals(DocumentType.PPTX, DocumentType.detect("演示.pptx", null))
        assertEquals(DocumentType.PDF, DocumentType.detect("手册.pdf", null))
        assertEquals(DocumentType.MARKDOWN, DocumentType.detect("README.md", "application/octet-stream"))
        assertEquals(DocumentType.CSV, DocumentType.detect("data.csv", null))
        assertEquals(DocumentType.TEXT, DocumentType.detect("notes.txt", null))
    }

    @Test
    fun parseDocxHeadingsTextAndTables() {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>年度总结</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:rPr><w:b/></w:rPr><w:t>重点内容</w:t></w:r>
                  <w:r><w:t>：完成所有目标。</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>项目</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>状态</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>文档阅读器</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>已完成</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val zip = buildZip(mapOf("word/document.xml" to documentXml))
        val html = DocxParser.parseToHtml(ByteArrayInputStream(zip), ReaderTheme.LIGHT, 100)

        assertTrue(html.contains("<h1>年度总结</h1>"))
        assertTrue(html.contains("<strong>重点内容</strong>"))
        assertTrue(html.contains("<th><p>项目</p>"))
        assertTrue(html.contains("<td><p>文档阅读器</p>"))
    }

    @Test
    fun parseXlsxMultipleSheetsAndSharedStrings() {
        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="销售统计" sheetId="1" r:id="rId1"/>
                <sheet name="汇总" sheetId="2" r:id="rId2"/>
              </sheets>
            </workbook>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
            </Relationships>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <si><t>产品</t></si>
              <si><t>销量</t></si>
              <si><t>手机阅读器</t></si>
            </sst>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  <c r="B1" t="s"><v>1</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="s"><v>2</v></c>
                  <c r="B2"><v>1280</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val sheet2Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><t>总计</t></is></c><c r="B1"><v>1280</v></c></row>
              </sheetData>
            </worksheet>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val zip = buildZip(
            mapOf(
                "xl/workbook.xml" to workbookXml,
                "xl/_rels/workbook.xml.rels" to relsXml,
                "xl/sharedStrings.xml" to sharedStringsXml,
                "xl/worksheets/sheet1.xml" to sheet1Xml,
                "xl/worksheets/sheet2.xml" to sheet2Xml
            )
        )

        val sheets = XlsxParser.parseWorkbook(ByteArrayInputStream(zip))
        assertEquals(2, sheets.size)
        assertEquals("销售统计", sheets[0].name)
        assertEquals("手机阅读器", sheets[0].rows[1][0])
        assertEquals("1280", sheets[0].rows[1][1])
        assertEquals("总计", sheets[1].rows[0][0])

        val html = XlsxParser.parseToHtml(ByteArrayInputStream(zip), ReaderTheme.SEPIA, 110)
        assertTrue(html.contains("switchSheet(1)"))
        assertTrue(html.contains("销售统计"))
        assertTrue(html.contains("汇总"))
    }

    @Test
    fun parsePptxSlidesAndNotes() {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
            </p:presentation>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:txBody><a:p><a:r><a:t>季度汇报</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:sp>
                  <p:txBody><a:p><a:r><a:t>核心指标增长 35%</a:t></a:r></a:p></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val slide1Rels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide1.xml"/>
            </Relationships>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val notes1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                     xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody>
                <a:p><a:r><a:t>这里强调移动端流畅体验</a:t></a:r></a:p>
              </p:txBody></p:sp></p:spTree></p:cSld>
            </p:notes>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val zip = buildZip(
            mapOf(
                "ppt/presentation.xml" to presXml,
                "ppt/_rels/presentation.xml.rels" to presRels,
                "ppt/slides/slide1.xml" to slide1Xml,
                "ppt/slides/_rels/slide1.xml.rels" to slide1Rels,
                "ppt/notesSlides/notesSlide1.xml" to notes1Xml
            )
        )

        val slides = PptxParser.parseSlides(ByteArrayInputStream(zip))
        assertEquals(1, slides.size)
        assertEquals("季度汇报", slides[0].title)
        assertTrue(slides[0].paragraphs.any { it.second.contains("35%") })
        assertTrue(slides[0].notes.contains("移动端流畅体验"))
    }

    @Test
    fun parseMarkdownAndGbkChineseText() {
        val md = "# 标题\n\n| 列1 | 列2 |\n| --- | --- |\n| A | B |\n\n- [x] 已完成"
        val html = MarkdownAndTextParser.parseMarkdownToHtml(md.toByteArray(Charsets.UTF_8), ReaderTheme.DARK, 120)
        assertTrue(html.contains("<h1>标题</h1>"))
        assertTrue(html.contains("<div class=\"table-wrap\"><table>"))
        assertTrue(html.contains("checkbox"))

        val gbkBytes = "中文编码自动识别测试".toByteArray(Charset.forName("GB18030"))
        assertEquals("中文编码自动识别测试", XmlUtils.decodeTextSmart(gbkBytes))
    }
}
