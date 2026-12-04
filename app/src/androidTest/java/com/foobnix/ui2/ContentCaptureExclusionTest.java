package com.foobnix.ui2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.pdf.info.R;

import org.junit.Assume;
import org.junit.Test;

/**
 * PR 1702: content capture describes every row a book list attaches, on the UI thread. The lists
 * and the preferences drawer are left out of it through the ListNoContentCapture style.
 */
public class ContentCaptureExclusionTest {

    @Test
    public void bookListsAndTheDrawerAreLeftOut() {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
        final int[][] lists = {
                {R.layout.fragment_search2, R.id.recyclerView},
                {R.layout.fragment_browse2, R.id.recyclerView},
                {R.layout.fragment_recent, R.id.recyclerView},
                {R.layout.fragment_starred, R.id.recyclerView},
                {R.layout.fragment_bookmarks2, R.id.recyclerView},
                {R.layout.fragment_opds2, R.id.recyclerView},
                {R.layout.fragment_clouds, R.id.recyclerView},
                {R.layout.layout_stars, R.id.recyclerViewStars},
                {R.layout.dialog_file_info, R.id.recycleViewSeries},
                {R.layout.main_tabs, R.id.left_drawer},
        };
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final Context c = new ContextThemeWrapper(
                    InstrumentationRegistry.getInstrumentation().getTargetContext(), R.style.StyledIndicatorsBlack);
            final LayoutInflater inflater = LayoutInflater.from(c);
            for (int[] list : lists) {
                final View root = inflater.inflate(list[0], new FrameLayout(c), false);
                final View view = root.findViewById(list[1]);
                final String name = c.getResources().getResourceEntryName(list[0]);
                assertNotNull(name, view);
                assertEquals(name, View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,
                        view.getImportantForContentCapture());
            }
        });
    }
}
