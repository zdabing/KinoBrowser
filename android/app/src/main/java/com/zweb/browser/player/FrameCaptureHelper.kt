package com.zweb.browser.player

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import java.io.File
import java.io.FileOutputStream

object FrameCaptureHelper {
    fun captureAndSave(
        context: Context,
        surfaceView: View?,
        onResult: (Boolean, String) -> Unit,
    ) {
        if (surfaceView == null || surfaceView.width <= 0 || surfaceView.height <= 0) {
            onResult(false, "当前画面不可截图")
            return
        }
        if (surfaceView is TextureView) {
            val bitmap = runCatching { surfaceView.bitmap }.getOrNull()
            if (bitmap == null) {
                onResult(false, "当前画面不可截图")
                return
            }
            val saved = saveBitmapToPictures(context, bitmap)
            bitmap.recycle()
            if (saved != null) onResult(true, "截图已保存")
            else onResult(false, "截图保存失败")
            return
        }
        val targetSurface = surfaceView as? SurfaceView
        if (targetSurface == null) {
            onResult(false, "当前画面不可截图")
            return
        }
        val bitmap = Bitmap.createBitmap(targetSurface.width, targetSurface.height, Bitmap.Config.ARGB_8888)
        val handler = Handler(Looper.getMainLooper())
        try {
            PixelCopy.request(
                targetSurface,
                bitmap,
                { copyResult ->
                    if (copyResult == PixelCopy.SUCCESS) {
                        val saved = saveBitmapToPictures(context, bitmap)
                        bitmap.recycle()
                        if (saved != null) onResult(true, "截图已保存")
                        else onResult(false, "截图保存失败")
                    } else {
                        bitmap.recycle()
                        onResult(false, "截图失败 ($copyResult)")
                    }
                },
                handler,
            )
        } catch (t: Throwable) {
            bitmap.recycle()
            onResult(false, "截图异常: ${t.message ?: "unknown"}")
        }
    }

    private fun saveBitmapToPictures(context: Context, bitmap: Bitmap): String? {
        val fileName = "ZBrowser_${System.currentTimeMillis()}.png"
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ZBrowser")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri.toString()
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "ZBrowser",
                )
                dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                file.absolutePath
            }
        }.getOrNull()
    }
}
