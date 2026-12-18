package com.relayx.app.wallpaper

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val clay = Paper.Tint(PaperPreset.CLAY)
    private val blue = Paper.Tint(PaperPreset.HARBOR)
    private val none = Paper.Tint(PaperPreset.NONE)
    private val id1 = "aaaaaaaa-0000-0000-0000-000000000001"
    private val id2 = "aaaaaaaa-0000-0000-0000-000000000002"
    private fun account(id: String = id1): File = File(File(temp.root, "telegram-accounts"), id)
    private fun files(id: String = id1): WallpaperFiles {
        account(id).mkdirs()
        return WallpaperFiles.forAccount(temp.root, id)
    }

    @Test fun defaultThenPerChatThenExplicitOffThenRestore() {
        val f = files()
        assertEquals(none, f.effective(-100))
        f.set(null, clay)
        assertEquals(clay, f.effective(-100))
        f.set(-100, blue)
        assertEquals(blue, f.effective(-100))
        assertEquals(clay, f.effective(-101))
        f.set(-100, none)
        assertEquals(none, f.effective(-100))
        f.set(-100, null)
        assertEquals(clay, f.effective(-100))
        f.set(null, null)
        assertEquals(none, f.effective(-100))
    }
    @Test fun sameChatIdsNeverCrossAccountsAndReopenPersists() {
        files(id1).set(7, blue); files(id2).set(7, clay)
        assertEquals(blue, files(id1).effective(7))
        assertEquals(clay, files(id2).effective(7))
        files(id1).set(7, null)
        assertEquals(clay, files(id2).effective(7))
    }
    @Test fun changingToPresetRemovesPersistedImage() {
        val f = files()
        val bytes = byteArrayOf(7,4,1,2)
        f.set(1, Paper.Photo(bytes))
        assertArrayEquals(bytes, (f.effective(1) as Paper.Photo).jpeg)
        f.set(1, blue)
        assertEquals(1L, File(account(), "wallpapers/chat_1.wall").length())
        assertEquals(blue, f.effective(1))
    }
    @Test fun invalidAccountIdOrChatIdRejected() {
        for (bad in listOf("../outside", "", "a-b-c-d-e", id1.uppercase())) {
            assertThrows(IllegalArgumentException::class.java) { WallpaperFiles.forAccount(temp.root, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { files().set(0, clay) }
    }
    @Test fun interruptedOrOversizedReplacementKeepsPreviousRecord() {
        val f = files()
        f.set(9, clay)
        assertThrows(IllegalArgumentException::class.java) { f.set(9, Paper.Photo(ByteArray(WallpaperFiles.PHOTO_LIMIT + 1))) }
        assertEquals(clay, f.effective(9))
        assertEquals(listOf("chat_9.wall"), File(account(), "wallpapers").list()!!.toList())
    }
    @Test fun corruptOverrideFallsBackToGlobal() {
        val f = files()
        f.set(null, clay); f.set(-77, blue)
        File(account(), "wallpapers/chat_-77.wall").writeBytes(byteArrayOf(-1))
        assertEquals(clay, f.effective(-77))
        File(account(), "wallpapers/chat_-77.wall").writeBytes(byteArrayOf(32))
        assertEquals(clay, f.effective(-77))
    }
    @Test fun fileCountIsBoundedAndRestoreFreesSlot() {
        val f = files()
        (1L..WallpaperFiles.MAX_CHATS.toLong()).forEach { f.set(it, blue) }
        assertThrows(IllegalStateException::class.java) { f.set(58, blue) }
        f.set(1, clay); f.set(null, clay)
        f.set(2, null); f.set(58, blue)
        assertEquals(blue, f.effective(58))
    }
    @Test fun latePickerCannotRecreateLoggedOutAccount() {
        val f = files()
        f.set(1, clay)
        assertTrue(account().deleteRecursively())
        assertThrows(IllegalStateException::class.java) { f.set(1, blue) }
        assertThrows(IllegalStateException::class.java) { f.withSource { } }
        assertFalse(account().exists())
    }
    @Test fun rawSourceNeverExistsByNameWhileItsBytesAreInUse() {
        val f = files()
        f.withSource { scratch ->
            scratch.writeByte(42)
            assertTrue(File(account(), "wallpapers").list()!!.isEmpty())
            scratch.seek(0)
            assertEquals(42, scratch.read())
        }
        assertTrue(File(account(), "wallpapers").list()!!.isEmpty())
    }
    @Test fun streamBoundAppliedBeforeOverflowBytesWritten() {
        val output = ByteArrayOutputStream()
        assertEquals(3, WallpaperFiles.copyBounded(ByteArrayInputStream(byteArrayOf(1,2,3)), output, 3))
        assertThrows(IllegalArgumentException::class.java) { WallpaperFiles.copyBounded(ByteArrayInputStream(ByteArray(4)), output, 3) }
        assertEquals(3, output.size())
        assertThrows(IllegalArgumentException::class.java) { WallpaperFiles.copyBounded(ByteArrayInputStream(byteArrayOf()), output, 3) }
    }
    @Test fun decoderSamplingCapsLargeImagesWithoutOverflow() {
        assertEquals(1, WallpaperFiles.sample(1024, 700))
        assertEquals(2, WallpaperFiles.sample(1025, 256))
        assertEquals(8, WallpaperFiles.sample(700, 8192))
        for ((w,h) in listOf(Int.MAX_VALUE to 2, -1 to 1, 20_000 to 15_000, 25 to 0)) {
            assertThrows(IllegalArgumentException::class.java) { WallpaperFiles.sample(w,h) }
        }
    }
}
