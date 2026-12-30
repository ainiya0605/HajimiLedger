package com.hajimiledger.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 100% offline local custom background manager:
 * Copies a user-selected photo via Android SAF/PhotoPicker URI into app-private storage,
 * downsampling safely (max 1920px longest edge) so high-resolution phone photos never cause OOM.
 * Requires ZERO storage or network permissions.
 */
object CustomBackgroundStorage {
    private const val MAX_EDGE_PX: Int = 1920
    private const val FILE_PREFIX: String = "custom_bg_"

    suspend fun importFromUri(
        context: Context,
        sourceUri: Uri,
        previousPath: String?
    ): String? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(sourceUri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return@withContext null

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = appContext.contentResolver.openInputStream(sourceUri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@withContext null

        val outFile = File(appContext.filesDir, "${FILE_PREFIX}${System.currentTimeMillis()}.jpg")
        try {
            FileOutputStream(outFile).use { fos ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
        } finally {
            decoded.recycle()
        }

        // Clean up previous custom background file inside app-private filesDir
        deletePreviousSafely(appContext, previousPath, keepFile = outFile)
        outFile.absolutePath
    }

    suspend fun loadBitmapSafely(path: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        val file = File(path)
        if (!file.exists() || !file.isFile) return@withContext null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX)
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    suspend fun clearCustomBackground(context: Context, currentPath: String?) = withContext(Dispatchers.IO) {
        deletePreviousSafely(context.applicationContext, currentPath, keepFile = null)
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
