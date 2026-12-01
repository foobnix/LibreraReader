package com.foobnix.model;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Coming back to the reader looks a position up by its text only when the record changed:
 * a newer record whose percentage points at the page already open must still be looked up
 * (issue 1711), and the reader's own record must not be, or every unlock searches the book.
 */
public class TestAppBookSamePlace {

    @Test
    public void theSameRecordReadAgainFromTheFilesIsTheSamePlace() {
        assertTrue(AppBook.samePlace(0.5f, "Marker 028", null, 0.5f, "Marker 028", null));
        assertTrue(AppBook.samePlace(0.5f, "x", "epubcfi(/6/4)", 0.5f, "x", "epubcfi(/6/4)"));
    }

    @Test
    public void noTextAndEmptyTextAreTheSame() {
        assertTrue(AppBook.samePlace(0.5f, null, null, 0.5f, "", ""));
    }

    @Test
    public void anotherDevicesTextAtTheSamePercentageIsAnotherPlace() {
        // Page 5 of 10 there and page 5 of 9 here are both 0.5, but Marker 028 is on page 4 here
        assertFalse(AppBook.samePlace(0.5f, "Marker 041", null, 0.5f, "Marker 028", null));
    }

    @Test
    public void anotherPercentageIsAnotherPlace() {
        assertFalse(AppBook.samePlace(0.5f, "x", null, 0.6f, "x", null));
    }

    @Test
    public void anotherLocationIsAnotherPlace() {
        assertFalse(AppBook.samePlace(0.5f, "x", "epubcfi(/6/4)", 0.5f, "x", "epubcfi(/6/8)"));
    }

    @Test
    public void nothingHeldAndNothingLoadedIsTheSame() {
        assertTrue(AppBook.samePlace(null, null));
    }
}
