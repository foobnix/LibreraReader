package com.foobnix.ui2.adapter;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.MainTabs2;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** ANR in DefaultListeners.deleteFile, 10.2.51: a book deleted while a scan saves its books. */
public class DeleteBookDeviceTest {

    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    @Test
    public void aBookIsDeletedWithoutWaitingForABusyDatabase() throws Exception {
        AppProfile.init(instrumentation.getTargetContext());
        Activity activity = instrumentation.startActivitySync(new Intent(instrumentation.getTargetContext(), MainTabs2.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "delete-me.epub");
        new FileOutputStream(file).close();
        AppDB db = AppDB.get();
        FileMeta book = db.getOrCreate(file.getPath());
        FileMetaAdapter adapter = new FileMetaAdapter();
        adapter.getItemsList().add(book);

        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread scan = new Thread(() -> db.getDao().getSession().runInTx(() -> {
            db.getDao().insertOrReplace(new FileMeta("/books/scanned.epub"));
            held.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        scan.start();
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            long[] took = new long[1];
            instrumentation.runOnMainSync(() -> {
                long start = SystemClock.uptimeMillis();
                DefaultListeners.deleteFile(activity, adapter, book);
                took[0] = SystemClock.uptimeMillis() - start;
            });
            assertTrue("took " + took[0], took[0] < 500);
            SystemClock.sleep(300);
            assertFalse("the list is told only once the row is gone", adapter.getItemsList().isEmpty());

            release.countDown();
            scan.join(5000);
            for (int i = 0; i < 100 && !adapter.getItemsList().isEmpty(); i++) {
                SystemClock.sleep(50);
            }
            assertTrue(adapter.getItemsList().isEmpty());
            assertFalse(file.exists());
            db.getDao().detachAll();
            assertNull(db.load(file.getPath()));
        } finally {
            release.countDown();
            db.deleteBy("/books/scanned.epub");
            db.deleteBy(file.getPath());
            file.delete();
            activity.finish();
        }
    }
}
