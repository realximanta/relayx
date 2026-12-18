package com.relayx.app.media;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class DraftReservationsTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static File source(File folder) throws IOException {
        File f = new File(folder,"example");
        Files.write(f.toPath(),new byte[3]);
        return f;
    }
    @Test public void processRestartCleansOnlyAbandonedDrafts() throws Exception {
        File account=temp.newFolder();
        DraftReservations r=new DraftReservations();
        File draft=source(r.allocate(account,16,128));
        File sent=source(r.allocate(account,16,128)); r.handOff(account,sent);
        File downloaded=new File(account,"media"); assertTrue(downloaded.mkdir());
        File original=source(downloaded);
        r.recover(account); assertTrue(draft.exists());
        new DraftReservations().recover(account);
        assertFalse(draft.exists()); assertTrue(sent.exists()); assertTrue(original.exists());
    }
    @Test public void cannotDiscardPendingRetryOrAnotherAccount() throws Exception {
        File a=temp.newFolder(),b=temp.newFolder();
        DraftReservations r = new DraftReservations();
        File file=source(r.allocate(a,16,128));
        assertThrows(IOException.class,()->r.discard(b,file)); assertTrue(file.exists());
        assertThrows(IOException.class,()->r.handOff(b,file)); assertTrue(file.exists());
        r.handOff(a,file); r.discard(a,file); assertTrue(file.exists());
        assertTrue(r.reclaimRejected(a,file)); r.discard(a,file); assertFalse(file.exists());
    }
    @Test public void cancelledDraftFreesReservation() throws Exception {
        File a=temp.newFolder(); DraftReservations r=new DraftReservations();
        File file=source(r.allocate(a,16,16));
        assertThrows(IOException.class,()->r.allocate(a,16,16));
        r.discard(a,file); assertFalse(file.exists()); assertTrue(r.allocate(a,16,16).isDirectory());
    }
    @Test public void emptyOrInflightDraftAlsoReservesWholeCopy() throws Exception {
        File a=temp.newFolder(); DraftReservations r=new DraftReservations();
        ExecutorService pool=Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> jobs=new ArrayList<>();
            for(int i=0;i<12;i++) jobs.add(()->{
                try{return r.allocate(a,16,64).isDirectory();}catch(IOException e){return false;}
            });
            int success=0;
            for(Future<Boolean> f:pool.invokeAll(jobs)) if(f.get()) success++;
            assertEquals(4,success);
        } finally { pool.shutdownNow(); }
    }
    @Test public void queuedSourceCountsItsActualBytesAndNeverConsumesOtherAccountBudget() throws Exception {
        File a=temp.newFolder(),b=temp.newFolder(); DraftReservations r=new DraftReservations();
        File queued=source(r.allocate(a,16,16)); r.handOff(a,queued);
        assertThrows(IOException.class,()->r.allocate(a,16,18));
        assertTrue(r.allocate(a,16,19).isDirectory()); assertTrue(r.allocate(b,16,16).isDirectory());
    }
    @Test public void localPreviewAcceptsPayloadButNeverReceiptOrDraftMarker() throws Exception {
        DraftReservations r=new DraftReservations(); File a=temp.newFolder();
        File payload=source(r.allocate(a,16,128));
        assertTrue(MediaBounds.readable(a,payload));
        File markers=new File(a,"outbox/.receipts");
        File[] entries=markers.listFiles(); assertNotNull(entries); assertEquals(1,entries.length);
        assertFalse(MediaBounds.readable(a,entries[0]));
    }
    @Test public void noDirectoryIsRecreatedAfterLogout() throws Exception {
        File a=temp.newFolder();
        assertTrue(a.delete()); DraftReservations r=new DraftReservations();
        assertThrows(IOException.class,()->r.allocate(a,16,128)); assertFalse(a.exists());
    }
}
