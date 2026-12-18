package com.relayx.app.wallpaper

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.channels.Channels
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Store only a small re-encoded first frame with no source URI, filename or EXIF metadata. */
internal object WallpaperImage {
    private val imports = Mutex()
    suspend fun import(resolver: ContentResolver, uri: Uri, files: WallpaperFiles, chat: Long?) = imports.withLock {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
        files.withSource { tmp ->
            resolver.openInputStream(uri)?.use { input ->
                WallpaperFiles.copyBounded(input, Channels.newOutputStream(tmp.channel), WallpaperFiles.SOURCE_LIMIT)
            } ?: throw IOException("Image is not available.")
            val jpeg = normalize(tmp)
            files.set(chat, Paper.Photo(jpeg))
        }
    }

    internal fun normalize(source: RandomAccessFile): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source.seek(0)
        BitmapFactory.decodeFileDescriptor(source.fd, null, bounds)
        require(bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp"))
        val params = BitmapFactory.Options().apply {
            inSampleSize = WallpaperFiles.sample(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        source.seek(0)
        val bitmap = BitmapFactory.decodeFileDescriptor(source.fd, null, params) ?: throw IOException("Image cannot be decoded.")
        try {
            require(maxOf(bitmap.width, bitmap.height) <= WallpaperFiles.MAX_EDGE)
            val orientation = try {
                source.seek(0)
                ExifInterface(source.fd).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: IOException) { ExifInterface.ORIENTATION_NORMAL }
            val matrix = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
            val rotated = if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            try {
                for (quality in intArrayOf(84, 65, 42)) {
                    val bytes = ByteArrayOutputStream()
                    check(rotated.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                    if (bytes.size() in 1..WallpaperFiles.PHOTO_LIMIT) return bytes.toByteArray()
                }
                throw IOException("Could not fit the wallpaper.")
            } finally { if (rotated !== bitmap) rotated.recycle() }
        } finally { bitmap.recycle() }
    }

    /** Verify the local record before allocating, including after a corrupted on-disk record. */
    fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.size !in 1..WallpaperFiles.PHOTO_LIMIT) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 1..WallpaperFiles.MAX_EDGE ||
            bounds.outHeight !in 1..WallpaperFiles.MAX_EDGE) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
