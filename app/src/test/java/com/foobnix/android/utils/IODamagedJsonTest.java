package com.foobnix.android.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.librera.JSONArray;
import org.librera.LinkedJSONObject;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * A profile file that cannot be read whole - cut short by an interrupted copy or sync - used to
 * read as empty, and the next save wrote that nearly empty content over it: one book left in
 * the progress file, every other book's position gone, and no copy of what was there.
 */
public class IODamagedJsonTest {

    private static final String PROGRESS = "{\"alpha.epub\": {\"p\": 0.25, \"pc\": 100, \"t\": 1700000001000, \"s\": 0}, "
            + "\"beta.epub\": {\"p\": 0.5, \"pc\": 200, \"t\": 1700000002000, \"s\": 0}, "
            + "\"gamma.epub\": {\"p\": 0.75, \"pc\": 300, \"t\": 1700000003000, \"s\": 0}, "
            + "\"delta.epub\": {\"p\": 0.4, \"pc\": 150, \"t\": 1700000004000, \"s\": 0}, "
            + "\"epsilon.epub\": {\"p\": 0.8, \"pc\": 250, \"t\": 1700000005000, \"s\": 0}}";

    /** The file the report came with: the same, with its last two characters gone. */
    private static final String TRUNCATED = PROGRESS.substring(0, PROGRESS.length() - 2);

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private MockedStatic<LOG> log;

    @Before
    public void setUp() {
        log = Mockito.mockStatic(LOG.class, Mockito.withSettings().stubOnly());
    }

    @After
    public void tearDown() {
        log.close();
    }

