package com.foobnix.work;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.foobnix.android.utils.JsonDB;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.io.SearchCore;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.ui2.AppDB;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class SafLibraryScanTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private Uri folder(String prefix) {
        return DocumentsContract.buildTreeDocumentUri(context.getPackageName() + ".test.loadingfolders",
                prefix + UUID.randomUUID());
    }

    @Test public void scanIncludesTheBookThatArrivesWithTheCompletedListing() throws Exception {
        AppProfile.init(context);
        List<FileMeta> books = new ArrayList<>();
        SearchCore.searchSaf(books, context, folder("loading-").toString(),
                Arrays.asList(".epub", ".pdf"), () -> false);
        List<String> names = new ArrayList<>();
        for (FileMeta book : books) names.add(book.getTitle());
        assertEquals(Arrays.asList("First.epub", "Second.pdf"), names);
    }

    @Test public void failedListingPreservesTheExistingLibrary() throws Exception {
        AppProfile.init(context);
        AppDB db = AppDB.get();
        SQLiteDatabase original = (SQLiteDatabase) db.getDao().getDatabase().getRawDatabase();
        String originalName = new File(original.getPath()).getName();
        String testDb = "test-listing-" + UUID.randomUUID();
        String originalFolders = BookCSS.get().searchPathsJson;
        Uri folder = folder("offline-");
        String path = DocumentsContract.buildDocumentUriUsingTree(folder, "existing").toString();
        try {
            db.open(context, testDb);
            FileMeta existing = new FileMeta(path);
            existing.setTitle("A book already in the library");
            existing.setIsSearchBook(true);
            db.saveAll(Collections.singletonList(existing));
            db.getDao().detachAll();
            assertNotNull(db.load(path));
            BookCSS.get().searchPathsJson = JsonDB.set(Collections.singletonList(folder.toString()));

            WorkManager manager = WorkManager.getInstance(context);
            OneTimeWorkRequest scan = new OneTimeWorkRequest.Builder(SearchAllBooksWorker.class).build();
            manager.enqueue(scan).getResult().get(10, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            WorkInfo state;
            do {
                state = manager.getWorkInfoById(scan.getId()).get(10, TimeUnit.SECONDS);
                assertTrue("Library scan did not finish", System.nanoTime() < deadline);
                if (!state.getState().isFinished()) Thread.sleep(25);
            } while (!state.getState().isFinished());

            db.getDao().detachAll();
            FileMeta retained = db.load(path);
            assertNotNull("Incomplete listing removed the library entry", retained);
            assertEquals(existing.getTitle(), retained.getTitle());
            assertEquals(Boolean.TRUE, retained.getIsSearchBook());
            // The other folders are still scanned: the offline one only keeps its books
            assertEquals(WorkInfo.State.SUCCEEDED, state.getState());
        } finally {
            BookCSS.get().searchPathsJson = originalFolders;
            db.open(context, originalName);
            context.deleteDatabase(testDb);
        }
    }
}
