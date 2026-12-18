package com.relayx.app.wallpaper

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperImageTest {
    @Test fun rotatesSamplesAndRemovesPrivateExif() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File.createTempFile("sample-paper", ".jpg", ctx.cacheDir)
        val output = File.createTempFile("clean-paper", ".jpg", ctx.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(2048, 512, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.GREEN)
                f.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            } finally { bmp.recycle() }
            ExifInterface(f.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_ARTIST, "Synthetic private marker")
                saveAttributes()
            }
            val bytes = RandomAccessFile(f, "r").use(WallpaperImage::normalize)
            assertTrue(bytes.size in 1..WallpaperFiles.PHOTO_LIMIT)
            output.writeBytes(bytes)
            assertNull(ExifInterface(output.path).getAttribute(ExifInterface.TAG_ARTIST))
            val normalized = requireNotNull(WallpaperImage.decode(bytes))
            try { assertEquals(256, normalized.width); assertEquals(1024, normalized.height) } finally { normalized.recycle() }
        } finally { f.delete(); output.delete() }
    }
    @Test fun malformedOrOversizedBytesCannotLoadAsWallpaper() {
        assertNull(WallpaperImage.decode(byteArrayOf(1,2,3)))
        assertNull(WallpaperImage.decode(ByteArray(WallpaperFiles.PHOTO_LIMIT+1)))
    }
}
