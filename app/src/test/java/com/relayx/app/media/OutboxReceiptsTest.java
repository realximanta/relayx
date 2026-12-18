package com.relayx.app.media;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.UUID;
import static org.junit.Assert.*;

public class OutboxReceiptsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    @Test public void matchingDeliveryOnlyMarksItsAccountChatAndTemporaryMessage() throws Exception {
        File out = tmp.newFolder("out"); OutboxReceipts receipts = new OutboxReceipts(out);
        File dir = new File(out,UUID.randomUUID().toString()); assertTrue(dir.mkdir());
        File one = new File(dir,"clip"); assertTrue(one.createNewFile()); receipts.queued(one,42L,-22L);
        receipts.delivered(7,-22); receipts.delivered(42,-23);
        receipts.prune(0,System.currentTimeMillis()); assertTrue(one.exists());
        receipts.delivered(42,-22); receipts.prune(0,System.currentTimeMillis()); assertFalse(one.exists());
    }
    @Test public void untouchedSourceNotEvictedEvenUnderPressure() throws Exception {
        File out=tmp.newFolder("out"); OutboxReceipts receipts=new OutboxReceipts(out);
        File dir=new File(out,UUID.randomUUID().toString()); assertTrue(dir.mkdir());
        File src=new File(dir,"attachment"); assertTrue(src.createNewFile());
        receipts.prune(0,System.currentTimeMillis()); assertTrue(src.exists());
    }
    @Test public void ageClearsOnlyAcknowledgedPrivateSource() throws Exception {
        File out=tmp.newFolder("out"); OutboxReceipts receipts=new OutboxReceipts(out);
        File dir=new File(out,UUID.randomUUID().toString()); assertTrue(dir.mkdir()); File src=new File(dir,"abc");
        assertTrue(src.createNewFile()); receipts.queued(src,10,20); receipts.delivered(10,20);
        receipts.prune(Long.MAX_VALUE,System.currentTimeMillis()); assertTrue(src.isFile());
        receipts.prune(Long.MAX_VALUE,System.currentTimeMillis()+2L*24*3600*1000); assertFalse(src.exists());
    }
}