    private File write(String name, String content) throws Exception {
        final File file = new File(folder.getRoot(), name);
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes("UTF-8"));
        }
        return file;
    }

    private File damagedCopyOf(File file) {
        final File[] copies = folder.getRoot().listFiles((dir, name) -> name.startsWith(file.getName() + IO.DAMAGED_SUFFIX));
        assertNotNull(copies);
        return copies.length == 1 ? copies[0] : null;
    }

    @Test
    public void aCompleteFileIsReadWhole() throws Exception {
        final File file = write("app-Progress.json", PROGRESS);
        assertEquals(5, IO.readJsonObject(file).length());
        assertEquals(null, damagedCopyOf(file));
    }

    @Test
    public void savingABookKeepsTheOtherBooksOfATruncatedFile() throws Exception {
        // What SharedBooks.flush does: read the file, put the book just read, write it back.
        final File file = write("app-Progress.json", TRUNCATED);

        final LinkedJSONObject obj = IO.readJsonObject(file);
        obj.put("meadow-notes.epub", new LinkedJSONObject("{\"p\": 0.1, \"pc\": 10, \"t\": 1700000009000, \"s\": 0}"));
        assertTrue(IO.writeObjSync(file, obj));

        final LinkedJSONObject saved = new LinkedJSONObject(IO.readString(file));
        for (String book : new String[]{"alpha.epub", "beta.epub", "gamma.epub", "delta.epub", "meadow-notes.epub"}) {
            assertTrue(book, saved.has(book));
        }
        assertEquals(0.75, saved.getJSONObject("gamma.epub").getDouble("p"), 0);
    }

    @Test
    public void aDamagedFileIsKeptBesideIt() throws Exception {
        final File file = write("app-Progress.json", TRUNCATED);

        IO.readJsonObject(file);
        IO.writeObjSync(file, new LinkedJSONObject("{\"meadow-notes.epub\": {\"p\": 0.1}}"));

        final File copy = damagedCopyOf(file);
        assertNotNull("no copy of the damaged file", copy);
        assertEquals(TRUNCATED, IO.readString(copy));
    }

    @Test
    public void aDamagedFileReadAgainIsCopiedOnce() throws Exception {
        final File file = write("app-Progress.json", TRUNCATED);
        IO.readJsonObject(file);
        IO.readJsonObject(file);
        IO.readJsonObject(file);
        assertNotNull(damagedCopyOf(file));
    }

    @Test
    public void anEntryCutShortIsNotTakenAsWhole() throws Exception {
        // Cut inside the last book's record: its numbers may be cut too, so it is left to the copy.
        final File file = write("app-Progress.json", PROGRESS.substring(0, PROGRESS.indexOf("1700000005000") + 6));
        final LinkedJSONObject obj = IO.readJsonObject(file);
        assertEquals(4, obj.length());
        assertFalse(obj.has("epsilon.epub"));
    }

    /** LQA-1045: the last entry is whole, only what follows it is gone. */
    @Test
    public void aFileCutRightAfterAnEntryKeepsThatEntry() throws Exception {
        final File file = write("app-Progress.json", PROGRESS.substring(0, PROGRESS.length() - 1));
        final LinkedJSONObject obj = IO.readJsonObject(file);
        assertEquals(5, obj.length());
        assertEquals(250, obj.getJSONObject("epsilon.epub").getInt("pc"));
        assertNotNull(damagedCopyOf(file));

        final String first = PROGRESS.substring(0, PROGRESS.indexOf('}') + 1);
        assertEquals(0.25, IO.wholeEntries(first).getJSONObject("alpha.epub").getDouble("p"), 0);
        // Power lost while it was written: the rest of the file is zeros
        assertTrue(IO.wholeEntries(first + "\u0000\u0000").has("alpha.epub"));
    }

    @Test
    public void aLastValueIsWholeOnlyWhenItEndsInAMarkOfItsOwn() throws Exception {
        assertEquals("b", IO.wholeEntries("{\"a\": \"b\"").getString("a"));
        assertEquals(2, IO.wholeEntries("{\"a\": [1, 2]").getJSONArray("a").length());
        assertFalse(IO.wholeEntries("{\"a\": \"b").has("a"));
        assertFalse(IO.wholeEntries("{\"a\": 12").has("a"));
        assertFalse(IO.wholeEntries("{\"a\": tru").has("a"));
        assertFalse(IO.wholeEntries("{\"a\": [1, 2").has("a"));
        assertEquals(1, IO.wholeItems("[{\"a\": 1}").length());
        assertEquals(2, IO.wholeItems("[\"a\", \"b\"").length());
        assertEquals(1, IO.wholeItems("[1, 2").length());
    }

    @Test
    public void ownPageTurnKeysAreReadBack() throws Exception {
        final Keys saved = new Keys();
        saved.nextKeys = java.util.Arrays.asList(92, 62);
        saved.prevKeys = new java.util.ArrayList<>();
        final File file = new File(folder.getRoot(), "app-State.json");
        assertTrue(IO.writeObjSync(file, saved));

        final Keys loaded = new Keys();
        IO.readObj(file, loaded);
        assertEquals(java.util.Arrays.asList(92, 62), loaded.nextKeys);
        assertEquals(java.util.Collections.emptyList(), loaded.prevKeys);

        // A file without them, or with something else there, leaves the defaults
        final Keys old = new Keys();
        IO.readObj(write("app-State2.json", "{\"nextKeys\": \"x\", \"prevKeys\": [\"y\"]}"), old);
        assertEquals(java.util.Arrays.asList(24, 92), old.nextKeys);
        assertEquals(java.util.Arrays.asList(25, 93), old.prevKeys);
    }

    public static class Keys {
        public java.util.List<Integer> nextKeys = java.util.Arrays.asList(24, 92);
        public java.util.List<Integer> prevKeys = java.util.Arrays.asList(25, 93);
    }

    @Test
    public void aFileOfNoJsonAtAllIsStillKept() throws Exception {
        final File file = write("app-Bookmarks.json", "\u0000\u0000\u0000\u0000");
        assertEquals(0, IO.readJsonObject(file).length());
        assertNotNull(damagedCopyOf(file));
    }

    @Test
    public void aTruncatedListKeepsItsCompleteItems() throws Exception {
        final String full = "[{\"name\": \"a\", \"path\": \"/a.epub\", \"time\": 1}, {\"name\": \"b\", \"path\": \"/b.epub\", \"time\": 2}, {\"name\": \"c\", \"path\": \"/c.epub\", \"time\": 3}]";
        final File file = write("app-Favorite.json", full.substring(0, full.length() - 3));
        final JSONArray array = IO.readJsonArray(file);
        assertEquals(2, array.length());
        assertEquals("/b.epub", array.getJSONObject(1).getString("path"));
        assertNotNull(damagedCopyOf(file));
    }

    @Test
    public void aTruncatedSettingsFileKeepsTheSettingsItCanRead() throws Exception {
        final File file = write("app-State.json", "{\"fontSize\": 21, \"nightMode\": true, \"name\": \"x\", \"lineSpa");
        final Settings settings = new Settings();
        IO.readObj(file, settings);
        assertEquals(21, settings.fontSize);
        assertTrue(settings.nightMode);
        assertNotNull(damagedCopyOf(file));
    }

    public static class Settings {
        public int fontSize = 10;
        public boolean nightMode = false;
        public int lineSpacing = 5;
    }
}
