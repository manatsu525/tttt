package com.docreader.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.docreader.app.databinding.ItemPdfPageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class PdfPageAdapter(
    private val renderer: PdfRenderer,
    private val scope: CoroutineScope,
    initialRenderWidthPx: Int
) : RecyclerView.Adapter<PdfPageAdapter.PageViewHolder>() {

    private val renderExecutor = Executors.newSingleThreadExecutor()
    private val renderDispatcher = renderExecutor.asCoroutineDispatcher()
    private var renderWidthPx: Int = initialRenderWidthPx.coerceIn(480, 2800)
    private var nightInvert: Boolean = false

    private val cacheSizeKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 6L).toInt().coerceAtLeast(8 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private val invertColorFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )

    fun setRenderWidthPx(newWidthPx: Int) {
        val clamped = newWidthPx.coerceIn(480, 2800)
        if (clamped != renderWidthPx) {
            renderWidthPx = clamped
            bitmapCache.evictAll()
            notifyDataSetChanged()
        }
    }

    fun setNightInvert(enabled: Boolean) {
        if (nightInvert != enabled) {
            nightInvert = enabled
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val binding = ItemPdfPageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        holder.bind(position)
    }

    override fun onViewRecycled(holder: PageViewHolder) {
        super.onViewRecycled(holder)
        holder.cancel()
    }

    override fun getItemCount(): Int = renderer.pageCount

    fun release() {
        bitmapCache.evictAll()
        renderExecutor.shutdownNow()
    }

    inner class PageViewHolder(
        private val binding: ItemPdfPageBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        private var renderJob: Job? = null

        fun cancel() {
            renderJob?.cancel()
            renderJob = null
        }

        fun bind(pageIndex: Int) {
            cancel()
            binding.tvPdfPageNum.text = "第 ${pageIndex + 1} / ${renderer.pageCount} 页"
            binding.ivPdfPage.colorFilter = if (nightInvert) invertColorFilter else null
            binding.ivPdfPage.setBackgroundColor(if (nightInvert) Color.parseColor("#121417") else Color.WHITE)

            val targetWidth = renderWidthPx
            val cacheKey = "${pageIndex}_$targetWidth"
            val cached = bitmapCache.get(cacheKey)
            if (cached != null && !cached.isRecycled) {
                binding.ivPdfPage.setImageBitmap(cached)
                return
            }

            binding.ivPdfPage.setImageDrawable(null)
            renderJob = scope.launch {
                val bmp = withContext(renderDispatcher) {
                    runCatching {
                        renderer.openPage(pageIndex).use { page ->
                            val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1)
                            val targetHeight = (page.height * scale).roundToInt().coerceIn(200, 4200)
                            val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            canvas.drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap
                        }
                    }.getOrNull()
                }
                if (bmp != null) {
                    bitmapCache.put(cacheKey, bmp)
                    binding.ivPdfPage.setImageBitmap(bmp)
                }
            }
        }
    }
}
