package com.relayx.app.media;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class MediaBoundsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void exactSizeCopiesLosslesslyWithProgress() throws Exception {
        byte[] data = new byte[32769]; data[32768] = 42;
        ByteArrayOutputStream out = new ByteArrayOutputStream(); long[] last = {0};
        assertEquals(data.length, MediaBounds.copy(new ByteArrayInputStream(data), out, data.length, n -> {assertTrue(n > last[0]); last[0]=n;}));
        assertArrayEquals(data, out.toByteArray()); assertEquals(data.length,last[0]);
    }
    @Test public void oversizeNeverWritesTheExcess() {
        byte[] data = new byte[32769]; ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> MediaBounds.copy(new ByteArrayInputStream(data),out,32768,n->{}));
        assertEquals(32768, out.size());
    }
    @Test public void cancellationAndEmptyInputStopCopy() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> MediaBounds.copy(new ByteArrayInputStream(new byte[0]),out,1,n->{}));
        assertThrows(IOException.class, () -> MediaBounds.copy(new ByteArrayInputStream(new byte[2]),out,2,n->{ throw new InterruptedIOException(); }));
        assertEquals(0,out.size());
    }
    @Test public void pathsCannotEscapeOrReadDatabaseOrOtherAccount() throws Exception {
        File root = tmp.newFolder("first"); File media = new File(root,"media"); assertTrue(media.mkdir());
        File valid = new File(media,"clip"); assertTrue(valid.createNewFile());
        File database = new File(root,"db"); assertTrue(database.createNewFile());
        File other = tmp.newFile("second"); assertTrue(MediaBounds.readable(root,valid));
        assertFalse(MediaBounds.readable(root,new File(media,"../db"))); assertFalse(MediaBounds.readable(root,other));
        assertFalse(MediaBounds.readable(root,new File(root,"media-lookalike")));
        File symlink = new File(media,"alias"); Files.createSymbolicLink(symlink.toPath(),other.toPath());
        assertFalse(MediaBounds.readable(root,symlink));
    }
    @Test public void namesLoseControlCharactersAndPathSeparators() {
        assertEquals("attachment",MediaBounds.displayName("..")); assertEquals("a_b_c_d_",MediaBounds.displayName("a/b\\c\nd\u202E"));
        assertTrue(MediaBounds.displayName(new String(new char[110]).replace('\0','a')).length()<=100);
    }
    @Test public void directoryMustBeCanonicalAccountUuid() {
        String valid = "e2d8fb70-89ce-41aa-881a-651216e805dc";
        assertEquals(valid, MediaBounds.account(valid));
        assertThrows(IllegalArgumentException.class, ()-> MediaBounds.account("../x"));
        assertThrows(IllegalArgumentException.class, ()-> MediaBounds.account("1-1-1-1-1"));
    }
    @Test public void thumbnailDecodeIsCappedByLongestEdge() {
        assertEquals(1,MediaBounds.sample(1600,900)); assertEquals(8,MediaBounds.sample(10000,2));
        assertTrue(Integer.MAX_VALUE/MediaBounds.sample(Integer.MAX_VALUE,5)<=MediaBounds.MAX_EDGE);
    }
}
