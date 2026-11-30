package com.foobnix.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;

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
import java.util.Arrays;
import java.util.Collections;

/**
 * Issue 1707: a legacy JSON backup's "TAGS" must land in the tag store next to the tags already
 * there, and still be there when the store is read again.
 */
public class TestTags2LegacyImport {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File existing;
    private File imported;
    private MockedStatic<LOG> log;

    @Before
    public void setUp() throws Exception {
        // LOG reads AppsConfig, whose static block loads the native libraries.
        log = Mockito.mockStatic(LOG.class, Mockito.withSettings().stubOnly());
        AppProfile.syncTags = new File(tmp.getRoot(), AppProfile.APP_TAGS_JSON);
        AppProfile.syncTags2 = new File(tmp.getRoot(), AppProfile.APP_TAGS_JSON2);
        existing = tmp.newFile("existing.epub");
        imported = tmp.newFile("imported.pdf");

        Tags2.createTag("Fiction");
        Tags2.setTags(existing, Collections.singletonList("Fiction"));
    }

    @After
    public void tearDown() {
        log.close();
    }

    private static JSONArray legacyTags(String path, String tag) {
        LinkedJSONObject entry = new LinkedJSONObject();
        entry.put("path", path);
        entry.put("tag", tag);
        return new JSONArray().put(entry);
    }

    @Test
    public void bothBooksKeepTheirTagsAfterReload() {
        Tags2.importLegacyTags(legacyTags(imported.getPath(), "Science,"));

        // Read back from the file, as a fresh app start would.
        LinkedJSONObject reloaded = IO.readJsonObject(AppProfile.syncTags2);
        assertTrue(reloaded.has("Science"));
        assertEquals(Collections.singletonList("Fiction"), Tags2.getAllTagsByFile(existing));
        assertEquals(Collections.singletonList("Science"), Tags2.getAllTagsByFile(imported));
    }

    @Test
    public void aSharedTagHoldsBothBooks() {
        Tags2.importLegacyTags(legacyTags(imported.getPath(), "Fiction,"));

        assertEquals(Arrays.asList(existing.getPath(), imported.getPath()),
                Tags2.getAllFilesByTag("Fiction"));
    }

    @Test
    public void severalTagsAndRepeatsAreMergedOnce() {
        Tags2.importLegacyTags(legacyTags(existing.getPath(), " Fiction , Classics,,"));
        Tags2.importLegacyTags(legacyTags(existing.getPath(), "Classics,"));

        assertEquals(Collections.singletonList(existing.getPath()), Tags2.getAllFilesByTag("Fiction"));
        assertEquals(Collections.singletonList(existing.getPath()), Tags2.getAllFilesByTag("Classics"));
    }

    @Test
    public void aBackupWithoutTagsLeavesTheStoreAlone() {
        Tags2.importLegacyTags(null);
        Tags2.importLegacyTags(new JSONArray());
        Tags2.importLegacyTags(legacyTags(imported.getPath(), ""));

        assertEquals(Collections.singletonList("Fiction"), Tags2.getAllTags());
        assertEquals(Collections.singletonList("Fiction"), Tags2.getAllTagsByFile(existing));
    }
}
