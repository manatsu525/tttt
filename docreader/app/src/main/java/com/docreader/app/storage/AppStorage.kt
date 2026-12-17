package com.docreader.app.storage

import android.content.Context
import android.net.Uri
import com.docreader.app.model.ReaderTheme
import com.docreader.app.model.RecentDocument
import java.io.File

/**
 * Strictly app-private sandbox storage.
 * Never writes to shared/external storage so uninstalling removes 100% of files with zero residue.
 */
class AppStorage(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getRecentDocuments(): List<RecentDocument> {
        return RecentDocument.listFromJson(prefs.getString(KEY_RECENTS, null))
            .sortedByDescending { it.lastOpenedAt }
    }

    fun recordRecentDocument(doc: RecentDocument) {
        val current = getRecentDocuments().filterNot { it.uriString == doc.uriString }.toMutableList()
        current.add(0, doc)
        val trimmed = current.take(MAX_RECENTS)
        prefs.edit().putString(KEY_RECENTS, RecentDocument.listToJson(trimmed)).apply()
    }

    fun removeRecentDocument(uriString: String) {
        val updated = getRecentDocuments().filterNot { it.uriString == uriString }
        prefs.edit().putString(KEY_RECENTS, RecentDocument.listToJson(updated)).apply()
    }

    fun clearRecentDocuments() {
        prefs.edit().remove(KEY_RECENTS).apply()
    }

    fun getReaderTheme(): ReaderTheme {
        return ReaderTheme.fromName(prefs.getString(KEY_THEME, ReaderTheme.LIGHT.name))
    }

    fun setReaderTheme(theme: ReaderTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
    }

    fun getFontScalePercent(): Int {
        return prefs.getInt(KEY_FONT_SCALE, 100).coerceIn(80, 180)
    }

    fun setFontScalePercent(percent: Int) {
        prefs.edit().putInt(KEY_FONT_SCALE, percent.coerceIn(80, 180)).apply()
    }

    fun getPreviewCacheDir(): File {
        val dir = File(appContext.cacheDir, "doc_preview")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Copies a content:// URI into an ephemeral file strictly inside app-private cacheDir.
     * Used only when a seekable File/ParcelFileDescriptor is required (e.g. PdfRenderer).
     */
    fun copyUriToPrivateCache(uri: Uri, prefix: String, suffix: String): File {
        clearPreviewCache()
        val target = File.createTempFile(prefix, suffix, getPreviewCacheDir())
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                input.copyTo(output, bufferSize = 16 * 1024)
            }
        } ?: error("无法读取所选文档内容")
        return target
    }

    fun clearPreviewCache(): Long {
        val dir = File(appContext.cacheDir, "doc_preview")
        if (!dir.exists()) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { file ->
            freed += file.length()
            file.delete()
        }
        return freed
    }

    fun getCacheSizeBytes(): Long {
        fun dirSize(file: File): Long {
            if (!file.exists()) return 0L
            if (file.isFile) return file.length()
            return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
        }
        return dirSize(appContext.cacheDir)
    }

    companion object {
        private const val PREFS_NAME = "doc_reader_prefs"
        private const val KEY_RECENTS = "recent_docs_v1"
        private const val KEY_THEME = "reader_theme"
        private const val KEY_FONT_SCALE = "font_scale_percent"
        private const val MAX_RECENTS = 25
    }
}
