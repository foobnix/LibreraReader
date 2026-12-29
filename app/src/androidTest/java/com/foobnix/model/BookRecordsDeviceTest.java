package com.foobnix.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.dao2.FileMeta;
import com.foobnix.pdf.info.AnnotationsData;
import com.foobnix.pdf.info.BookmarksData;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.Playlists;
import com.foobnix.ui2.AppDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.librera.JSONArray;
import org.librera.LinkedJSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What the profile's files say of books: a wrong entry hides no other, and a moved book keeps it all. */
public class BookRecordsDeviceTest {

    private static final String PLAYLIST = "book-records-test";
    private static final String TAG = "BookRecordsTest";

    private final Map<File, String> before = new HashMap<>();
    private File dir;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        dir = new File(c.getExternalFilesDir(null), "book-records-test");
        for (File f : new File[]{AppProfile.syncFavorite, AppProfile.syncRecent, AppProfile.syncExclude, AppProfile.syncBookmarks,
                AppProfile.syncAnnotations, AppProfile.syncTags2}) {
            before.put(f, f.exists() ? IO.readString(f) : null);
        }
    }

    @After
    public void tearDown() {
        for (Map.Entry<File, String> e : before.entrySet()) {
            if (e.getValue() == null) {
                e.getKey().delete();
            } else {
                IO.writeString(e.getKey(), e.getValue());
            }
        }
        Playlists.deletePlaylist(PLAYLIST);
        for (String name : new String[]{"from/book.txt", "to/book.txt"}) {
            AppDB.get().deleteBy(new File(dir, name).getPath());
        }
        ExtUtils.deleteRecursive(dir);
    }

    private static List<String> favorites() {
        final List<String> res = new ArrayList<>();
        for (SimpleMeta m : AppData.getSimpleMeta(AppProfile.syncFavorite)) {
            res.add(ExtUtils.getFileName(m.getPath()));
        }
        Collections.sort(res);
        return res;
    }

    @Test
    public void aWrongEntryHidesNoOther() {
        final JSONArray books = new JSONArray();
        final LinkedJSONObject marks = new LinkedJSONObject();
        for (int i = 1; i <= 3; i++) {
            books.put(new LinkedJSONObject().put("path", "/books/" + i + ".epub").put("time", i));
            marks.put("100" + i, new LinkedJSONObject().put("path", "/books/records.epub").put("text", "mark " + i).put("p", 0.1 * i).put("t", 1000 + i));
            if (i == 1) {
                books.put("not a book");
                marks.put("1", "not a book");
            }
        }
        IO.writeObjSync(AppProfile.syncFavorite, books);
        IO.writeObjSync(AppProfile.syncBookmarks, marks);
        IO.writeObjSync(AppProfile.syncAnnotations, marks);

        assertEquals(Arrays.asList("1.epub", "2.epub", "3.epub"), favorites());
        AppData.get().addFavorite(new SimpleMeta("/books/4.epub", 4));
        assertEquals(Arrays.asList("1.epub", "2.epub", "3.epub", "4.epub"), favorites());

        assertEquals(3, BookmarksData.get().getBookmarksByBook("/books/records.epub").size());
        assertEquals(3, BookmarksData.get().getAll().stream().filter(b -> b.path.endsWith("records.epub")).count());
        assertEquals(3, AnnotationsData.get().byBook("/books/records.epub").size());
        assertEquals(3, AnnotationsData.get().all().stream().filter(b -> b.path.endsWith("records.epub")).count());
    }

    @Test
    public void aMovedBookKeepsItsStarTagsAndPlaylists() {
        final File from = new File(dir, "from/book.txt");
        final File to = new File(dir, "to/book.txt");
        IO.writeString(from, "text");
        AppDB.get().deleteBy(from.getPath());
        com.foobnix.ui2.FileMetaCore.createMetaIfNeed(from.getPath(), true);
        AppData.get().addFavorite(new SimpleMeta(from.getPath(), 5));
        AppData.get().addFavorite(new SimpleMeta("/books/other.epub", 6));
        Tags2.createTag(TAG);
        Tags2.setTags(from, Collections.singletonList(TAG));
        Tags2.updateTagsDB();
        Playlists.createPlayList(PLAYLIST);
        Playlists.addMetaToPlaylist(PLAYLIST, new File("/books/first.mp3"));
        Playlists.addMetaToPlaylist(PLAYLIST, from);

        to.getParentFile().mkdirs();
        assertTrue(from.renameTo(to));
        AppData.get().moveBook(from.getPath(), to.getPath());

        final List<String> stars = new ArrayList<>();
        for (SimpleMeta m : AppData.getSimpleMeta(AppProfile.syncFavorite)) {
            stars.add(m.getPath());
        }
        assertTrue(stars.toString(), stars.contains(to.getPath()));
        assertTrue(stars.toString(), stars.contains("/books/other.epub"));
        assertFalse(stars.toString(), stars.contains(from.getPath()));
        assertEquals(Collections.singletonList(TAG), Tags2.getAllTagsByFile(to));
        assertTrue(Tags2.getAllTagsByFile(from).isEmpty());
        assertEquals(Arrays.asList("/books/first.mp3", to.getPath()), Playlists.getPlaylistItems(PLAYLIST));
        AppDB.get().getDao().detachAll();
        final FileMeta meta = AppDB.get().load(to.getPath());
        assertEquals(TAG + ",", meta.getTag());
        assertTrue(meta.getIsSearchBook());
        assertEquals(null, AppDB.get().load(from.getPath()));
    }
}
