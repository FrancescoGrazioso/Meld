package com.meld.branding

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.metrolist.android.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes, crops, saves, and cleans up the user-chosen custom app icon, and pins/updates/disables
 * the corresponding home-screen shortcut.
 */
object CustomAppIconManager {
    private const val FILE_NAME = "custom_app_icon.png"
    private const val ICON_SIZE_PX = 512
    private const val MAX_SOURCE_SIDE_PX = 2048
    private const val SHORTCUT_ID = "meld_custom_icon_shortcut"

    private fun iconFile(context: Context): File = File(context.filesDir, FILE_NAME)

    fun hasSavedIcon(context: Context): Boolean = iconFile(context).let { it.isFile && it.length() > 0L }

    suspend fun loadSavedBitmap(context: Context): Bitmap? =
        withContext(Dispatchers.IO) {
            val file = iconFile(context)
            if (!file.isFile) return@withContext null
            runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        }

    /**
     * Copies the picked URI stream in a single pass to a temporary cache file (PhotoPicker URIs on
     * many Android builds can only be opened once), decodes a software ARGB_8888 Bitmap for cropping,
     * and deletes the temporary cache file immediately.
     */
    suspend fun decodeSourceForCrop(
        context: Context,
        uri: Uri,
    ): Result<Bitmap> =
        withContext(Dispatchers.IO) {
            val tempFile = File(context.cacheDir, "custom_icon_pick_${System.nanoTime()}.tmp")
            try {
                runCatching {
                    copyUriToFile(context, uri, tempFile)
                    check(tempFile.isFile && tempFile.length() > 0L) { "Empty image file" }
                    decodeSoftwareBitmap(tempFile)
                }
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }

    /**
     * Crops the exact 1:1 region framed by [zoom] (>= 1f) and viewport-normalized pan offsets
     * ([panFractionX], [panFractionY]), saves a 512x512 PNG in internal storage, and returns it.
     */
    suspend fun cropAndSave(
        context: Context,
        source: Bitmap,
        zoom: Float,
        panFractionX: Float,
        panFractionY: Float,
    ): Result<Bitmap> =
        withContext(Dispatchers.IO) {
            runCatching {
                val srcW = source.width.toFloat()
                val srcH = source.height.toFloat()
                require(srcW > 0f && srcH > 0f) { "Invalid source bitmap size" }

                val clampedZoom = zoom.coerceAtLeast(1f)
                val baseScale = max(1f / srcW, 1f / srcH)
                val scale = baseScale * clampedZoom
                val dispW = srcW * scale
                val dispH = srcH * scale
                val maxPanX = max(0f, (dispW - 1f) / 2f)
                val maxPanY = max(0f, (dispH - 1f) / 2f)
                val clampedPanX = panFractionX.coerceIn(-maxPanX, maxPanX)
                val clampedPanY = panFractionY.coerceIn(-maxPanY, maxPanY)

                val cropSide = 1f / scale
                val srcLeft = ((srcW - cropSide) / 2f - clampedPanX / scale).coerceIn(0f, max(0f, srcW - cropSide))
                val srcTop = ((srcH - cropSide) / 2f - clampedPanY / scale).coerceIn(0f, max(0f, srcH - cropSide))

                val output = Bitmap.createBitmap(ICON_SIZE_PX, ICON_SIZE_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(output)
                val factor = ICON_SIZE_PX.toFloat() / cropSide
                val matrix =
                    Matrix().apply {
                        postTranslate(-srcLeft, -srcTop)
                        postScale(factor, factor)
                    }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(source, matrix, paint)

                val target = iconFile(context)
                val temp = File(context.filesDir, "$FILE_NAME.tmp")
                FileOutputStream(temp).use { out ->
                    if (!output.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        error("Unable to encode custom icon")
                    }
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                output
            }
        }

    /**
     * Deletes the saved custom icon from internal storage so zero bytes remain, and removes/disables
     * any custom home-screen shortcut created earlier.
     */
    fun removeCustomIcon(context: Context) {
        val file = iconFile(context)
        if (file.exists()) file.delete()
        val temp = File(context.filesDir, "$FILE_NAME.tmp")
        if (temp.exists()) temp.delete()
        runCatching {
            ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(SHORTCUT_ID))
            ShortcutManagerCompat.disableShortcuts(context, listOf(SHORTCUT_ID), "")
        }
    }

    /**
     * Updates an already-pinned custom shortcut in-place or requests pinning a new one.
     */
    fun applyShortcut(
        context: Context,
        croppedBitmap: Bitmap,
        label: CharSequence,
    ): Boolean {
        val launchIntent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        val icon =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                IconCompat.createWithAdaptiveBitmap(toAdaptiveCanvasBitmap(croppedBitmap))
            } else {
                IconCompat.createWithBitmap(croppedBitmap)
            }
        val shortcut =
            ShortcutInfoCompat
                .Builder(context, SHORTCUT_ID)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(icon)
                .setIntent(launchIntent)
                .build()

        val alreadyPinned =
            runCatching {
                ShortcutManagerCompat
                    .getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                    .any { it.id == SHORTCUT_ID }
            }.getOrDefault(false)

        if (alreadyPinned) {
            runCatching {
                ShortcutManagerCompat.enableShortcuts(context, listOf(shortcut))
                ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))
            }
            return true
        }

        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return false
        }
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    /**
     * Places the 1:1 cropped image inside Android's 72/108 adaptive safe zone and clamp-extends its
     * outermost edge pixels into the 18/108 adaptive bleed margin so launchers never chop off 17% of
     * what the user framed or add a white border.
     */
    private fun toAdaptiveCanvasBitmap(cropped: Bitmap): Bitmap {
        val total = ICON_SIZE_PX
        val safe = (total * (72f / 108f))
        val inset = (total - safe) / 2f
        val adaptive = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888)
        val shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = safe / cropped.width.toFloat()
        val matrix =
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(inset, inset)
            }
        shader.setLocalMatrix(matrix)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
        Canvas(adaptive).drawRect(0f, 0f, total.toFloat(), total.toFloat(), paint)
        return adaptive
    }

    private fun copyUriToFile(
        context: Context,
        uri: Uri,
        dest: File,
    ) {
        val resolver = context.contentResolver
        val stream = resolver.openInputStream(uri)
        if (stream != null) {
            stream.use { input -> FileOutputStream(dest).use { output -> input.copyTo(output) } }
            return
        }
        val pfd = resolver.openFileDescriptor(uri, "r") ?: error("Unable to open image URI")
        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
        }
    }

    private fun decodeSoftwareBitmap(file: File): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded =
                runCatching {
                    val source = ImageDecoder.createSource(file)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val w = info.size.width
                        val h = info.size.height
                        val maxSide = max(w, h)
                        if (maxSide > MAX_SOURCE_SIDE_PX) {
                            val ratio = MAX_SOURCE_SIDE_PX.toFloat() / maxSide.toFloat()
                            decoder.setTargetSize(
                                (w * ratio).roundToInt().coerceAtLeast(1),
                                (h * ratio).roundToInt().coerceAtLeast(1),
                            )
                        }
                    }
                }.getOrNull()
            if (decoded != null) return decoded
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image dimensions" }

        var sampleSize = 1
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        while (maxSide / sampleSize > MAX_SOURCE_SIDE_PX) {
            sampleSize *= 2
        }

        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: error("Unable to decode image")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: error("Unable to copy hardware bitmap")
            bitmap.recycle()
            return copy
        }
        return bitmap
    }
}
