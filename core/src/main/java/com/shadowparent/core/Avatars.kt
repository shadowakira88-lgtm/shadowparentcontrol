package com.shadowparent.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Profile photos: picked from the gallery, cropped square, shrunk to 320 px and stored as a small JPEG. */
object Avatars {
    private const val SIZE = 320
    private val mem = LruCache<String, Bitmap>(24)

    /** Gallery picture -> base64 JPEG (about 20-40 KB). */
    suspend fun encode(ctx: Context, uri: Uri): String = withContext(Dispatchers.Default) {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val minSide = minOf(bounds.outWidth, bounds.outHeight)
        if (minSide <= 0) throw IllegalStateException("bad_image")
        var sample = 1
        while (minSide / (sample * 2) >= 2 * SIZE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("bad_image")

        val orientation = try {
            cr.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        val rotated = if (m.isIdentity) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)

        val side = minOf(rotated.width, rotated.height)
        val left = (rotated.width - side) / 2
        val top = (rotated.height - side) / 2
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(rotated, Rect(left, top, left + side, top + side), Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))

        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 82, bos)
        Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    /** Photo for this child (memory, then disk, then server). Null when the child has no photo. */
    suspend fun load(ctx: Context, c: Child): Bitmap? {
        if (c.avatarVer <= 0) return null
        val key = "${c.id}_${c.avatarVer}"
        mem.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "avatars").apply { mkdirs() }
            val f = File(dir, "$key.jpg")
            var bytes: ByteArray? = if (f.exists()) f.readBytes() else null
            if (bytes == null) {
                val b64 = Repo.fetchAvatar(c) ?: return@withContext null
                bytes = Base64.decode(b64, Base64.DEFAULT)
                dir.listFiles { x -> x.name.startsWith(c.id + "_") }?.forEach { it.delete() }
                f.writeBytes(bytes)
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp != null) mem.put(key, bmp)
            bmp
        }
    }
}
