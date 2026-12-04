package com.foobnix.work;

import android.content.Context;
import android.net.Uri;
import android.database.sqlite.SQLiteDatabase;
import android.provider.DocumentsContract;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import com.foobnix.android.utils.JsonDB;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.ui2.AppDB;
import java.io.File;
import java.io.InputStream;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class ProviderBookIdentityTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final AppDB db = AppDB.get();
    private String originalDb, testDb, originalFolders;
    private Uri parent, child;

    @Before public void setUp() {
        AppProfile.init(context);
        SQLiteDatabase original = (SQLiteDatabase) db.getDao().getDatabase().getRawDatabase();
        originalDb = new File(original.getPath()).getName();
        testDb = "provider-identity-" + UUID.randomUUID();
        db.open(context, testDb);
        originalFolders = BookCSS.get().searchPathsJson;
        String authority = context.getPackageName() + ".test.loadingfolders";
        parent = DocumentsContract.buildTreeDocumentUri(authority, "library");
        child = DocumentsContract.buildTreeDocumentUri(authority, "shelf");
    }

    @After public void tearDown() {
        BookCSS.get().searchPathsJson = originalFolders;
        db.open(context, originalDb);
        context.deleteDatabase(testDb);
    }

    private String document(Uri tree, String id) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
    }

    @Test public void overlappingFoldersListEachBookOnceThroughAReadableGrant() throws Exception {
        scan(parent, child);
        assertEquals(2, providerRows());
        assertSameStoredBook(parent, child);
        FileMeta stale = new FileMeta(document(parent, "first"));
        scan(child);
        assertEquals(2, providerRows());
        FileMeta kept = assertSameStoredBook(parent, child);
        assertEquals(document(child, "first"), kept.getPath());
        String title = kept.getTitle();
        stale.setIsStar(true);
        db.save(stale);
        assertEquals(2, providerRows());
        assertEquals(Boolean.TRUE, db.load(kept.getPath()).getIsStar());
        assertEquals(title, db.load(kept.getPath()).getTitle());
        try (InputStream in = context.getContentResolver().openInputStream(Uri.parse(kept.getPath()))) {
            assertNotNull(in);
            assertEquals('f', in.read());
        }
    }

    @Test public void openingAliasesUsesOneRowButDifferentIdsAndProvidersStayDistinct() {
        FileMeta first = db.getOrCreate(document(parent, "id/42"));
        assertEquals(first.getPath(), db.getOrCreate(document(child, "id/42")).getPath());
        assertNotEquals(first.getPath(), db.getOrCreate(document(child, "ID/42")).getPath());
        Uri other = DocumentsContract.buildTreeDocumentUri("another.provider", "library");
        assertNotEquals(first.getPath(), db.getOrCreate(document(other, "id/42")).getPath());
        assertEquals(3, db.getCount());
    }

    @Test public void mergingLegacyRowsKeepsTagsFavoriteAndMostRecentPosition() {
        String a = document(parent, "first"), b = document(child, "first");
        FileMeta older = new FileMeta(a);
        older.setIsStar(true);
        older.setIsStarTime(80L);
        older.setTag("fiction,");
        older.setIsRecentTime(100L);
        older.setIsRecentProgress(0.8f);
        FileMeta newer = new FileMeta(b);
        newer.setTag("travel,");
        newer.setIsRecent(true);
        newer.setIsRecentTime(200L);
        newer.setIsRecentProgress(0.2f);
        String third = document(DocumentsContract.buildTreeDocumentUri(parent.getAuthority(), "other"), "first");
        FileMeta lastOpened = new FileMeta(third);
        lastOpened.setIsRecentTime(300L);
        db.getDao().insertInTx(older, newer, lastOpened);
        db.mergeProviderPaths(Arrays.asList(a, third, b), a);
        db.getDao().detachAll();
        FileMeta kept = db.load(a);
        assertEquals(1, db.getCount());
        assertEquals(Boolean.TRUE, kept.getIsStar());
        assertEquals(80L, kept.getIsStarTime().longValue());
        assertEquals(Boolean.TRUE, kept.getIsRecent());
        assertEquals(300L, kept.getIsRecentTime().longValue());
        assertEquals(0.2f, kept.getIsRecentProgress(), 0.0001f);
        assertEquals("fiction,travel,", kept.getTag());
    }

    private long providerRows() {
        String prefix = "content://" + parent.getAuthority() + "/";
        return db.getAll().stream().filter(row -> row.getPath().startsWith(prefix)).count();
    }

    private FileMeta assertSameStoredBook(Uri a, Uri b) {
        FileMeta first = db.load(document(a, "first")), second = db.load(document(b, "first"));
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(first.getPath(), second.getPath());
        return first;
    }

    private void scan(Uri... folders) throws Exception {
        List<String> paths = new ArrayList<>();
        for (Uri folder : folders) paths.add(folder.toString());
        BookCSS.get().searchPathsJson = JsonDB.set(paths);
        WorkManager manager = WorkManager.getInstance(context);
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SearchAllBooksWorker.class).build();
        manager.enqueue(request).getResult().get(10, TimeUnit.SECONDS);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        WorkInfo state;
        do {
            state = manager.getWorkInfoById(request.getId()).get(5, TimeUnit.SECONDS);
            assertTrue("Library scan timed out", System.nanoTime() < deadline);
            if (!state.getState().isFinished()) Thread.sleep(25);
        } while (!state.getState().isFinished());
        assertEquals(WorkInfo.State.SUCCEEDED, state.getState());
    }
}
