package com.foobnix.pdf.search.activity;

import android.graphics.Matrix;
import android.graphics.RectF;
import android.util.SparseArray;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;

import com.foobnix.pdf.info.AnnotationsFinder;

import org.ebookdroid.core.codec.Annotation;
import org.ebookdroid.core.codec.PageLink;
import org.ebookdroid.droids.mupdf.codec.TextWord;

import java.util.ArrayList;
import java.util.List;

public class PageImageState {
    private static final int M9 = 9;

    private final static PageImageState instance = new PageImageState();

    private SparseArray<List<TextWord>> selectedWords = new SparseArray<List<TextWord>>();
    public final SparseArray<TextWord[][]> pagesText = new SparseArray<TextWord[][]>();
    public final SparseArray<List<PageLink>> pagesLinks = new SparseArray<List<PageLink>>();
    public final SparseArray<List<Annotation>> pagesAnnotation = new SparseArray<List<Annotation>>();
    /** The reader's own marks per page, resolved when the page is rendered. */
    public final SparseArray<List<AnnotationsFinder.Drawn>> pagesMarks = new SparseArray<List<AnnotationsFinder.Drawn>>();
    /**
     * Normalized (0..1) crop rectangle actually applied to the rendered page bitmap, per page.
     * Text/link coordinates come from the codec in full-page space, so they have to be mapped
     * through this rectangle before they line up with a cropped bitmap. Absent entry means the
     * page bitmap is not cropped.
     */
    private final SparseArray<RectF> pagesCrop = new SparseArray<RectF>();
    /**
     * The same for half pages and turned pages, keyed by page * 3 + half (0 a whole page): the
     * part (0..1) kept of the bitmap as turned and cut, which the page's sharp zoom part is
     * drawn from. They are rendered on Glide's threads while the reader reads them, hence the
     * lock.
     */
    private final SparseArray<RectF> halvesCrop = new SparseArray<RectF>();
    private Matrix matrix = new Matrix();

    public static volatile int currentPage = 0;

    public boolean isAutoFit = true;
    public boolean isShowCuttingLine = false;

    public boolean needAutoFit = false;

    public static PageImageState get() {
        return instance;
    }

    /**
     * Changes whenever the text, links and marks held per page are thrown away. They are filled
     * only while a page is rendered, so a page image kept from before - Glide holds them in
     * memory across readers - would come back with no marks and no text: it is part of the key
     * the images are cached under. A stroke drawn into a PDF changes it too, for the page to be
     * rendered again rather than handed back as it was.
     */
    public volatile int pagesGeneration;

    public void clearResouces() {
        pagesGeneration++;
        selectedWords.clear();
        pagesText.clear();
        pagesLinks.clear();
        pagesMarks.clear();
        pagesCrop.clear();
        synchronized (halvesCrop) {
            halvesCrop.clear();
        }
    }

    /** @param half 1 the left half, 2 the right one, 0 the whole page */
    public RectF getDrawnCrop(int page, int half) {
        synchronized (halvesCrop) {
            final RectF crop = halvesCrop.get(page * 3 + half);
            return crop == null ? null : new RectF(crop);
        }
    }

    public void putDrawnCrop(int page, int half, RectF crop) {
        synchronized (halvesCrop) {
            if (crop == null) {
                halvesCrop.remove(page * 3 + half);
            } else {
                halvesCrop.put(page * 3 + half, new RectF(crop));
            }
        }
    }

    public RectF getPageCrop(int page) {
        return pagesCrop.get(page);
    }

    public void putPageCrop(int page, RectF crop) {
        if (crop == null) {
            pagesCrop.remove(page);
        } else {
            pagesCrop.put(page, new RectF(crop));
        }
    }

    public void clearPagesCrop() {
        pagesCrop.clear();
        synchronized (halvesCrop) {
            halvesCrop.clear();
        }
    }

    public List<TextWord> getSelectedWords(int page) {
        return selectedWords.get(page);
    }

    public void putWords(int page, List<TextWord> words) {
        selectedWords.put(page, words);
    }

    public void addWord(int page, TextWord word) {
        List<TextWord> list = selectedWords.get(page);
        if (list == null) {
            list = new ArrayList<TextWord>();
            selectedWords.put(page, list);
        }
        list.add(word);
    }

    public void cleanSelectedWords() {
        selectedWords.clear();
    }

    public boolean hasSelectedWords() {
        return selectedWords.size() > 0;
    }


    public Matrix getMatrix() {
        return matrix;
    }

    public String getMatrixAsString() {
        return fromMatrix(matrix);
    }

    public static Matrix fromString(String value) {
        Matrix matrix = new Matrix();
        if (TxtUtils.isEmpty(value)) {
            return matrix;
        }

        try {
            float[] values = new float[M9];
            String[] split = value.split(",");
            for (int i = 0; i < M9; i++) {
                values[i] = Float.valueOf(split[i]);
            }
            matrix.setValues(values);
        } catch (Exception e) {
            LOG.e(e);
        }
        return matrix;
    }

    public static String fromMatrix(Matrix matrix) {
        float[] values = new float[M9];
        matrix.getValues(values);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < M9; i++) {
            out.append(values[i]);
            if (i != M9 - 1) {
                out.append(",");
            }
        }
        return out.toString();

    }

}
