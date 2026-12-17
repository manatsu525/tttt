package com.docreader.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.docreader.app.R
import com.docreader.app.databinding.ActivityMainBinding
import com.docreader.app.model.DocumentType
import com.docreader.app.model.RecentDocument
import com.docreader.app.storage.AppStorage
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var storage: AppStorage
    private lateinit var adapter: RecentDocumentAdapter

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            // Persist read permission inside SAF without copying the file to external storage
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            openUriInReader(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = AppStorage(this)

        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_clear_cache -> {
                    val freed = storage.clearPreviewCache()
                    val msg = if (freed > 0) {
                        "已清理临时缓存 ${Formatter.formatShortFileSize(this, freed)}"
                    } else {
                        "当前无临时缓存文件"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    true
                }
                R.id.action_privacy -> {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.privacy_title)
                        .setMessage(R.string.privacy_message)
                        .setPositiveButton("我知道了", null)
                        .show()
                    true
                }
                else -> false
            }
        }

        adapter = RecentDocumentAdapter(
            onOpen = { doc ->
                val uri = Uri.parse(doc.uriString)
                openUriInReader(uri, fallbackName = doc.displayName, fallbackMime = doc.mimeType)
            },
            onRemove = { doc ->
                storage.removeRecentDocument(doc.uriString)
                refreshRecents()
            }
        )

        binding.rvRecents.layoutManager = LinearLayoutManager(this)
        binding.rvRecents.adapter = adapter

        binding.btnOpenDocument.setOnClickListener {
            // Use */* so Android always allows selecting .md, .docx, .xlsx, .pptx, .pdf, .txt, .csv
            openDocumentLauncher.launch(arrayOf("*/*"))
        }

        binding.btnOpenGuide.setOnClickListener {
            val intent = Intent(this, ReaderActivity::class.java).apply {
                putExtra(ReaderActivity.EXTRA_BUILT_IN_GUIDE, true)
            }
            startActivity(intent)
        }

        binding.btnClearRecents.setOnClickListener {
            storage.clearRecentDocuments()
            refreshRecents()
            Toast.makeText(this, "已清空最近阅读记录", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshRecents()
    }

    private fun refreshRecents() {
        val list = storage.getRecentDocuments()
        adapter.submitList(list)
        val hasItems = list.isNotEmpty()
        binding.rvRecents.visibility = if (hasItems) View.VISIBLE else View.GONE
        binding.tvEmptyRecents.visibility = if (hasItems) View.GONE else View.VISIBLE
        binding.btnClearRecents.visibility = if (hasItems) View.VISIBLE else View.GONE
    }

    private fun openUriInReader(
        uri: Uri,
        fallbackName: String? = null,
        fallbackMime: String? = null
    ) {
        val meta = queryUriMeta(uri, fallbackName, fallbackMime)
        storage.recordRecentDocument(meta)
        val intent = Intent(this, ReaderActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(ReaderActivity.EXTRA_DISPLAY_NAME, meta.displayName)
            putExtra(ReaderActivity.EXTRA_MIME_TYPE, meta.mimeType)
        }
        startActivity(intent)
    }

    private fun queryUriMeta(
        uri: Uri,
        fallbackName: String?,
        fallbackMime: String?
    ): RecentDocument {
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
        val resolvedName = name?.ifBlank { null }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
            ?: "未命名文档"
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: fallbackMime
        val docType = DocumentType.detect(resolvedName, mime)
        return RecentDocument(
            uriString = uri.toString(),
            displayName = resolvedName,
            mimeType = mime,
            type = docType,
            sizeBytes = size,
            lastOpenedAt = System.currentTimeMillis()
        )
    }
}
