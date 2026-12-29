package com.foobnix.ui2.fragment;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Back navigation inside SAF storage: the parent of a folder URI is derived
 * from the encoded document ID. Providers such as CIFS Documents Provider
 * end directory IDs with a trailing slash ({@code %2F}); cutting at the
 * last {@code %2F} without stripping that first used to leave the same
 * folder behind and the listing came up empty (issue #1745).
 */
public class BrowseFragment2SafParentTest {

    private static final String TREE =
            "content://com.example.documents/tree/share%3A";

    @Test
    public void trailingSlashFolderGoesToParentNotItself() {
        assertEquals(TREE + "Books%2F",
                BrowseFragment2.safParentPath(TREE + "Books%2FFiction%2F"));
    }

    @Test
    public void trailingSlashFirstLevelFolderGoesToRoot() {
        assertEquals(TREE, BrowseFragment2.safParentPath(TREE + "Books%2F"));
    }

    @Test
    public void rootHasNoParent() {
        assertNull(BrowseFragment2.safParentPath(TREE));
        assertNull(BrowseFragment2.safParentPath(TREE + "%2F"));
    }

    @Test
    public void folderWithoutTrailingSlashKeepsWorking() {
        assertEquals(TREE + "Books",
                BrowseFragment2.safParentPath(TREE + "Books%2FFiction"));
        assertEquals(TREE, BrowseFragment2.safParentPath(TREE + "Books"));
    }

    @Test
    public void repeatedTrailingSlashesAreStripped() {
        assertEquals(TREE + "Books%2F",
                BrowseFragment2.safParentPath(TREE + "Books%2FFiction%2F%2F"));
    }

    @Test
    public void lowercaseEncodingIsAccepted() {
        assertEquals(TREE + "Books%2f",
                BrowseFragment2.safParentPath(TREE + "Books%2fFiction%2f"));
    }

    @Test
    public void opaqueIdWithoutSeparatorHasNoParent() {
        assertNull(BrowseFragment2.safParentPath(
                "content://com.example.documents/tree/abc123"));
        assertNull(BrowseFragment2.safParentPath(null));
        assertNull(BrowseFragment2.safParentPath(""));
    }
}
