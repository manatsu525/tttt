package com.docreader.app.parser

import com.docreader.app.model.ReaderTheme
import org.w3c.dom.Element
import java.io.InputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object PptxParser {

    // ================= plain-text extraction (legacy API, kept for compatibility) =================

    data class SlideData(
        val index: Int,
        val title: String,
        val paragraphs: List<Pair<Int, String>>,
        val tablesHtml: List<String>,
        val imagesDataUri: List<String>,
        val notes: String
    )

    fun parseSlides(input: InputStream): List<SlideData> {
        val entries = XmlUtils.readZipEntries(input)
        val slidePaths = resolveOrderedSlidePaths(entries)
        return slidePaths.mapIndexedNotNull { idx, slidePath ->
            val slideBytes = entries[slidePath] ?: return@mapIndexedNotNull null
            parseSingleSlide(idx + 1, slidePath, slideBytes, entries)
        }
    }

    // ================= layout-faithful slide rendering =================
    //
    // Each slide is rendered as a canvas with the real slide aspect ratio.
    // Every shape is positioned/sized from its a:xfrm (EMU -> % of slide),
    // font sizes are expressed in container-query units (cqw) relative to the
    // slide width so text scales exactly like in PowerPoint. Theme colors,
    // slide-layout placeholder geometry and font sizes are resolved so decks
    // that rely on layout inheritance still land in the right place.

    private const val EMU_PER_PT = 12700.0
    private const val MAX_IMAGE_BYTES = 6 * 1024 * 1024

    fun parseToHtml(
        input: InputStream,
        theme: ReaderTheme,
        fontScalePercent: Int
    ): String {
        val entries = XmlUtils.readZipEntries(input)
        val slidePaths = resolveOrderedSlidePaths(entries)
        if (slidePaths.isEmpty()) {
            return HtmlTemplate.wrapHtml(
                "<div class='empty-state'>无法解析此 PPT 文件或演示文稿不包含幻灯片。</div>",
                theme,
                fontScalePercent
            )
        }

        var slideCx = 12192000L
        var slideCy = 6858000L
        entries["ppt/presentation.xml"]?.let { presBytes ->
            val doc = runCatching { XmlUtils.parseXml(presBytes) }.getOrNull()
            val sz = doc?.let { descEl(it.documentElement, "sldSz") }
            if (sz != null) {
                slideCx = sz.getAttribute("cx").toLongOrNull()?.takeIf { it > 0 } ?: slideCx
                slideCy = sz.getAttribute("cy").toLongOrNull()?.takeIf { it > 0 } ?: slideCy
            }
        }

        val colors = loadColorContext(entries)

        val sb = StringBuilder()
        sb.append("<div class=\"ppt-summary\">共 ${slidePaths.size} 页幻灯片</div>\n")
        slidePaths.forEachIndexed { idx, slidePath ->
            sb.append(
                renderSlide(
                    idx + 1, slidePaths.size, slidePath, entries, colors, slideCx, slideCy
                )
            )
        }
        return HtmlTemplate.wrapHtml(sb.toString(), theme, fontScalePercent, PPT_CSS)
    }

    private fun renderSlide(
        index: Int,
        total: Int,
        slidePath: String,
        entries: Map<String, ByteArray>,
        colors: ColorContext,
        slideCx: Long,
        slideCy: Long
    ): String {
        val slideBytes = entries[slidePath] ?: return ""
        val doc = runCatching { XmlUtils.parseXml(slideBytes) }.getOrNull() ?: return ""
        val slideDir = slidePath.substringBeforeLast('/', "")
        val slideFile = slidePath.substringAfterLast('/')
        val relsPath = if (slideDir.isEmpty()) "_rels/$slideFile.rels" else "$slideDir/_rels/$slideFile.rels"
        val slideRels = XmlUtils.parseRelationships(entries[relsPath])

        val root = doc.documentElement
        val cSld = childEl(root, "cSld")
        val spTree = childEl(cSld, "spTree")

        val layout = loadLayoutContext(slideDir, slideRels, entries)
        val env = RenderEnv(entries, slideDir, slideRels, colors, slideCx, slideCy, layout.placeholders)
        val space = Space(0L, 0L, slideCx, slideCy, 1.0)

        val flowItems = ArrayList<String>()
        val shapesHtml = StringBuilder()
        if (spTree != null) {
            for (child in XmlUtils.childElements(spTree)) {
                shapesHtml.append(renderShapeElement(child, env, space, flowItems))
            }
        }
        if (flowItems.isNotEmpty()) {
            shapesHtml.append("<div class=\"slide-flow\">")
            flowItems.forEach { shapesHtml.append(it) }
            shapesHtml.append("</div>")
        }

        val bgCss = resolveBackground(cSld, slideDir, slideRels, layout, entries, colors)
        val defaultText = colors.schemeHex(colors.clrMap["tx1"] ?: "dk1") ?: "#111111"

        val sb = StringBuilder()
        sb.append("<section class=\"slide-block\">")
        sb.append("<div class=\"slide-label\">第 $index / $total 页</div>")
        sb.append("<div class=\"slide-canvas\" style=\"aspect-ratio:$slideCx/$slideCy;background:$bgCss;color:$defaultText;\">")
        sb.append(shapesHtml)
        sb.append("</div>")
        val notes = extractNotes(slideDir, slideRels, entries)
        if (notes.isNotBlank()) {
            sb.append("<details class=\"slide-notes\"><summary>演讲者备注</summary><p>")
                .append(HtmlTemplate.escapeHtml(notes).replace("\n", "<br/>"))
                .append("</p></details>")
        }
        sb.append("</section>\n")
        return sb.toString()
    }

    // ---------- rendering environment ----------

    private class Space(
        val offX: Long,
        val offY: Long,
        val w: Long,
        val h: Long,
        val scale: Double
    )

    private class PhDefault(
        val xfrm: Xfrm?,
        val levelSizes: Map<Int, Int>
    )

    private class LayoutContext(
        val placeholders: Map<String, PhDefault>,
        val cSld: Element?,
        val dir: String,
        val rels: Map<String, String>,
        val masterCSld: Element?,
        val masterDir: String,
        val masterRels: Map<String, String>
    )

    private class RenderEnv(
        val entries: Map<String, ByteArray>,
        val slideDir: String,
        val slideRels: Map<String, String>,
        val colors: ColorContext,
        val slideCx: Long,
        val slideCy: Long,
        val layoutPh: Map<String, PhDefault>
    ) {
        /** Convert a length measured in the given space's EMU to cqw of the slide width. */
        fun lenCqw(emu: Double, space: Space): Double =
            if (slideCx <= 0) 0.0 else emu * space.scale / slideCx * 100.0

        fun imageDataUri(rId: String): String? {
            val target = slideRels[rId] ?: return null
            val resolved = XmlUtils.resolveZipPath(slideDir, target)
            val bytes = entries[resolved] ?: return null
            if (bytes.size > MAX_IMAGE_BYTES) return null
            val mime = XmlUtils.guessImageMime(resolved) ?: return null
            return "data:$mime;base64,${XmlUtils.encodeBase64(bytes)}"
        }
    }

    private data class Xfrm(
        val x: Long, val y: Long, val cx: Long, val cy: Long,
        val chX: Long = 0L, val chY: Long = 0L, val chCx: Long = 0L, val chCy: Long = 0L,
        val rot: Double = 0.0, val flipH: Boolean = false, val flipV: Boolean = false
    )

    private fun parseXfrm(propsEl: Element?): Xfrm? {
        if (propsEl == null) return null
        val xf = childEl(propsEl, "xfrm") ?: return null
        var x = 0L; var y = 0L; var cx = 0L; var cy = 0L
        var chx = 0L; var chy = 0L; var chcx = 0L; var chcy = 0L
        for (c in XmlUtils.childElements(xf)) {
            when (XmlUtils.localName(c)) {
                "off" -> {
                    x = c.getAttribute("x").toLongOrNull() ?: 0L
                    y = c.getAttribute("y").toLongOrNull() ?: 0L
                }
                "ext" -> {
                    cx = c.getAttribute("cx").toLongOrNull() ?: 0L
                    cy = c.getAttribute("cy").toLongOrNull() ?: 0L
                }
                "chOff" -> {
                    chx = c.getAttribute("x").toLongOrNull() ?: 0L
                    chy = c.getAttribute("y").toLongOrNull() ?: 0L
                }
                "chExt" -> {
                    chcx = c.getAttribute("cx").toLongOrNull() ?: 0L
                    chcy = c.getAttribute("cy").toLongOrNull() ?: 0L
                }
            }
        }
        if (cx <= 0 && cy <= 0) return null
        return Xfrm(
            x, y, cx, cy, chx, chy, chcx, chcy,
            rot = (xf.getAttribute("rot").toLongOrNull() ?: 0L) / 60000.0,
            flipH = xf.getAttribute("flipH") == "1" || xf.getAttribute("flipH") == "true",
            flipV = xf.getAttribute("flipV") == "1" || xf.getAttribute("flipV") == "true"
        )
    }

    private fun posStyle(xf: Xfrm, space: Space): String {
        val w = if (space.w > 0) space.w else 1L
        val h = if (space.h > 0) space.h else 1L
        val left = (xf.x - space.offX) * 100.0 / w
        val top = (xf.y - space.offY) * 100.0 / h
        val width = xf.cx * 100.0 / w
        val height = xf.cy * 100.0 / h
        val sb = StringBuilder()
        sb.append("left:").append(fmt(left)).append("%;top:").append(fmt(top))
            .append("%;width:").append(fmt(width)).append("%;height:").append(fmt(height)).append("%;")
        val transforms = ArrayList<String>()
        if (xf.rot != 0.0) transforms.add("rotate(${fmt(xf.rot)}deg)")
        if (xf.flipH) transforms.add("scaleX(-1)")
        if (xf.flipV) transforms.add("scaleY(-1)")
        if (transforms.isNotEmpty()) {
            sb.append("transform:").append(transforms.joinToString(" ")).append(";")
        }
        return sb.toString()
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun childEl(parent: Element?, name: String): Element? {
        if (parent == null) return null
        return XmlUtils.childElements(parent).firstOrNull { XmlUtils.localName(it) == name }
    }

    private fun descEl(parent: Element?, name: String): Element? {
        if (parent == null) return null
        val nodes = parent.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == name) return el
        }
        return null
    }

    // ---------- theme colors ----------

    private class ColorContext(
        val scheme: Map<String, Int>,
        val clrMap: Map<String, String>
    ) {
        fun schemeHex(schemeName: String?): String? {
            if (schemeName == null) return null
            val rgb = scheme[schemeName] ?: scheme[clrMap[schemeName]] ?: return null
            return "#" + rgbToHex(rgb)
        }

        /** Resolve a color element (srgbClr / schemeClr / sysClr) incl. modifiers to a CSS color. */
        fun resolve(colorEl: Element?): String? {
            if (colorEl == null) return null
            var rgb: Int? = when (XmlUtils.localName(colorEl)) {
                "srgbClr" -> colorEl.getAttribute("val").toIntOrNull(16)
                "schemeClr" -> {
                    val name = colorEl.getAttribute("val")
                    scheme[name] ?: scheme[clrMap[name]]
                }
                "sysClr" -> colorEl.getAttribute("lastClr").toIntOrNull(16)
                else -> null
            }
            if (rgb == null) return null
            var alpha = 1.0
            var lumMod = 1.0
            var lumOff = 0.0
            var hasLum = false
            val mods = XmlUtils.childElements(colorEl)
            for (m in mods) {
                val v = m.getAttribute("val").toDoubleOrNull() ?: continue
                when (XmlUtils.localName(m)) {
                    "lumMod" -> { lumMod = v / 100000.0; hasLum = true }
                    "lumOff" -> { lumOff = v / 100000.0; hasLum = true }
                }
            }
            if (hasLum) rgb = applyLuminance(rgb!!, lumMod, lumOff)
            for (m in mods) {
                val v = m.getAttribute("val").toDoubleOrNull() ?: continue
                when (XmlUtils.localName(m)) {
                    "tint" -> rgb = tint(rgb!!, v / 100000.0)
                    "shade" -> rgb = shade(rgb!!, v / 100000.0)
                    "alpha" -> alpha = (v / 100000.0).coerceIn(0.0, 1.0)
                }
            }
            val r = (rgb!! shr 16) and 0xFF
            val g = (rgb!! shr 8) and 0xFF
            val b = rgb!! and 0xFF
            return if (alpha < 0.999) "rgba($r,$g,$b,${fmt(alpha)})" else "#" + rgbToHex(rgb!!)
        }

        fun solidFillOf(propsEl: Element?): String? {
            val sf = childEl(propsEl, "solidFill") ?: return null
            val colorEl = XmlUtils.childElements(sf).firstOrNull() ?: return null
            return resolve(colorEl)
        }
    }

    private fun rgbToHex(rgb: Int): String =
        String.format(Locale.US, "%06X", rgb and 0xFFFFFF)

    private fun tint(rgb: Int, t: Double): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        fun mix(c: Int) = (c + (255 - c) * t).roundToInt().coerceIn(0, 255)
        return (mix(r) shl 16) or (mix(g) shl 8) or mix(b)
    }

    private fun shade(rgb: Int, s: Double): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        fun mul(c: Int) = (c * s).roundToInt().coerceIn(0, 255)
        return (mul(r) shl 16) or (mul(g) shl 8) or mul(b)
    }

    private fun applyLuminance(rgb: Int, lumMod: Double, lumOff: Double): Int {
        val r = ((rgb shr 16) and 0xFF) / 255.0
        val g = ((rgb shr 8) and 0xFF) / 255.0
        val b = (rgb and 0xFF) / 255.0
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        var h = 0.0
        val l = (mx + mn) / 2.0
        val s = if (mx == mn) 0.0 else if (l < 0.5) (mx - mn) / (mx + mn) else (mx - mn) / (2.0 - mx - mn)
        if (mx != mn) {
            h = when (mx) {
                r -> 60.0 * (((g - b) / (mx - mn)) % 6.0)
                g -> 60.0 * ((b - r) / (mx - mn) + 2.0)
                else -> 60.0 * ((r - g) / (mx - mn) + 4.0)
            }
            if (h < 0) h += 360.0
        }
        val nl = (l * lumMod + lumOff).coerceIn(0.0, 1.0)
        val c = (1.0 - kotlin.math.abs(2.0 * nl - 1.0)) * s
        val x = c * (1.0 - kotlin.math.abs((h / 60.0) % 2.0 - 1.0))
        val m = nl - c / 2.0
        var rr = 0.0; var gg = 0.0; var bb = 0.0
        when {
            h < 60 -> { rr = c; gg = x }
            h < 120 -> { rr = x; gg = c }
            h < 180 -> { gg = c; bb = x }
            h < 240 -> { gg = x; bb = c }
            h < 300 -> { rr = x; bb = c }
            else -> { rr = c; bb = x }
        }
        val ri = ((rr + m) * 255).roundToInt().coerceIn(0, 255)
        val gi = ((gg + m) * 255).roundToInt().coerceIn(0, 255)
        val bi = ((bb + m) * 255).roundToInt().coerceIn(0, 255)
        return (ri shl 16) or (gi shl 8) or bi
    }

    private fun Double.roundToInt(): Int = kotlin.math.round(this).toInt()

    private fun loadColorContext(entries: Map<String, ByteArray>): ColorContext {
        val scheme = HashMap<String, Int>()
        val themePath = entries.keys.firstOrNull { it.startsWith("ppt/theme/") && it.endsWith(".xml") }
        if (themePath != null) {
            val doc = runCatching { XmlUtils.parseXml(entries[themePath]!!) }.getOrNull()
            val clrScheme = doc?.let { descEl(it.documentElement, "clrScheme") }
            if (clrScheme != null) {
                for (child in XmlUtils.childElements(clrScheme)) {
                    val name = XmlUtils.localName(child)
                    val colorEl = XmlUtils.childElements(child).firstOrNull()
                    val hex = when (colorEl?.let { XmlUtils.localName(it) }) {
                        "srgbClr" -> colorEl.getAttribute("val").toIntOrNull(16)
                        "sysClr" -> colorEl.getAttribute("lastClr").toIntOrNull(16)
                        else -> null
                    }
                    if (hex != null) scheme[name] = hex
                }
            }
        }
        val clrMap = HashMap<String, String>()
        val masterPath = entries.keys.firstOrNull {
            it.startsWith("ppt/slideMasters/") && it.endsWith(".xml") && !it.contains("_rels")
        }
        if (masterPath != null) {
            val doc = runCatching { XmlUtils.parseXml(entries[masterPath]!!) }.getOrNull()
            val mapEl = doc?.let { descEl(it.documentElement, "clrMap") }
            if (mapEl != null) {
                for (attr in listOf("bg1", "tx1", "bg2", "tx2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")) {
                    val v = mapEl.getAttribute(attr)
                    if (!v.isNullOrBlank()) clrMap[attr] = v
                }
            }
        }
        if (clrMap.isEmpty()) {
            clrMap.putAll(
                mapOf(
                    "bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2",
                    "accent1" to "accent1", "accent2" to "accent2", "accent3" to "accent3",
                    "accent4" to "accent4", "accent5" to "accent5", "accent6" to "accent6",
                    "hlink" to "hlink", "folHlink" to "folHlink"
                )
            )
        }
        return ColorContext(scheme, clrMap)
    }

    // ---------- slide layout inheritance (placeholder geometry / font sizes / background) ----------

    private fun loadLayoutContext(
        slideDir: String,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>
    ): LayoutContext {
        val empty = LayoutContext(emptyMap(), null, "", emptyMap(), null, "", emptyMap())
        val layoutTarget = slideRels.entries.firstOrNull { it.value.contains("slideLayout") }?.value
            ?: return empty
        val layoutPath = XmlUtils.resolveZipPath(slideDir, layoutTarget)
        val layoutBytes = entries[layoutPath] ?: return empty
        val layoutDoc = runCatching { XmlUtils.parseXml(layoutBytes) }.getOrNull() ?: return empty
        val layoutDir = layoutPath.substringBeforeLast('/', "")
        val layoutFile = layoutPath.substringAfterLast('/')
        val layoutRels = XmlUtils.parseRelationships(
            entries[if (layoutDir.isEmpty()) "_rels/$layoutFile.rels" else "$layoutDir/_rels/$layoutFile.rels"]
        )
        val layoutCSld = childEl(layoutDoc.documentElement, "cSld")
        val placeholders = parseLayoutPlaceholders(layoutCSld)

        var masterCSld: Element? = null
        var masterDir = ""
        var masterRels: Map<String, String> = emptyMap()
        val masterTarget = layoutRels.entries.firstOrNull { it.value.contains("slideMaster") }?.value
        if (masterTarget != null) {
            val masterPath = XmlUtils.resolveZipPath(layoutDir, masterTarget)
            val masterBytes = entries[masterPath]
            if (masterBytes != null) {
                val masterDoc = runCatching { XmlUtils.parseXml(masterBytes) }.getOrNull()
                masterCSld = masterDoc?.let { childEl(it.documentElement, "cSld") }
                masterDir = masterPath.substringBeforeLast('/', "")
                val masterFile = masterPath.substringAfterLast('/')
                masterRels = XmlUtils.parseRelationships(
                    entries[if (masterDir.isEmpty()) "_rels/$masterFile.rels" else "$masterDir/_rels/$masterFile.rels"]
                )
            }
        }
        return LayoutContext(placeholders, layoutCSld, layoutDir, layoutRels, masterCSld, masterDir, masterRels)
    }

    private fun parseLayoutPlaceholders(cSld: Element?): Map<String, PhDefault> {
        val result = HashMap<String, PhDefault>()
        val spTree = childEl(cSld, "spTree") ?: return result
        for (sp in XmlUtils.childElements(spTree)) {
            if (XmlUtils.localName(sp) != "sp") continue
            val ph = descEl(sp, "ph") ?: continue
            val type = ph.getAttribute("type").ifEmpty { "body" }
            val idx = ph.getAttribute("idx")
            val xf = parseXfrm(childEl(sp, "spPr"))
            val levelSizes = HashMap<Int, Int>()
            val txBody = childEl(sp, "txBody")
            if (txBody != null) {
                collectLevelSizes(childEl(txBody, "lstStyle"), levelSizes)
                for (p in XmlUtils.childElements(txBody)) {
                    if (XmlUtils.localName(p) != "p") continue
                    val pPr = childEl(p, "pPr")
                    val lvl = pPr?.getAttribute("lvl")?.toIntOrNull() ?: 0
                    val sz = childEl(pPr, "defRPr")?.getAttribute("sz")?.toIntOrNull()
                        ?: childEl(p, "endParaRPr")?.getAttribute("sz")?.toIntOrNull()
                    if (sz != null && !levelSizes.containsKey(lvl)) levelSizes[lvl] = sz
                }
            }
            val def = PhDefault(xf, levelSizes)
            result.putIfAbsent("$type|$idx", def)
            result.putIfAbsent("$type|", def)
        }
        return result
    }

    private fun collectLevelSizes(lstStyle: Element?, into: MutableMap<Int, Int>) {
        if (lstStyle == null) return
        for (child in XmlUtils.childElements(lstStyle)) {
            val name = XmlUtils.localName(child)
            if (!name.startsWith("lvl") || !name.endsWith("pPr")) continue
            val lvl = name.removePrefix("lvl").removeSuffix("pPr").toIntOrNull()?.minus(1) ?: continue
            val sz = childEl(child, "defRPr")?.getAttribute("sz")?.toIntOrNull() ?: continue
            into.putIfAbsent(lvl, sz)
        }
    }

    private fun placeholderOf(shape: Element): Pair<String, String>? {
        val ph = descEl(shape, "ph") ?: return null
        val type = ph.getAttribute("type").ifEmpty { "body" }
        return type to ph.getAttribute("idx")
    }

    private fun layoutDefaultFor(env: RenderEnv, shape: Element): PhDefault? {
        val (type, idx) = placeholderOf(shape) ?: return null
        return env.layoutPh["$type|$idx"] ?: env.layoutPh["$type|"]
    }

    private fun resolveBackground(
        slideCSld: Element?,
        slideDir: String,
        slideRels: Map<String, String>,
        layout: LayoutContext,
        entries: Map<String, ByteArray>,
        colors: ColorContext
    ): String {
        bgFromPart(slideCSld, slideDir, slideRels, entries, colors)?.let { return it }
        bgFromPart(layout.cSld, layout.dir, layout.rels, entries, colors)?.let { return it }
        bgFromPart(layout.masterCSld, layout.masterDir, layout.masterRels, entries, colors)?.let { return it }
        return "#FFFFFF"
    }

    private fun bgFromPart(
        cSld: Element?,
        dir: String,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        colors: ColorContext
    ): String? {
        val bg = childEl(cSld, "bg") ?: return null
        val bgPr = childEl(bg, "bgPr") ?: return null
        colors.solidFillOf(bgPr)?.let { return it }
        gradientCss(bgPr, colors)?.let { return it }
        val blipFill = childEl(bgPr, "blipFill")
        val blip = descEl(blipFill, "blip")
        val rId = blip?.let { XmlUtils.attrByLocalName(it, "embed") }
        if (rId != null) {
            val target = rels[rId]
            if (target != null) {
                val resolved = XmlUtils.resolveZipPath(dir, target)
                val bytes = entries[resolved]
                val mime = XmlUtils.guessImageMime(resolved)
                if (bytes != null && mime != null && bytes.size <= MAX_IMAGE_BYTES) {
                    val uri = "data:$mime;base64,${XmlUtils.encodeBase64(bytes)}"
                    return "url(\"$uri\") center/cover no-repeat"
                }
            }
        }
        return null
    }

    private fun gradientCss(propsEl: Element, colors: ColorContext): String? {
        val gf = childEl(propsEl, "gradFill") ?: return null
        val gsLst = childEl(gf, "gsLst") ?: return null
        val stops = ArrayList<Pair<Double, String>>()
        for (gs in XmlUtils.childElements(gsLst)) {
            if (XmlUtils.localName(gs) != "gs") continue
            val pos = gs.getAttribute("pos").toDoubleOrNull()?.div(1000.0) ?: continue
            val colorEl = XmlUtils.childElements(gs).firstOrNull() ?: continue
            val css = colors.resolve(colorEl) ?: continue
            stops.add(pos to css)
        }
        if (stops.size < 2) return stops.firstOrNull()?.second
        val lin = childEl(gf, "lin")
        val angDeg = (lin?.getAttribute("ang")?.toLongOrNull() ?: 0L) / 60000.0
        val cssAngle = 90.0 + angDeg
        val stopsCss = stops.joinToString(", ") { "${it.second} ${fmt(it.first)}%" }
        return "linear-gradient(${fmt(cssAngle)}deg, $stopsCss)"
    }

    // ---------- shape rendering ----------

    private fun renderShapeElement(
        el: Element,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        return when (XmlUtils.localName(el)) {
            "sp", "cxnSp" -> renderTextShape(el, env, space, flowItems)
            "pic" -> renderPicture(el, env, space, flowItems)
            "graphicFrame" -> renderGraphicFrame(el, env, space, flowItems)
            "grpSp" -> renderGroup(el, env, space, flowItems)
            else -> ""
        }
    }

    private fun shapeBackground(propsEl: Element?, env: RenderEnv): String {
        if (propsEl == null) return ""
        if (childEl(propsEl, "noFill") != null) return ""
        env.colors.solidFillOf(propsEl)?.let { return "background:$it;" }
        gradientCss(propsEl, env.colors)?.let { return "background:$it;" }
        val blipFill = childEl(propsEl, "blipFill")
        val blip = descEl(blipFill, "blip")
        val rId = blip?.let { XmlUtils.attrByLocalName(it, "embed") }
        if (rId != null) {
            env.imageDataUri(rId)?.let { return "background:url(\"$it\") center/cover no-repeat;" }
        }
        return ""
    }

    private fun shapeBorder(propsEl: Element?, env: RenderEnv, space: Space): String {
        val ln = childEl(propsEl, "ln") ?: return ""
        if (childEl(ln, "noFill") != null) return ""
        val color = env.colors.solidFillOf(ln) ?: "rgba(127,127,127,0.6)"
        val wEmu = ln.getAttribute("w").toDoubleOrNull() ?: EMU_PER_PT
        val wCqw = env.lenCqw(wEmu, space)
        val dashEl = childEl(ln, "prstDash")
        val style = when (dashEl?.getAttribute("val")) {
            "dash", "sysDash" -> "dashed"
            "dot", "sysDot" -> "dotted"
            else -> "solid"
        }
        return "border:${fmt(wCqw)}cqw $style $color;"
    }

    private fun shapeRadius(propsEl: Element?): String {
        val geom = childEl(propsEl, "prstGeom") ?: return ""
        return when (geom.getAttribute("prst")) {
            "ellipse" -> "border-radius:50%;"
            "roundRect", "round2SameRect", "round1Rect" -> "border-radius:8%;"
            else -> ""
        }
    }

    private fun renderTextShape(
        sp: Element,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        val spPr = childEl(sp, "spPr")
        var xf = parseXfrm(spPr)
        val layoutDef = layoutDefaultFor(env, sp)
        if (xf == null) xf = layoutDef?.xfrm
        val txBody = childEl(sp, "txBody")
        val phType = placeholderOf(sp)?.first
        val defaultPt = when (phType) {
            "title", "ctrTitle" -> 40.0
            "subTitle" -> 28.0
            else -> 18.0
        }
        val bg = shapeBackground(spPr, env)
        val border = shapeBorder(spPr, env, space)
        val radius = shapeRadius(spPr)
        val txHtml = txBody?.let {
            renderTxBody(it, env, space, defaultPt, layoutDef?.levelSizes ?: emptyMap())
        } ?: ""
        if (xf == null) {
            flowItems.add("<div class=\"slide-flow-item\" style=\"$bg$border$radius\">$txHtml</div>")
            return ""
        }
        return "<div class=\"shape\" style=\"${posStyle(xf, space)}$bg$border$radius\">$txHtml</div>"
    }

    private fun renderPicture(
        pic: Element,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        val spPr = childEl(pic, "spPr")
        val xf = parseXfrm(spPr)
        val blipFill = childEl(pic, "blipFill")
        val blip = descEl(blipFill, "blip")
        val rId = blip?.let { XmlUtils.attrByLocalName(it, "embed") }
        val uri = rId?.let { env.imageDataUri(it) }
        if (xf == null) {
            if (uri != null) flowItems.add("<div class=\"slide-flow-item\"><img src=\"$uri\" alt=\"\"/></div>")
            return ""
        }
        if (uri == null) {
            return "<div class=\"slide-ph\" style=\"${posStyle(xf, space)}\">图片</div>"
        }
        // Optional crop (a:srcRect, values in 1000ths of a percent)
        val srcRect = childEl(blipFill, "srcRect")
        val cl = (srcRect?.getAttribute("l")?.toDoubleOrNull() ?: 0.0) / 100000.0
        val ct = (srcRect?.getAttribute("t")?.toDoubleOrNull() ?: 0.0) / 100000.0
        val cr = (srcRect?.getAttribute("r")?.toDoubleOrNull() ?: 0.0) / 100000.0
        val cb = (srcRect?.getAttribute("b")?.toDoubleOrNull() ?: 0.0) / 100000.0
        if (cl <= 0 && ct <= 0 && cr <= 0 && cb <= 0) {
            return "<img class=\"pic\" src=\"$uri\" style=\"position:absolute;${posStyle(xf, space)}object-fit:fill;\" alt=\"\"/>"
        }
        val visW = (1.0 - cl - cr).coerceAtLeast(0.01)
        val visH = (1.0 - ct - cb).coerceAtLeast(0.01)
        val imgW = 100.0 / visW
        val imgH = 100.0 / visH
        val imgL = -cl * imgW
        val imgT = -ct * imgH
        return "<div class=\"pic-wrap\" style=\"${posStyle(xf, space)}\">" +
            "<img src=\"$uri\" style=\"position:absolute;left:${fmt(imgL)}%;top:${fmt(imgT)}%;width:${fmt(imgW)}%;height:${fmt(imgH)}%;max-width:none;\" alt=\"\"/></div>"
    }

    private fun renderGraphicFrame(
        gf: Element,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        val xf = parseXfrm(gf)
        val tbl = descEl(gf, "tbl")
        if (tbl != null) {
            return renderTable(tbl, xf, env, space, flowItems)
        }
        val graphicData = descEl(gf, "graphicData")
        val uri = graphicData?.getAttribute("uri") ?: ""
        val label = when {
            uri.contains("chart") -> "图表（暂不支持预览）"
            uri.contains("diagram") -> "图示（暂不支持预览）"
            else -> "嵌入内容（暂不支持预览）"
        }
        if (xf == null) {
            flowItems.add("<div class=\"slide-flow-item slide-ph-inline\">$label</div>")
            return ""
        }
        return "<div class=\"slide-ph\" style=\"${posStyle(xf, space)}\">${HtmlTemplate.escapeHtml(label)}</div>"
    }

    private fun renderGroup(
        grp: Element,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        val grpSpPr = childEl(grp, "grpSpPr")
        val xf = parseXfrm(grpSpPr)
        val children = XmlUtils.childElements(grp)
            .filter { it !== grpSpPr }
        if (xf == null || xf.chCx <= 0 || xf.chCy <= 0) {
            val sb = StringBuilder()
            for (child in children) sb.append(renderShapeElement(child, env, space, flowItems))
            return sb.toString()
        }
        val childSpace = Space(
            xf.chX, xf.chY, xf.chCx, xf.chCy,
            space.scale * (xf.cx.toDouble() / xf.chCx.toDouble())
        )
        val innerFlow = ArrayList<String>()
        val sb = StringBuilder()
        sb.append("<div class=\"grp\" style=\"${posStyle(xf, space)}\">")
        for (child in children) {
            sb.append(renderShapeElement(child, env, childSpace, innerFlow))
        }
        if (innerFlow.isNotEmpty()) {
            sb.append("<div class=\"slide-flow\">")
            innerFlow.forEach { sb.append(it) }
            sb.append("</div>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    private fun renderTable(
        tbl: Element,
        xf: Xfrm?,
        env: RenderEnv,
        space: Space,
        flowItems: MutableList<String>
    ): String {
        val gridCols = ArrayList<Long>()
        val tblGrid = childEl(tbl, "tblGrid")
        if (tblGrid != null) {
            for (gc in XmlUtils.childElements(tblGrid)) {
                if (XmlUtils.localName(gc) == "gridCol") {
                    gridCols.add(gc.getAttribute("w").toLongOrNull() ?: 0L)
                }
            }
        }
        val totalGridW = gridCols.sum().takeIf { it > 0 } ?: 1L
        val tblPr = childEl(tbl, "tblPr")
        val firstRowHeader = tblPr?.getAttribute("firstRow") == "1"

        val sb = StringBuilder()
        val tableStyle = if (xf != null) "position:absolute;${posStyle(xf, space)}" else "position:relative;width:100%;"
        sb.append("<table class=\"ppt-tbl\" style=\"$tableStyle\"><colgroup>")
        for (w in gridCols) {
            sb.append("<col style=\"width:").append(fmt(w * 100.0 / totalGridW)).append("%\"/>")
        }
        sb.append("</colgroup>")
        var rowIdx = 0
        for (tr in XmlUtils.childElements(tbl)) {
            if (XmlUtils.localName(tr) != "tr") continue
            val rowH = tr.getAttribute("h").toLongOrNull() ?: 0L
            val rowStyle = if (xf != null && xf.cy > 0 && rowH > 0) {
                " style=\"height:${fmt(rowH * 100.0 / xf.cy)}%\""
            } else ""
            val rowClass = if (firstRowHeader && rowIdx == 0) " class=\"hdr\"" else ""
            sb.append("<tr$rowClass$rowStyle>")
            for (tc in XmlUtils.childElements(tr)) {
                if (XmlUtils.localName(tc) != "tc") continue
                if (tc.getAttribute("hMerge") == "1" || tc.getAttribute("vMerge") == "1") continue
                val gridSpan = tc.getAttribute("gridSpan").toIntOrNull() ?: 1
                val rowSpan = tc.getAttribute("rowSpan").toIntOrNull() ?: 1
                val tcPr = childEl(tc, "tcPr")
                val cellStyle = StringBuilder()
                env.colors.solidFillOf(tcPr)?.let { cellStyle.append("background:$it;") }
                gradientCss(tcPr ?: tc, env.colors)?.let { if (cellStyle.isEmpty()) cellStyle.append("background:$it;") }
                for ((lnName, side) in listOf("lnL" to "left", "lnR" to "right", "lnT" to "top", "lnB" to "bottom")) {
                    val ln = childEl(tcPr, lnName) ?: continue
                    if (childEl(ln, "noFill") != null) {
                        cellStyle.append("border-$side:none;")
                        continue
                    }
                    val c = env.colors.solidFillOf(ln) ?: "rgba(127,127,127,0.45)"
                    val wEmu = ln.getAttribute("w").toDoubleOrNull() ?: EMU_PER_PT
                    cellStyle.append("border-$side:${fmt(env.lenCqw(wEmu, space))}cqw solid $c;")
                }
                when (tcPr?.getAttribute("anchor")) {
                    "ctr" -> cellStyle.append("vertical-align:middle;")
                    "b" -> cellStyle.append("vertical-align:bottom;")
                }
                val spanAttrs = StringBuilder()
                if (gridSpan > 1) spanAttrs.append(" colspan=\"$gridSpan\"")
                if (rowSpan > 1) spanAttrs.append(" rowspan=\"$rowSpan\"")
                val txBody = childEl(tc, "txBody")
                val cellHtml = txBody?.let { renderTxBody(it, env, space, 18.0, emptyMap()) } ?: ""
                sb.append("<td$spanAttrs style=\"$cellStyle\">").append(cellHtml).append("</td>")
            }
            sb.append("</tr>")
            rowIdx++
        }
        sb.append("</table>")
        if (xf == null) {
            flowItems.add("<div class=\"slide-flow-item\">${sb}</div>")
            return ""
        }
        return sb.toString()
    }

    // ---------- text body rendering ----------

    private fun renderTxBody(
        txBody: Element,
        env: RenderEnv,
        space: Space,
        defaultPt: Double,
        layoutLevelSizes: Map<Int, Int>
    ): String {
        val bodyPr = childEl(txBody, "bodyPr")
        val lIns = bodyPr?.getAttribute("lIns")?.toDoubleOrNull() ?: 91440.0
        val rIns = bodyPr?.getAttribute("rIns")?.toDoubleOrNull() ?: 91440.0
        val tIns = bodyPr?.getAttribute("tIns")?.toDoubleOrNull() ?: 45720.0
        val bIns = bodyPr?.getAttribute("bIns")?.toDoubleOrNull() ?: 45720.0
        val justify = when (bodyPr?.getAttribute("anchor")) {
            "ctr" -> "center"
            "b" -> "flex-end"
            else -> "flex-start"
        }
        val wrapNone = bodyPr?.getAttribute("wrap") == "none"
        var fontFactor = 1.0
        val normAutofit = childEl(bodyPr, "normAutofit")
        if (normAutofit != null) {
            fontFactor = (normAutofit.getAttribute("fontScale").toDoubleOrNull() ?: 100000.0) / 100000.0
        }
        val lstSizes = HashMap<Int, Int>()
        collectLevelSizes(childEl(txBody, "lstStyle"), lstSizes)

        val padStyle = "padding:${fmt(env.lenCqw(tIns, space))}cqw ${fmt(env.lenCqw(rIns, space))}cqw " +
            "${fmt(env.lenCqw(bIns, space))}cqw ${fmt(env.lenCqw(lIns, space))}cqw;"
        val sb = StringBuilder()
        sb.append("<div class=\"tx\" style=\"justify-content:$justify;$padStyle\">")

        val autoNumCounters = HashMap<Int, Int>()
        for (p in XmlUtils.childElements(txBody)) {
            if (XmlUtils.localName(p) != "p") continue
            sb.append(
                renderParagraph(p, env, space, defaultPt, fontFactor, wrapNone, lstSizes, layoutLevelSizes, autoNumCounters)
            )
        }
        sb.append("</div>")
        return sb.toString()
    }

    private fun renderParagraph(
        p: Element,
        env: RenderEnv,
        space: Space,
        defaultPt: Double,
        fontFactor: Double,
        wrapNone: Boolean,
        lstSizes: Map<Int, Int>,
        layoutLevelSizes: Map<Int, Int>,
        autoNumCounters: MutableMap<Int, Int>
    ): String {
        val pPr = childEl(p, "pPr")
        val lvl = pPr?.getAttribute("lvl")?.toIntOrNull() ?: 0
        val algn = when (pPr?.getAttribute("algn")) {
            "ctr" -> "center"
            "r" -> "right"
            "just" -> "justify"
            else -> "left"
        }
        val marL = pPr?.getAttribute("marL")?.toDoubleOrNull() ?: (lvl * 228600.0)
        val indent = pPr?.getAttribute("indent")?.toDoubleOrNull() ?: 0.0

        val style = StringBuilder()
        style.append("text-align:$algn;")
        style.append("padding-left:${fmt(env.lenCqw(marL, space))}cqw;")
        if (indent != 0.0) style.append("text-indent:${fmt(env.lenCqw(indent, space))}cqw;")
        if (wrapNone) style.append("white-space:nowrap;")

        val lnSpc = childEl(pPr, "lnSpc")
        if (lnSpc != null) {
            val pct = childEl(lnSpc, "lnSpcPct")?.getAttribute("val")?.toDoubleOrNull()
            val pts = childEl(lnSpc, "lnSpcPts")?.getAttribute("val")?.toDoubleOrNull()
            if (pct != null) style.append("line-height:${fmt(pct / 100000.0)};")
            else if (pts != null) style.append("line-height:${fmt(env.lenCqw(pts * 127.0, space))}cqw;")
        }
        val spcBef = childEl(pPr, "spcBef")?.let { childEl(it, "spcPts") }?.getAttribute("val")?.toDoubleOrNull()
        if (spcBef != null) style.append("margin-top:${fmt(env.lenCqw(spcBef * 127.0, space))}cqw;")
        val spcAft = childEl(pPr, "spcAft")?.let { childEl(it, "spcPts") }?.getAttribute("val")?.toDoubleOrNull()
        if (spcAft != null) style.append("margin-bottom:${fmt(env.lenCqw(spcAft * 127.0, space))}cqw;")

        // Bullet for this paragraph
        var bullet: String? = null
        if (pPr != null) {
            when {
                childEl(pPr, "buNone") != null -> autoNumCounters.clear()
                childEl(pPr, "buChar") != null -> {
                    autoNumCounters.clear()
                    bullet = childEl(pPr, "buChar")!!.getAttribute("char").ifEmpty { "•" }
                }
                childEl(pPr, "buAutoNum") != null -> {
                    val type = childEl(pPr, "buAutoNum")!!.getAttribute("type")
                    val n = (autoNumCounters[lvl] ?: 0) + 1
                    autoNumCounters[lvl] = n
                    autoNumCounters.keys.removeAll { it > lvl }
                    bullet = when (type) {
                        "arabicParenR" -> "$n)"
                        "arabicParen" -> "($n)"
                        "alphaUcPeriod" -> "${'A' + (n - 1) % 26}."
                        "alphaLcPeriod" -> "${'a' + (n - 1) % 26}."
                        "romanUcPeriod" -> "${toRoman(n)}."
                        "romanLcPeriod" -> "${toRoman(n).lowercase(Locale.US)}."
                        else -> "$n."
                    }
                }
                else -> autoNumCounters.clear()
            }
        }

        val defSz = childEl(pPr, "defRPr")?.getAttribute("sz")?.toIntOrNull()
        val defColor = env.colors.solidFillOf(childEl(pPr, "defRPr"))
        val endSz = childEl(p, "endParaRPr")?.getAttribute("sz")?.toIntOrNull()
        val levelSz = lstSizes[lvl] ?: layoutLevelSizes[lvl]

        val content = StringBuilder()
        var hasText = false
        if (bullet != null) {
            content.append("<span class=\"bu\">").append(HtmlTemplate.escapeHtml(bullet)).append("</span> ")
        }
        for (child in XmlUtils.childElements(p)) {
            when (XmlUtils.localName(child)) {
                "r", "fld" -> {
                    val text = childEl(child, "t")?.textContent ?: continue
                    if (text.isNotEmpty()) hasText = true
                    content.append(renderRun(child, env, space, fontFactor, defSz, endSz, levelSz, defaultPt, defColor))
                }
                "br" -> content.append("<br/>")
            }
        }
        if (!hasText && bullet == null) {
            return "<p class=\"txp\" style=\"$style\"><br/></p>"
        }
        return "<p class=\"txp\" style=\"$style\">$content</p>"
    }

    private fun renderRun(
        run: Element,
        env: RenderEnv,
        space: Space,
        fontFactor: Double,
        defSz: Int?,
        endSz: Int?,
        levelSz: Int?,
        defaultPt: Double,
        defColor: String?
    ): String {
        val rPr = childEl(run, "rPr")
        val text = childEl(run, "t")?.textContent.orEmpty()

        val szHundredths = rPr?.getAttribute("sz")?.toIntOrNull() ?: defSz ?: endSz ?: levelSz
        val pt = if (szHundredths != null) szHundredths / 100.0 else defaultPt
        val fontCqw = pt * EMU_PER_PT * fontFactor * space.scale / env.slideCx * 100.0

        val style = StringBuilder()
        style.append("font-size:${fmt(fontCqw)}cqw;")
        if (rPr?.getAttribute("b") == "1") style.append("font-weight:700;")
        if (rPr?.getAttribute("b") == "0") style.append("font-weight:400;")
        if (rPr?.getAttribute("i") == "1") style.append("font-style:italic;")
        val decorations = ArrayList<String>()
        val u = rPr?.getAttribute("u")
        if (u != null && u != "none") decorations.add("underline")
        val strike = rPr?.getAttribute("strike")
        if (strike != null && strike != "noStrike") decorations.add("line-through")
        if (decorations.isNotEmpty()) {
            style.append("text-decoration:").append(decorations.joinToString(" ")).append(";")
        }
        val baseline = rPr?.getAttribute("baseline")?.toIntOrNull() ?: 0
        if (baseline > 0) style.append("vertical-align:super;font-size:${fmt(fontCqw * 0.72)}cqw;")
        if (baseline < 0) style.append("vertical-align:sub;font-size:${fmt(fontCqw * 0.72)}cqw;")
        val color = env.colors.solidFillOf(rPr) ?: defColor
        if (color != null) style.append("color:$color;")
        val latin = childEl(rPr, "latin")?.getAttribute("typeface")
        val ea = childEl(rPr, "ea")?.getAttribute("typeface")
        val fonts = listOfNotNull(
            latin?.takeIf { it.isNotBlank() },
            ea?.takeIf { it.isNotBlank() }
        )
        if (fonts.isNotEmpty()) {
            val stack = fonts.joinToString(", ") { "'" + it.replace("'", "") + "'" }
            style.append("font-family:$stack, sans-serif;")
        }
        val spc = rPr?.getAttribute("spc")?.toDoubleOrNull()
        if (spc != null && spc != 0.0) {
            style.append("letter-spacing:${fmt(env.lenCqw(spc * 127.0, space))}cqw;")
        }
        return "<span style=\"$style\">${HtmlTemplate.escapeHtml(text)}</span>"
    }

    private fun toRoman(n: Int): String {
        if (n <= 0 || n > 3999) return n.toString()
        val table = listOf(
            1000 to "M", 900 to "CM", 500 to "D", 400 to "CD",
            100 to "C", 90 to "XC", 50 to "L", 40 to "XL",
            10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I"
        )
        var rest = n
        val sb = StringBuilder()
        for ((value, symbol) in table) {
            while (rest >= value) {
                sb.append(symbol)
                rest -= value
            }
        }
        return sb.toString()
    }

    // ================= legacy helpers (plain-text extraction) =================

    private fun resolveOrderedSlidePaths(entries: Map<String, ByteArray>): List<String> {
        val presBytes = entries["ppt/presentation.xml"]
        val rels = XmlUtils.parseRelationships(entries["ppt/_rels/presentation.xml.rels"])
        val ordered = ArrayList<String>()

        if (presBytes != null && rels.isNotEmpty()) {
            val doc = runCatching { XmlUtils.parseXml(presBytes) }.getOrNull()
            if (doc != null) {
                val nodes = doc.getElementsByTagName("*")
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    if (XmlUtils.localName(el) == "sldId") {
                        val rId = XmlUtils.attrByLocalName(el, "id")
                        val target = rId?.let { rels[it] }
                        if (!target.isNullOrBlank()) {
                            val resolved = XmlUtils.resolveZipPath("ppt", target)
                            if (entries.containsKey(resolved)) ordered.add(resolved)
                        }
                    }
                }
            }
        }

        if (ordered.isNotEmpty()) return ordered

        return entries.keys
            .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .sortedBy { it.substringAfter("slide").substringBefore(".xml").toIntOrNull() ?: Int.MAX_VALUE }
    }

    private fun parseSingleSlide(
        index: Int,
        slidePath: String,
        slideBytes: ByteArray,
        entries: Map<String, ByteArray>
    ): SlideData {
        val doc = XmlUtils.parseXml(slideBytes)
        val slideDir = slidePath.substringBeforeLast('/', "")
        val slideFile = slidePath.substringAfterLast('/')
        val relsPath = if (slideDir.isEmpty()) "_rels/$slideFile.rels" else "$slideDir/_rels/$slideFile.rels"
        val slideRels = XmlUtils.parseRelationships(entries[relsPath])

        var title = ""
        val paragraphs = ArrayList<Pair<Int, String>>()
        val tablesHtml = ArrayList<String>()
        val images = ArrayList<String>()

        val allNodes = doc.getElementsByTagName("*")
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
            when (XmlUtils.localName(el)) {
                "sp" -> {
                    val isTitleShape = isTitlePlaceholder(el)
                    val shapeLines = extractShapeParagraphs(el)
                    if (isTitleShape && title.isBlank() && shapeLines.isNotEmpty()) {
                        title = shapeLines.joinToString(" ") { it.second }
                    } else {
                        paragraphs.addAll(shapeLines)
                    }
                }
                "tbl" -> {
                    tablesHtml.add(extractSlideTableHtml(el))
                }
                "blip" -> {
                    val rId = XmlUtils.attrByLocalName(el, "embed") ?: continue
                    val target = slideRels[rId] ?: continue
                    val resolved = XmlUtils.resolveZipPath(slideDir, target)
                    val imgBytes = entries[resolved] ?: continue
                    val mime = XmlUtils.guessImageMime(resolved) ?: continue
                    if (imgBytes.size <= 4 * 1024 * 1024) {
                        images.add("data:$mime;base64,${XmlUtils.encodeBase64(imgBytes)}")
                    }
                }
            }
        }

        if (title.isBlank() && paragraphs.isNotEmpty()) {
            title = paragraphs.removeAt(0).second
        }

        val notes = extractNotes(slideDir, slideRels, entries)
        return SlideData(
            index = index,
            title = title,
            paragraphs = paragraphs,
            tablesHtml = tablesHtml,
            imagesDataUri = images,
            notes = notes
        )
    }

    private fun isTitlePlaceholder(sp: Element): Boolean {
        val nodes = sp.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "ph") {
                val type = el.getAttribute("type")
                if (type == "title" || type == "ctrTitle") return true
            }
        }
        return false
    }

    private fun extractShapeParagraphs(sp: Element): List<Pair<Int, String>> {
        val result = ArrayList<Pair<Int, String>>()
        val nodes = sp.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "p") {
                var lvl = 0
                val line = StringBuilder()
                for (child in XmlUtils.childElements(el)) {
                    when (XmlUtils.localName(child)) {
                        "pPr" -> lvl = child.getAttribute("lvl").toIntOrNull() ?: 0
                        "r", "fld" -> {
                            for (sub in XmlUtils.childElements(child)) {
                                if (XmlUtils.localName(sub) == "t") {
                                    line.append(sub.textContent.orEmpty())
                                }
                            }
                        }
                        "br" -> line.append("\n")
                    }
                }
                val text = line.toString().trim()
                if (text.isNotEmpty()) {
                    result.add(lvl to text)
                }
            }
        }
        return result
    }

    private fun extractSlideTableHtml(tbl: Element): String {
        val sb = StringBuilder("<div class=\"table-wrap\"><table>\n")
        var rowIdx = 0
        for (row in XmlUtils.childElements(tbl)) {
            if (XmlUtils.localName(row) != "tr") continue
            sb.append("<tr>")
            for (cell in XmlUtils.childElements(row)) {
                if (XmlUtils.localName(cell) != "tc") continue
                val cellText = StringBuilder()
                val tNodes = cell.getElementsByTagName("*")
                for (i in 0 until tNodes.length) {
                    val tEl = tNodes.item(i) as? Element ?: continue
                    if (XmlUtils.localName(tEl) == "t") {
                        cellText.append(tEl.textContent.orEmpty())
                    }
                }
                val tag = if (rowIdx == 0) "th" else "td"
                sb.append("<").append(tag).append(">")
                    .append(HtmlTemplate.escapeHtml(cellText.toString().trim()).ifEmpty { "&nbsp;" })
                    .append("</").append(tag).append(">")
            }
            sb.append("</tr>\n")
            rowIdx++
        }
        sb.append("</table></div>\n")
        return sb.toString()
    }

    private fun extractNotes(
        slideDir: String,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>
    ): String {
        val notesTarget = slideRels.values.firstOrNull { it.contains("notesSlide") } ?: return ""
        val notesPath = XmlUtils.resolveZipPath(slideDir, notesTarget)
        val notesBytes = entries[notesPath] ?: return ""
        val doc = runCatching { XmlUtils.parseXml(notesBytes) }.getOrNull() ?: return ""
        val lines = ArrayList<String>()
        val nodes = doc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (XmlUtils.localName(el) == "p") {
                val sb = StringBuilder()
                val subNodes = el.getElementsByTagName("*")
                for (j in 0 until subNodes.length) {
                    val sub = subNodes.item(j) as? Element ?: continue
                    if (XmlUtils.localName(sub) == "t") sb.append(sub.textContent.orEmpty())
                }
                val t = sb.toString().trim()
                if (t.isNotEmpty() && !t.matches(Regex("^\\d+$"))) lines.add(t)
            }
        }
        return lines.joinToString("\n")
    }

    // ================= slide canvas CSS =================

    private const val PPT_CSS = """
        .ppt-summary {
          font-size: 0.9em;
          color: var(--muted);
          margin-bottom: 12px;
        }
        .slide-block {
          margin-bottom: 22px;
        }
        .slide-label {
          font-size: 0.85em;
          color: var(--muted);
          font-weight: 600;
          margin: 0 2px 6px;
        }
        .slide-canvas {
          position: relative;
          width: 100%;
          container-type: inline-size;
          border-radius: 6px;
          overflow: hidden;
          box-shadow: 0 2px 10px rgba(0,0,0,0.20);
          line-height: 1.3;
        }
        .slide-canvas p {
          margin: 0;
        }
        .slide-canvas img {
          max-width: none;
          margin: 0;
          border-radius: 0;
          display: block;
        }
        .slide-canvas .shape {
          position: absolute;
          overflow: hidden;
        }
        .slide-canvas .grp {
          position: absolute;
        }
        .slide-canvas .pic-wrap {
          position: absolute;
          overflow: hidden;
        }
        .slide-canvas .tx {
          width: 100%;
          height: 100%;
          display: flex;
          flex-direction: column;
          overflow: hidden;
        }
        .slide-canvas .txp {
          white-space: pre-wrap;
          overflow-wrap: break-word;
          line-height: 1.3;
        }
        .slide-canvas .bu {
          white-space: nowrap;
        }
        .slide-canvas .slide-flow {
          position: absolute;
          left: 3%;
          top: 3%;
          width: 94%;
        }
        .slide-canvas .slide-flow-item {
          position: relative;
          margin-bottom: 2cqw;
          overflow: hidden;
        }
        .slide-canvas .slide-flow-item img {
          max-width: 100%;
          height: auto;
          margin: 0 auto;
        }
        .slide-canvas .slide-ph {
          position: absolute;
          border: 1px dashed rgba(127,127,127,0.65);
          background: rgba(127,127,127,0.08);
          color: #888;
          display: flex;
          align-items: center;
          justify-content: center;
          font-size: 3cqw;
          text-align: center;
        }
        .slide-canvas .slide-ph-inline {
          border: 1px dashed rgba(127,127,127,0.65);
          color: #888;
          padding: 8px;
          text-align: center;
        }
        .slide-canvas table.ppt-tbl {
          border-collapse: collapse;
          table-layout: fixed;
          min-width: 0;
          font-size: inherit;
        }
        .slide-canvas .ppt-tbl td,
        .slide-canvas .ppt-tbl th {
          border: 1px solid rgba(127,127,127,0.45);
          padding: 0;
          vertical-align: top;
          text-align: left;
          background: transparent;
          font-weight: 400;
        }
        .slide-canvas .ppt-tbl tr.hdr td {
          font-weight: 700;
        }
        .slide-canvas .ppt-tbl .tx {
          height: auto;
        }
        .slide-notes {
          border: 1px dashed var(--border);
          border-radius: 8px;
          padding: 8px 14px;
          margin-top: 8px;
          font-size: 0.9em;
          color: var(--muted);
        }
        .slide-notes summary {
          cursor: pointer;
          font-weight: 600;
        }
    """
}
