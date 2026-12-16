package com.foobnix.tts;

import android.graphics.RectF;
import com.foobnix.model.AppState;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReadingHighlightBoundaryTest {
    @Test public void preparingNextPagePreservesSpokenSentenceAndItsDeferredTail() {
        boolean enabled = AppState.get().isTTSHighlightReading;
        AppState.get().isTTSHighlightReading = true;
        try {
            RectF first = new RectF(0, 0, 1, .1f);
            RectF tail = new RectF(0, .8f, 1, .9f);
            RectF next = new RectF(.1f, .2f, .5f, .3f);
            ReadingHighlight oldPage = ReadingHighlight.prepare(4, new TextWord[][]{
                    {new TextWord("First.", first)}, {new TextWord("Across", tail)}
            }, "First.ttsPAUSEAcross");
            oldPage.showAt(0);
            ReadingHighlight newPage = ReadingHighlight.prepare(5,
                    new TextWord[][]{{new TextWord("pages.", next)}}, "pages.");
            assertEquals(first, ReadingHighlight.on(4).get(0));
            assertTrue(ReadingHighlight.on(5).isEmpty());

            oldPage.showAt("First.".length());
            assertEquals(tail, ReadingHighlight.on(4).get(0));
            newPage.showAt(0);
            assertTrue(ReadingHighlight.on(4).isEmpty());
            assertEquals(next, ReadingHighlight.on(5).get(0));
            AppState.get().isTTSHighlightReading = false;
            assertTrue(ReadingHighlight.on(5).isEmpty());
        } finally {
            ReadingHighlight.clear();
            AppState.get().isTTSHighlightReading = enabled;
        }
    }
}
