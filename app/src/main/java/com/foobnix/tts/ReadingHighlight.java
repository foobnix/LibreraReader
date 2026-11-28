package com.foobnix.tts;

import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;

import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.search.activity.msg.InvalidateMessage;

import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Sentence rectangles for one physical page. Match sentence prefixes backwards so a repeated
 * phrase near the bottom of a page keeps its own position after TTS replacements.
 */
public final class ReadingHighlight {

    private static final int PREFIX = 24;
    private static final Handler handler = new Handler(Looper.getMainLooper());

    private static int shownPage = -1;
    private static List<RectF> shown = Collections.emptyList();

    private final int page;
    private final String[] parts;
    private final List<List<RectF>> sentences;

    private ReadingHighlight(int page, String[] parts, List<List<RectF>> sentences) {
        this.page = page;
        this.parts = parts;
        this.sentences = sentences;
    }

    /** Build geometry for the whole physical page, including its deferred final sentence. */
    static ReadingHighlight prepare(int pageNumber, TextWord[][] lines, String text) {
        if (lines == null || lines.length == 0 || text == null) {
            return new ReadingHighlight(pageNumber, new String[0], Collections.emptyList());
        }
        final List<TextWord> words = new ArrayList<TextWord>();
        final StringBuilder letters = new StringBuilder();
        final List<Integer> offsets = new ArrayList<Integer>();
        for (TextWord[] line : lines) {
            if (line == null) continue;
            for (TextWord word : line) {
                if (word != null && word.w != null) {
                    words.add(word);
                    offsets.add(letters.length());
                    letters.append(TxtUtils.lettersOf(word.w));
                }
            }
        }
        final String[] parts = text.split(TxtUtils.TTS_PAUSE);
        final int[] starts = new int[parts.length];
        int end = letters.length();
        for (int i = parts.length - 1; i >= 0; i--) {
            final String part = TxtUtils.lettersOf(parts[i]);
            final String prefix = part.substring(0, Math.min(PREFIX, part.length()));
            starts[i] = prefix.isEmpty() ? -1 : letters.lastIndexOf(prefix, end - prefix.length());
            if (starts[i] >= 0) {
                end = starts[i];
            }
        }
        final List<List<RectF>> result = new ArrayList<List<RectF>>();
        int from = 0;
        for (int i = 0; i < parts.length; i++) {
            final int start = starts[i] >= 0 ? starts[i] : from;
            int next = letters.length();
            for (int j = i + 1; j < parts.length; j++) {
                if (starts[j] >= 0) {
                    next = starts[j];
                    break;
                }
            }
            // No longer than the sentence itself: when the sentences after it are not found among
            // the page's words - changed by the TTS replacements, say - the mark ran on to the
            // next one that was, or to the end of the page, and the last sentence took in the
            // unfinished one the next page reads
            next = Math.max(start, Math.min(next, start + TxtUtils.lettersOf(parts[i]).length()));
            final List<TextWord> run = new ArrayList<TextWord>();
            for (int w = 0; w < words.size(); w++) {
                if (offsets.get(w) >= start && offsets.get(w) < next) {
                    run.add(words.get(w));
                }
            }
            result.add(AnnotationsFinder.mergeLines(run));
            from = next;
        }
        return new ReadingHighlight(pageNumber, parts, result);
    }

    void showAt(int offset) {
        // Offsets count the characters sent to the voice. Pause markers do not take space.
        for (int i = 0; i < parts.length; i++) {
            if (offset < parts[i].length()) {
                publish(page, sentences.get(i));
                return;
            }
            offset -= parts[i].length();
        }
        clear();
    }

    private static synchronized void publish(int page, List<RectF> boxes) {
        if (shownPage == page && shown == boxes) return;
        shownPage = page;
        shown = boxes;
        redraw();
    }

    public static void clear() {
        publish(-1, Collections.emptyList());
    }

    /** What to mark on a page, 0-based. */
    public static synchronized List<RectF> on(final int pageNumber) {
        return pageNumber == shownPage && AppState.get().isTTSHighlightReading ? shown
                : Collections.<RectF>emptyList();
    }

    /** Shows or hides the sentence being read at once, when the setting is changed. */
    public static void redraw() {
        handler.post(() -> EventBus.getDefault().post(new InvalidateMessage()));
    }
}
