package com.lntano.coredeck.core.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppVisualMeta(
    val label: String,
    val icon: ImageBitmap?
)

/**
 * 基于 APK 物理路径的按需懒加载应用标签与图标缓存（零 QUERY_ALL_PACKAGES 权限）。
 * 解析时显式回填 sourceDir 与 publicSourceDir，避免 Android 资源加载失败。
 */
class AppMetaCache(context: Context) {
    private val pm = context.applicationContext.packageManager
    private val cache = LruCache<String, AppVisualMeta>(256)

    fun peek(packageName: String): AppVisualMeta? = cache.get(packageName)

    suspend fun load(packageName: String, apkPath: String): AppVisualMeta = withContext(Dispatchers.IO) {
        cache.get(packageName)?.let { return@withContext it }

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
                    appInfo.loadIcon(pm).toScaledBitmap(96)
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

    private fun Drawable.toScaledBitmap(sizePx: Int): ImageBitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        setBounds(0, 0, sizePx, sizePx)
        draw(canvas)
        return bmp.asImageBitmap()
    }
}
