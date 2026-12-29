package com.foobnix.ui2.fragment;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Back navigation inside SAF storage. The uris are the ones the browser really holds: the tree
 * the picker handed over, and for a folder opened in it {@code tree/<granted>/document/<folder>}.
 */
public class BrowseFragment2SafParentTest {

    private static final String AUTHORITY = "content://com.example.documents/tree/";

    private static String folder(String tree, String id) {
        return AUTHORITY + tree + "/document/" + id;
    }

    /** Presses Back until it is no longer consumed; the last value is the folder it stopped at. */
    private static String backToTheEnd(String path, int expectedSteps) {
        int steps = 0;
        String parent;
        while ((parent = BrowseFragment2.safParentPath(path)) != null) {
            path = parent;
            assertEquals("Back never ends at " + path, true, ++steps <= expectedSteps);
        }
        assertEquals(expectedSteps, steps);
        return path;
    }

    @Test
    public void trailingSlashFolderGoesToParentNotItself() {
        assertEquals(folder("share%3A", "share%3ABooks%2F"),
                BrowseFragment2.safParentPath(folder("share%3A", "share%3ABooks%2FFiction%2F")));
    }

    @Test
    public void folderWithoutTrailingSlash() {
        assertEquals(folder("primary%3A", "primary%3ABooks"),
                BrowseFragment2.safParentPath(folder("primary%3A", "primary%3ABooks%2FFiction")));
    }

    @Test
    public void repeatedSlashesAreOneSeparator() {
        assertEquals(folder("share%3A", "share%3ABooks%2F"),
                BrowseFragment2.safParentPath(folder("share%3A", "share%3ABooks%2F%2FFiction%2F%2F")));
    }

    @Test
    public void firstLevelFolderGoesToTheGrantedTree() {
        assertEquals(AUTHORITY + "share%3A",
                BrowseFragment2.safParentPath(folder("share%3A", "share%3ABooks%2F")));
        assertEquals(AUTHORITY + "primary%3A",
                BrowseFragment2.safParentPath(folder("primary%3A", "primary%3ABooks")));
        assertEquals(AUTHORITY + "share%3A%2F",
                BrowseFragment2.safParentPath(folder("share%3A%2F", "share%3A%2FBooks%2F")));
        assertEquals(AUTHORITY + "%2F",
                BrowseFragment2.safParentPath(folder("%2F", "%2FBooks")));
    }

    @Test
    public void grantedTreeHasNoParent() {
        assertNull(BrowseFragment2.safParentPath(AUTHORITY + "share%3A"));
        assertNull(BrowseFragment2.safParentPath(AUTHORITY + "share%3A%2F"));
        assertNull(BrowseFragment2.safParentPath(folder("share%3A", "share%3A")));
        assertNull(BrowseFragment2.safParentPath(folder("share%3A", "share%3A%2F")));
    }

    /** Only the granted folder can be read: above it the provider refuses, and the list is empty. */
    @Test
    public void grantedSubfolderIsNotLeft() {
        assertNull(BrowseFragment2.safParentPath(AUTHORITY + "primary%3ADownload%2FBooks"));
        assertNull(BrowseFragment2.safParentPath(AUTHORITY + "share%3ABooks%2F"));

        assertEquals(AUTHORITY + "primary%3ADownload%2FBooks", backToTheEnd(
                folder("primary%3ADownload%2FBooks", "primary%3ADownload%2FBooks%2FA%2FB"), 2));
        assertEquals(AUTHORITY + "share%3ABooks%2F", backToTheEnd(
                folder("share%3ABooks%2F", "share%3ABooks%2FA%2FB%2F"), 2));
    }

    /** An id that is not a path says nothing of its parent, but the granted tree is still there. */
    @Test
    public void opaqueIdGoesToTheGrantedTree() {
        assertEquals(AUTHORITY + "abc123", BrowseFragment2.safParentPath(folder("abc123", "def456")));
        assertEquals(AUTHORITY + "acc%3D1%3Bdoc%3DAAA",
                BrowseFragment2.safParentPath(folder("acc%3D1%3Bdoc%3DAAA", "acc%3D1%3Bdoc%3DB%2FB")));
        assertEquals(AUTHORITY + "downloads",
                BrowseFragment2.safParentPath(folder("downloads", "msd%3A42")));
        assertNull(BrowseFragment2.safParentPath(AUTHORITY + "abc123"));
    }

    @Test
    public void notATree() {
        assertNull(BrowseFragment2.safParentPath("content://com.example.documents/document/share%3ABooks"));
    }
}
