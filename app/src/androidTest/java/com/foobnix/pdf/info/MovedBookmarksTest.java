package com.foobnix.pdf.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppAnnotation;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;
import com.foobnix.ui2.AppDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A bookmark of a book moved to another folder leads to the Library book of the same name. */
public class MovedBookmarksTest {

    // "_" is a wildcard of a LIKE query: a name with one must not match another name
    private static final String NAME = "moved_bookmark's test.txt";

    private Context c;
    private File root, old;
    private boolean onlyAvailable;
    private final List<String> rows = new ArrayList<>();

    @Before
    public void setUp() {
        c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        root = new File(c.getExternalFilesDir(null), "moved-bookmarks-test");
        ExtUtils.deleteRecursive(root);
        old = new File(root, "old/" + NAME);
        clean();
        onlyAvailable = AppState.get().isShowOnlyAvailabeBooks;
        AppState.get().isShowOnlyAvailabeBooks = true;
        BookmarksData.get().add(new AppBookmark(old.getPath(), "a bookmark", 0.5f));
        final AppAnnotation mark = new AppAnnotation(old.getPath());
        mark.text = "a highlight";
        AnnotationsData.get().add(mark);
    }

    @After
    public void tearDown() {
        AppState.get().isShowOnlyAvailabeBooks = onlyAvailable;
        clean();
        AppDB.get().deleteByPaths(rows);
        ExtUtils.deleteRecursive(root);
    }

    private void clean() {
        for (AppBookmark b : BookmarksData.get().getBookmarksByBook(old)) {
            BookmarksData.get().remove(b);
        }
        AnnotationsData.get().removeAll(old.getPath());
    }

    private String book(String path, boolean onDisk, boolean inLibrary) {
        final File file = new File(root, path);
        if (onDisk) {
            file.getParentFile().mkdirs();
            assertTrue(IO.writeString(file, "text"));
        }
        final FileMeta meta = new FileMeta(file.getPath());
        meta.setIsSearchBook(inLibrary);
        AppDB.get().getDao().insertOrReplace(meta);
        rows.add(file.getPath());
        return file.getPath();
    }

    /** The bookmark and the highlight, as the bookmarks screen gets them. */
    private List<AppBookmark> shown() {
        final List<AppBookmark> result = new ArrayList<>();
        for (AppBookmark b : BookmarksData.get().getAllWithMarks(c)) {
            if (NAME.equals(ExtUtils.getFileName(b.getPath()))) {
                result.add(b);
            }
        }
        return result;
    }

    @Test
    public void aMovedBookIsFound() {
        final String moved = book("new/" + NAME, true, true);
        book("new/" + NAME.replace('_', 'x'), true, true);
        book("gone/" + NAME, false, true);
        book("recent/" + NAME, true, false);
        final List<AppBookmark> shown = shown();
        assertEquals(2, shown.size());
        for (AppBookmark b : shown) {
            assertEquals(moved, b.getPath());
            assertEquals(1, b.movedTo.size());
        }
        // Shown at its new place it is still the saved bookmark, and can be removed
        for (AppBookmark b : shown) {
            BookmarksData.get().remove(b);
        }
        assertEquals(0, shown().size());
    }

    @Test
    public void severalBooksAreAllOffered() {
        final String b = book("b/" + NAME, true, true);
        final String a = book("a/" + NAME, true, true);
        final List<AppBookmark> shown = shown();
        assertEquals(2, shown.size());
        for (AppBookmark item : shown) {
            assertEquals(a, item.getPath());
            assertEquals(Arrays.asList(a, b), item.movedTo);
        }
    }

    @Test
    public void aBookInPlaceIsLeftAlone() {
        final String inPlace = book("old/" + NAME, true, true);
        book("new/" + NAME, true, true);
        final List<AppBookmark> shown = shown();
        assertEquals(2, shown.size());
        for (AppBookmark item : shown) {
            assertEquals(inPlace, item.getPath());
            assertNull(item.movedTo);
        }
    }

    @Test
    public void aBookThatIsNowhereIsStillGone() {
        assertEquals(0, shown().size());
        AppState.get().isShowOnlyAvailabeBooks = false;
        final List<AppBookmark> shown = shown();
        assertEquals(2, shown.size());
        assertNotNull(shown.get(0).getPath());
        assertEquals(old.getPath(), shown.get(0).getPath());
    }
}
