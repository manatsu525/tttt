package com.docreader.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.docreader.app.R
import com.docreader.app.databinding.ActivityReaderBinding
import com.docreader.app.model.DocumentType
import com.docreader.app.model.ReaderTheme
import com.docreader.app.model.RecentDocument
import com.docreader.app.parser.DocxParser
import com.docreader.app.parser.HtmlTemplate
import com.docreader.app.parser.MarkdownAndTextParser
import com.docreader.app.parser.PptxParser
import com.docreader.app.parser.XlsxParser
import com.docreader.app.storage.AppStorage
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.roundToInt

class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private lateinit var storage: AppStorage

    private var isBuiltInGuide: Boolean = false
    private var currentUri: Uri? = null
    private var currentName: String = "文档"
    private var currentMime: String? = null
    private var currentType: DocumentType = DocumentType.UNKNOWN

    // PDF resources
    private var pdfFileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pdfAdapter: PdfPageAdapter? = null
    private var tempPdfCacheFile: File? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = AppStorage(this)

        binding.readerToolbar.setNavigationOnClickListener { finish() }
        binding.readerToolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_search -> {
                    if (currentType == DocumentType.PDF) {
                        showPageJumpDialog()
                    } else {
                        toggleSearchBar()
                    }
                    true
                }
                R.id.action_settings -> {
                    showReaderSettingsDialog()
                    true
                }
                else -> false
            }
        }

        setupWebView()
        setupSearchBar()
        setupPdfControls()
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        closePdfResources()
        // Delete ephemeral private cache file immediately when leaving the reader
        tempPdfCacheFile?.delete()
        tempPdfCacheFile = null
        binding.webView.destroy()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        binding.webView.settings.apply {
            // Needed strictly for local Excel sheet-tab switching; network/file access disabled
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                    return true
                }
                return false
            }
        }
    }

    private fun setupSearchBar() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString().orEmpty()
                if (q.isEmpty()) {
                    binding.webView.clearMatches()
                } else {
                    binding.webView.findAllAsync(q)
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                binding.webView.findNext(true)
                true
            } else {
                false
            }
        }
        binding.btnSearchNext.setOnClickListener { binding.webView.findNext(true) }
        binding.btnSearchPrev.setOnClickListener { binding.webView.findNext(false) }
        binding.btnSearchClose.setOnClickListener {
            binding.etSearch.setText("")
            binding.webView.clearMatches()
            binding.searchBar.visibility = View.GONE
        }
    }

    private fun toggleSearchBar() {
        if (binding.searchBar.visibility == View.VISIBLE) {
            binding.webView.clearMatches()
            binding.searchBar.visibility = View.GONE
        } else {
            binding.searchBar.visibility = View.VISIBLE
            binding.etSearch.requestFocus()
        }
    }

    private fun setupPdfControls() {
        val horizontalPaddingPx = (16 * resources.displayMetrics.density).roundToInt()

        binding.pdfZoomContainer.onZoomCommitted = { zoom, contentWidthPx ->
            binding.btnPdfZoomReset.text = "${(zoom * 100).roundToInt()}%"
            pdfAdapter?.setRenderWidthPx((contentWidthPx - horizontalPaddingPx).coerceAtLeast(480))
        }

        binding.btnPdfZoomOut.setOnClickListener {
            val next = (binding.pdfZoomContainer.getZoom() - 0.25f)
                .coerceIn(PdfPanZoomLayout.MIN_ZOOM, PdfPanZoomLayout.MAX_ZOOM)
            binding.pdfZoomContainer.setZoom(next)
        }
        binding.btnPdfZoomReset.setOnClickListener {
            binding.pdfZoomContainer.resetZoom()
        }
        binding.btnPdfZoomIn.setOnClickListener {
            val next = (binding.pdfZoomContainer.getZoom() + 0.25f)
                .coerceIn(PdfPanZoomLayout.MIN_ZOOM, PdfPanZoomLayout.MAX_ZOOM)
            binding.pdfZoomContainer.setZoom(next)
        }
        binding.btnPdfPageJump.setOnClickListener {
            showPageJumpDialog()
        }
        binding.pdfRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updatePdfPageIndicator()
            }
        })
    }

    private fun handleIncomingIntent(intent: Intent) {
        isBuiltInGuide = intent.getBooleanExtra(EXTRA_BUILT_IN_GUIDE, false)
        if (isBuiltInGuide) {
            currentUri = null
            currentName = "轻阅文档 · 使用指南.md"
            currentMime = "text/markdown"
            currentType = DocumentType.MARKDOWN
            binding.readerToolbar.title = currentName
            binding.readerToolbar.subtitle = currentType.displayName
            loadDocument()
            return
        }

        val uri = intent.data
        if (uri == null) {
            showError("未指定要打开的文档。")
            return
        }
        currentUri = uri
        val extraName = intent.getStringExtra(EXTRA_DISPLAY_NAME)
        val extraMime = intent.getStringExtra(EXTRA_MIME_TYPE) ?: intent.type
        val resolved = resolveUriDisplayInfo(uri, extraName, extraMime)
        currentName = resolved.first
        currentMime = resolved.second
        currentType = DocumentType.detect(currentName, currentMime)

        // Record in recents when opened via external ACTION_VIEW too
        storage.recordRecentDocument(
            RecentDocument(
                uriString = uri.toString(),
                displayName = currentName,
                mimeType = currentMime,
                type = currentType,
                sizeBytes = resolved.third,
                lastOpenedAt = System.currentTimeMillis()
            )
        )

        binding.readerToolbar.title = currentName
        binding.readerToolbar.subtitle = currentType.displayName
        loadDocument()
    }

    private fun resolveUriDisplayInfo(
        uri: Uri,
        fallbackName: String?,
        fallbackMime: String?
    ): Triple<String, String?, Long> {
        var name = fallbackName
        var size = -1L
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        val finalName = name?.ifBlank { null }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
            ?: "未命名文档"
        val finalMime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: fallbackMime
        return Triple(finalName, finalMime, size)
    }

    private fun loadDocument() {
        val theme = storage.getReaderTheme()
        val fontScale = storage.getFontScalePercent()

        binding.loadingLayout.visibility = View.VISIBLE
        binding.tvError.visibility = View.GONE
        binding.webView.visibility = View.GONE
        binding.pdfZoomContainer.visibility = View.GONE
        binding.pdfControlsBar.visibility = View.GONE

        if (isBuiltInGuide) {
            val html = MarkdownAndTextParser.parseMarkdownToHtml(
                MarkdownAndTextParser.builtInGuideMarkdown.toByteArray(Charsets.UTF_8),
                theme,
                fontScale
            )
            displayHtml(html, theme)
            return
        }

        val uri = currentUri ?: run {
            showError("文档地址无效。")
            return
        }

        if (currentType == DocumentType.PDF) {
            loadPdf(uri, theme)
        } else {
            loadHtmlBasedDocument(uri, theme, fontScale)
        }
    }

    private fun loadHtmlBasedDocument(uri: Uri, theme: ReaderTheme, fontScale: Int) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("无法读取该文件，请确认文件未被移动或删除。")

                    when (currentType) {
                        DocumentType.DOCX -> DocxParser.parseToHtml(ByteArrayInputStream(bytes), theme, fontScale)
                        DocumentType.DOC -> DocxParser.parseLegacyDocToHtml(bytes, theme, fontScale)
                        DocumentType.XLSX -> XlsxParser.parseToHtml(ByteArrayInputStream(bytes), theme, fontScale)
                        DocumentType.CSV -> XlsxParser.parseCsvToHtml(bytes, currentName, theme, fontScale)
                        DocumentType.PPTX -> PptxParser.parseToHtml(ByteArrayInputStream(bytes), theme, fontScale)
                        DocumentType.MARKDOWN -> MarkdownAndTextParser.parseMarkdownToHtml(bytes, theme, fontScale)
                        DocumentType.HTML -> MarkdownAndTextParser.parseLocalHtmlToSafeHtml(bytes, theme, fontScale)
                        DocumentType.TEXT -> MarkdownAndTextParser.parsePlainTextToHtml(bytes, theme, fontScale)
                        else -> {
                            if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                                HtmlTemplate.wrapHtml(
                                    "<div class='empty-state'>暂不支持直接打开此压缩或未知格式文件（${HtmlTemplate.escapeHtml(currentName)}）。</div>",
                                    theme,
                                    fontScale
                                )
                            } else {
                                MarkdownAndTextParser.parsePlainTextToHtml(bytes, theme, fontScale)
                            }
                        }
                    }
                }
            }

            result.onSuccess { html ->
                displayHtml(html, theme)
            }.onFailure { err ->
                showError("解析文档失败：${err.message ?: "未知错误"}")
            }
        }
    }

    private fun displayHtml(html: String, theme: ReaderTheme) {
        binding.loadingLayout.visibility = View.GONE
        binding.tvError.visibility = View.GONE
        binding.webView.setBackgroundColor(Color.parseColor(theme.bgHex))
        binding.webView.visibility = View.VISIBLE
        binding.webView.loadDataWithBaseURL("https://local.docreader/", html, "text/html", "UTF-8", null)
    }

    private fun loadPdf(uri: Uri, theme: ReaderTheme) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    closePdfResources()
                    val cacheFile = storage.copyUriToPrivateCache(uri, "pdf_", ".pdf")
                    tempPdfCacheFile = cacheFile
                    val fd = ParcelFileDescriptor.open(cacheFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = PdfRenderer(fd)
                    fd to renderer
                }
            }

            result.onSuccess { (fd, renderer) ->
                pdfFileDescriptor = fd
                pdfRenderer = renderer
                val displayWidth = resources.displayMetrics.widthPixels - (16 * resources.displayMetrics.density).roundToInt()
                val adapter = PdfPageAdapter(renderer, lifecycleScope, displayWidth.coerceAtLeast(600))
                adapter.setNightInvert(theme.isDark)
                pdfAdapter = adapter

                binding.pdfRecyclerView.layoutManager = LinearLayoutManager(this@ReaderActivity)
                binding.pdfRecyclerView.adapter = adapter
                binding.pdfRecyclerView.setBackgroundColor(Color.parseColor(theme.surfaceHex))
                binding.pdfZoomContainer.setBackgroundColor(Color.parseColor(theme.surfaceHex))
                binding.pdfZoomContainer.resetZoom()

                binding.loadingLayout.visibility = View.GONE
                binding.pdfZoomContainer.visibility = View.VISIBLE
                binding.pdfControlsBar.visibility = View.VISIBLE
                binding.btnPdfZoomReset.text = "100%"
                updatePdfPageIndicator()
            }.onFailure { err ->
                showError("无法打开 PDF 文档：${err.message ?: "文件可能已损坏或受密码保护"}")
            }
        }
    }

    private fun updatePdfPageIndicator() {
        val total = pdfRenderer?.pageCount ?: return
        val lm = binding.pdfRecyclerView.layoutManager as? LinearLayoutManager ?: return
        val firstVisible = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        binding.btnPdfPageJump.text = "${firstVisible + 1} / $total"
    }

    private fun showPageJumpDialog() {
        val total = pdfRenderer?.pageCount ?: return
        if (total <= 1) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "输入页码 (1 - $total)"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("跳转到指定页")
            .setView(input)
            .setPositiveButton("跳转") { _, _ ->
                val page = input.text.toString().toIntOrNull()
                if (page != null && page in 1..total) {
                    binding.pdfRecyclerView.scrollToPosition(page - 1)
                    binding.btnPdfPageJump.text = "$page / $total"
                } else {
                    Toast.makeText(this, "请输入 1 到 $total 之间的页码", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showReaderSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_reader_settings, null)
        val rgTheme = view.findViewById<RadioGroup>(R.id.rgTheme)
        val tvFontLabel = view.findViewById<TextView>(R.id.tvFontScaleLabel)
        val sbFont = view.findViewById<SeekBar>(R.id.sbFontScale)

        val currentTheme = storage.getReaderTheme()
        when (currentTheme) {
            ReaderTheme.LIGHT -> rgTheme.check(R.id.rbLight)
            ReaderTheme.SEPIA -> rgTheme.check(R.id.rbSepia)
            ReaderTheme.DARK -> rgTheme.check(R.id.rbDark)
        }

        val currentScale = storage.getFontScalePercent()
        sbFont.progress = ((currentScale - 80) / 10).coerceIn(0, 10)
        tvFontLabel.text = "字体大小：${currentScale}%"
        sbFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvFontLabel.text = "字体大小：${80 + progress * 10}%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.menu_settings)
            .setView(view)
            .setPositiveButton("应用") { _, _ ->
                val selectedTheme = when (rgTheme.checkedRadioButtonId) {
                    R.id.rbSepia -> ReaderTheme.SEPIA
                    R.id.rbDark -> ReaderTheme.DARK
                    else -> ReaderTheme.LIGHT
                }
                val selectedScale = 80 + sbFont.progress * 10
                storage.setReaderTheme(selectedTheme)
                storage.setFontScalePercent(selectedScale)

                if (currentType == DocumentType.PDF) {
                    pdfAdapter?.setNightInvert(selectedTheme.isDark)
                    val bgColor = Color.parseColor(selectedTheme.surfaceHex)
                    binding.pdfRecyclerView.setBackgroundColor(bgColor)
                    binding.pdfZoomContainer.setBackgroundColor(bgColor)
                } else {
                    loadDocument()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun closePdfResources() {
        pdfAdapter?.release()
        pdfAdapter = null
        runCatching { pdfRenderer?.close() }
        pdfRenderer = null
        runCatching { pdfFileDescriptor?.close() }
        pdfFileDescriptor = null
    }

    private fun showError(message: String) {
        binding.loadingLayout.visibility = View.GONE
        binding.webView.visibility = View.GONE
        binding.pdfZoomContainer.visibility = View.GONE
        binding.pdfControlsBar.visibility = View.GONE
        binding.tvError.visibility = View.VISIBLE
        binding.tvError.text = message
    }

    companion object {
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_MIME_TYPE = "extra_mime_type"
        const val EXTRA_BUILT_IN_GUIDE = "extra_built_in_guide"
    }
}
