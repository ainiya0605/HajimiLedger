package com.hajimiledger.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 100% offline local custom background manager:
 * - Reads the picked URI in a single pass into an app-private temp file (safe for one-shot
 *   gallery/ColorOS/cloud URIs where opening InputStream twice fails).
 * - Decodes with ImageDecoder on Android 9+ (API 28+) for full JPG/PNG/WebP/HEIC/HEIF/AVIF
 *   support and automatic EXIF rotation, using ALLOCATOR_SOFTWARE so JPEG saving never fails.
 * - Falls back cleanly to BitmapFactory on Android 8.0–8.1 or if ImageDecoder rejects the stream.
 * - Downsamples safely (max 1920px longest edge) and composites alpha onto white before saving.
 * Requires ZERO storage or network permissions.
 */
object CustomBackgroundStorage {
    private const val MAX_EDGE_PX: Int = 1920
    private const val FILE_PREFIX: String = "custom_bg_"
    private const val TEMP_PREFIX: String = "tmp_bg_import_"

    suspend fun importFromUri(
        context: Context,
        sourceUri: Uri,
        previousPath: String?
    ): String? = importFromUriDetailed(context, sourceUri, previousPath).getOrNull()

    suspend fun importFromUriDetailed(
        context: Context,
        sourceUri: Uri,
        previousPath: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val tempFile = File(appContext.cacheDir, "${TEMP_PREFIX}${System.nanoTime()}.bin")
        try {
            // 1. Single-pass copy into app-private cache file
            val copiedBytes = copyUriToTempFile(appContext, sourceUri, tempFile)
            if (copiedBytes <= 0L) {
                return@withContext Result.failure(IllegalStateException("未能读取到图片内容（文件为空或无法访问）"))
            }

            // 2. Decode safely with ImageDecoder (API 28+) -> BitmapFactory fallback
            val decoded = decodeFromFile(tempFile)
                ?: return@withContext Result.failure(
                    IllegalStateException("无法解析该图片格式，请换一张 JPG/PNG/WebP 图片重试")
                )

            // 3. Composite transparent images (e.g. PNG/WebP stickers) cleanly onto white background
            val saveTarget = if (decoded.hasAlpha()) {
                val rgb = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
                Canvas(rgb).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(decoded, 0f, 0f, null)
                }
                decoded.recycle()
                rgb
            } else {
                decoded
            }

            // 4. Write compressed JPEG to app-private filesDir and verify success
            val outFile = File(appContext.filesDir, "${FILE_PREFIX}${System.currentTimeMillis()}.jpg")
            val compressedOk = try {
                FileOutputStream(outFile).use { fos ->
                    saveTarget.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                }
            } finally {
                saveTarget.recycle()
            }
            if (!compressedOk || !outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return@withContext Result.failure(IllegalStateException("保存背景图失败，请检查手机剩余存储空间"))
            }

            // 5. Clean up previous custom background file inside app-private filesDir
            deletePreviousSafely(appContext, previousPath, keepFile = outFile)
            Result.success(outFile.absolutePath)
        } catch (err: Throwable) {
            val detail = err.localizedMessage?.take(48)?.takeIf { it.isNotBlank() }
            val msg = if (detail != null) "读取图片失败：$detail" else "读取图片失败，请重试"
            Result.failure(IllegalStateException(msg, err))
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private fun copyUriToTempFile(context: Context, sourceUri: Uri, destFile: File): Long {
        val resolver = context.contentResolver
        val stream: InputStream = runCatching { resolver.openInputStream(sourceUri) }.getOrNull()
            ?: runCatching { resolver.openAssetFileDescriptor(sourceUri, "r")?.createInputStream() }.getOrNull()
            ?: throw IllegalStateException("系统未授权打开该图片")
        return stream.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        }
    }

    private fun decodeFromFile(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val viaImageDecoder = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val (targetW, targetH) = computeTargetSize(info.size.width, info.size.height, MAX_EDGE_PX)
                    if (targetW < info.size.width || targetH < info.size.height) {
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (viaImageDecoder != null) return viaImageDecoder
        }
        return decodeViaBitmapFactory(file)
    }

    private fun decodeViaBitmapFactory(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()

    suspend fun loadBitmapSafely(path: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        val file = File(path)
        if (!file.exists() || !file.isFile) return@withContext null
        decodeFromFile(file)
    }

    suspend fun clearCustomBackground(context: Context, currentPath: String?) = withContext(Dispatchers.IO) {
        deletePreviousSafely(context.applicationContext, currentPath, keepFile = null)
    }

    internal fun computeTargetSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        val scale = maxEdge.toDouble() / longest.toDouble()
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    internal fun computeInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxEdge) {
            longest /= 2
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun deletePreviousSafely(context: Context, previousPath: String?, keepFile: File?) {
        val dir = context.filesDir
        if (!previousPath.isNullOrBlank()) {
            val prev = File(previousPath)
            if (prev.parentFile == dir && prev != keepFile) {
                runCatching { prev.delete() }
            }
        }
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith(FILE_PREFIX) && file != keepFile) {
                runCatching { file.delete() }
            }
        }
    }
}
