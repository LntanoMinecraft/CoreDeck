package com.lntano.coredeck.core.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

@Immutable
data class AppVisualMeta(
    val label: String,
    val icon: ImageBitmap?
)

/**
 * 基于 APK 物理路径的按需懒加载应用标签与图标缓存（零 QUERY_ALL_PACKAGES 权限）。
 * - 按 48dp 显示像素精确缩放后再写入 LRU 缓存；
 * - 使用 Semaphore(3) 限制并发 IO 解码路数，消除快速滑动时的 GC 抖动。
 */
class AppMetaCache(context: Context) {
    private val pm = context.applicationContext.packageManager
    private val cache = LruCache<String, AppVisualMeta>(256)
    private val decodeSemaphore = Semaphore(permits = 3)
    private val iconSizePx: Int = (48f * context.resources.displayMetrics.density)
        .toInt()
        .coerceIn(72, 192)

    fun peek(packageName: String): AppVisualMeta? = cache.get(packageName)

    suspend fun load(packageName: String, apkPath: String): AppVisualMeta = withContext(Dispatchers.IO) {
        cache.get(packageName)?.let { return@withContext it }

        decodeSemaphore.withPermit {
            cache.get(packageName)?.let { return@withPermit it }

            val meta = try {
                val pkgInfo = pm.getPackageArchiveInfo(apkPath, 0)
                val appInfo = pkgInfo?.applicationInfo
                if (appInfo != null) {
                    appInfo.sourceDir = apkPath
                    appInfo.publicSourceDir = apkPath
                    val label = runCatching {
                        appInfo.loadLabel(pm).toString().trim()
                    }.getOrDefault("").ifEmpty { packageName }
                    val icon = runCatching {
                        appInfo.loadIcon(pm).toScaledBitmap(iconSizePx)
                    }.getOrNull()
                    AppVisualMeta(label = label, icon = icon)
                } else {
                    AppVisualMeta(label = packageName, icon = null)
                }
            } catch (_: Throwable) {
                AppVisualMeta(label = packageName, icon = null)
            }

            cache.put(packageName, meta)
            meta
        }
    }

    private fun Drawable.toScaledBitmap(sizePx: Int): ImageBitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        setBounds(0, 0, sizePx, sizePx)
        draw(canvas)
        return bmp.asImageBitmap()
    }
}
