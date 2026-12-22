package com.foobnix.sys;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Pair;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnKeyListener;
import android.widget.EditText;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.PageUrl;
import com.foobnix.pdf.info.R;
import com.foobnix.model.AppAnnotation;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.info.AnnotationsPainter;
import com.foobnix.pdf.info.model.AnnotationType;
import com.foobnix.pdf.info.model.OutlineLinkWrapper;
import com.foobnix.pdf.info.view.DrawView;
import com.foobnix.pdf.info.view.StrokeClip;
import com.foobnix.pdf.info.view.StrokeDash;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.search.activity.msg.MessagePageXY;

import org.ebookdroid.common.settings.CoreSettings;
import org.ebookdroid.common.settings.SettingsManager;
import org.ebookdroid.core.AbstractViewController;
import org.ebookdroid.core.Page;
import org.ebookdroid.core.codec.Annotation;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.core.codec.OutlineLink;
import org.ebookdroid.ui.viewer.IView;
import org.ebookdroid.core.codec.PageLink;
import org.ebookdroid.droids.mupdf.codec.MuPdfLinks;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.ebookdroid.ui.viewer.ViewerActivityController;
import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class VerticalModeController extends DocumentController {

    private static final double ZOOM_VALUE = 0.05;
    Handler handler;
    long begin = 0;
    float currentZoom, currentX, currentY, pageN;
    boolean isLocked;
    List<OutlineLinkWrapper> outline;
    private ViewerActivityController ctr;

    public VerticalModeController(final Activity activity, final ViewerActivityController ctr) {
        super(activity);
        this.ctr = ctr;
        CoreSettings.getInstance().fullScreen = AppState.get().fullScreenMode == AppState.FULL_SCREEN_FULLSCREEN;
        handler = new Handler(Looper.getMainLooper());
    }

    @Override
    public void recyclePage(int pageNumber) {
        if (ctr == null) {
            return;
        }
        try {
            CodecPage page = ctr.getDecodeService().getCodecDocument().getPage(pageNumber);
            page.recycle();
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    @Override
    public CodecDocument getCodecDocument() {
        if (ctr == null || ctr.getDecodeService() == null) {
            return null;
        }
        return ctr.getDecodeService().getCodecDocument();
    }

    @Override
    public int getBookWidth() {
        return ctr.getView().getWidth();
    }

    public float getPercentage1() {
        float p = (float) ctr.getView().getScrollY() / ctr.getDocumentController().getBottomScrollLimit();


        LOG.d("getPercentage-", ctr.getView().getScrollY(), ctr.getDocumentController().getBottomScrollLimit());
        LOG.d("getPercentage-", p);
        return p;
        // return super.getPercentage();
    }

    @Override
    public void onScrollYPercent(float value) {
        if (true) {
            int page = (int) value * getPageCount();
            ctr.getDocumentController().goToPage(page);
            return;
        }

        int res = Math.round(ctr.getDocumentController().getBottomScrollLimit() * value);
        ctr.getView().scrollTo(ctr.getView().getScrollX(), res);
        LOG.d("getPercentage-Scroll to", value, ctr.getDocumentController().getBottomScrollLimit(), res);
    }

    @Override
    public int getBookHeight() {
        return ctr.getView().getHeight();
    }

    @Override
    public void cleanImageMatrix() {
    }

    @Override
    public void onGoToPage(int page) {
        if (checkReadingTimer()) {
            return;
        }
        ctr.getDocumentController().goToPage(page - 1);
    }

    @Override
    public int getCurentPageFirst1() {
        return getCurentPage();
    }

    @Override
    public void onGoToPage(final int page, final float offsetX, final float offsetY) {
    }

    @Override
    public float getOffsetX() {
        return ctr.getView().getScrollX();
    }

    @Override
    public PageUrl getPageUrl(int page) {
        return PageUrl.build(getCurrentBook().getPath(), page, Dips.screenWidth(), Dips.screenHeight());
    }

    @Override
    public float getOffsetY() {
        return ctr.getView().getScrollY();
    }

    @Override
    public void onCrop() {
        try {
            // AppSP.get().isCrop = !AppSP.get().isCrop;
            ctr.toggleCrop(AppSP.get().isCrop);
        } catch (final Exception e) {
            e.printStackTrace();
        }

    }

    @Override
    public boolean hasPDFAnnotations() {
        return ctr.getDecodeService().hasAnnotationChanges();
    }

    @Override
    public void redrawPage() {
        ctr.getDocumentController().redrawView();
    }

    @Override
    public int[] getSelectionPlace(final String text) {
        final int first = ctr.getDocumentController().getFirstVisiblePage();
        final int last = ctr.getDocumentController().getLastVisiblePage();
        for (int i = first; i < last + 1; i++) {
            final Page page = ctr.getDocumentModel().getPageByDocIndex(i);
            if (page != null && page.selectedText != null && !page.selectedText.isEmpty()) {
                return new int[]{i, AnnotationsFinder.occurrenceOf(page.texts, page.selectedText.get(0), text)};
            }
        }
        return null;
    }

    @Override
    protected void updateShownMark(final AppAnnotation annotation, final AppAnnotation replacement) {
        if (ctr == null || ctr.getDocumentModel() == null) {
            return;
        }
        final Page[] pages = ctr.getDocumentModel().getPages();
        if (pages == null) {
            return;
        }
        for (Page page : pages) {
            if (page != null) {
                page.marks = replaced(page.marks, annotation, replacement);
            }
        }
        ctr.getDocumentController().toggleRenderingEffects();
    }

    @Override
    public void clearSelectedText() {
        EventBus.getDefault().post(new MessagePageXY(MessagePageXY.TYPE_HIDE));
        ctr.getDocumentController().clearSelectedText();
    }

    @Override
    public void onSrollLeft() {
        // ctr.getDocumentController().getView().startPageScroll(5, 0);
        ctr.getDocumentController().getView().scrollBy(Dips.DP_3, 0);
    }

    @Override
    public void onSrollRight() {
        // ctr.getDocumentController().getView().startPageScroll(-5, 0);
        ctr.getDocumentController().getView().scrollBy(-1 * Dips.DP_3, 0);
    }

    @Override
    public void onScrollUp() {
        ctr.getDocumentController().getView().scrollBy(0, -1 * AppState.get().mouseWheelSpeed);

    }

    @Override
    public void onScrollDown() {
        ctr.getDocumentController().getView().scrollBy(0, AppState.get().mouseWheelSpeed);
    }

    @Override
    public void saveSettings() {
        ctr.onPause();
    }

    @Override
    public void onNextPage(final boolean animate) {
        if (musicianAtScrollLimit(true)) {
            ctr.getDocumentController().getView().stopScroller();
            goToPageCentered(0, animate);
            return;
        }
        int page = pageInMiddle() + 1;

        // if (AppState.get().isLoopAutoplay) {
        LOG.d("onNextPage", page, getPageCount());
        if (AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN && page == getPageCount()) {
            page = 0;
        }
        //}
        goToPageCentered(page, animate);
    }

    @Override
    public void onPrevPage(final boolean animate) {
        if (musicianAtScrollLimit(false)) {
            ctr.getDocumentController().getView().stopScroller();
            goToPageCentered(getPageCount() - 1, animate);
            return;
        }
        int page = pageInMiddle() - 1;

        // if (AppState.get().isLoopAutoplay) {
        LOG.d("onPrevPage", page, getPageCount());
        if (page < 0 && AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) {
            // Not at the start - that wrapped above. With the last page cropped shorter than
            // the screen the middle of the screen can already be the first page while the view
            // is at the end: turn back to it instead of wrapping round from a start it is not at.
            page = 0;
        }
        //}

        goToPageCentered(page, animate);
    }

    /**
     * Whether a page turn is at the end (forward) or the start of the musician's scroll. The
     * scroll runs round there: forward past the end starts again at the first page, and back
     * past the start goes to the last. It is read from the scroll limits, not from the page in
     * the middle of the screen, because with auto-crop on the first or the last page may be
     * shorter than half the screen: the middle then falls on the page after or before it, and
     * a turn would aim at that boundary page instead of past it. The clamped scroll would
     * leave the view where it was, so the wrap would never happen.
     */
    private boolean musicianAtScrollLimit(boolean forward) {
        if (AppSP.get().readingMode != AppState.READING_MODE_MUSICIAN) {
            return false;
        }
        final Rect limits = ctr.getDocumentController().getScrollLimits();
        final int y = ctr.getDocumentController().getView().getScrollY();
        return forward ? y >= limits.bottom - 1 : y <= Math.max(limits.top, 0);
    }

    /**
     * The page across the middle of the screen: a page put in the middle with the ends of the
     * pages either side of it showing is the one read, not the one whose end shows at the top.
     */
    private int pageInMiddle() {
        final int current = ctr.getDocumentModel().getCurrentDocPageIndex();
        try {
            final IView view = ctr.getDocumentController().getView();
            final float middle = view.getScrollY() + view.getHeight() / 2f;
            final float zoom = ctr.getZoomModel().getZoom();
            for (int i = Math.max(0, current - 2); i <= Math.min(getPageCount() - 1, current + 2); i++) {
                final Page page = ctr.getDocumentModel().getPageObject(i);
                if (page != null) {
                    final RectF bounds = page.getBounds(zoom);
                    if (bounds.top <= middle && middle < bounds.bottom) {
                        return i;
                    }
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return current;
    }

    /**
     * Turns to a page by putting it in the middle of the screen, the end of the page before and
     * the start of the one after showing round it; a page taller than the screen is put with its
     * top at the top, to be read down from there.
     */
    private void goToPageCentered(int index, boolean animate) {
        final Page page = index < 0 || index >= getPageCount() ? null : ctr.getDocumentModel().getPageObject(index);
        final IView view = ctr.getDocumentController().getView();
        if (page == null || view == null || view.getHeight() == 0) {
            ctr.getDocumentController().goToPage(index, animate);
            return;
        }
        final RectF bounds = page.getBounds(ctr.getZoomModel().getZoom());
        final int height = view.getHeight();
        int y = bounds.height() < height ? Math.round(bounds.centerY() - height / 2f) : Math.round(bounds.top);
        final Rect limits = ctr.getDocumentController().getScrollLimits();
        y = Math.max(limits.top, Math.min(limits.bottom, y));
        if (animate) {
            view.startPageScroll(0, y - view.getScrollY());
        } else {
            view.scrollTo(view.getScrollX(), y);
        }
    }

    @Override
    public void onClickTop() {
        final int page = ctr.getDocumentModel().getCurrentDocPageIndex();
        ctr.getDocumentController().goToPage(page, (float) 0.25, 0);
    }

    /**
     * Musician's scroll runs round: past the end it starts again at the first page, and back
     * past the start it goes to the last. Whether it is at the end or the start is read from
     * where the page stands before it moves - a short scroll is still on its way a moment
     * later, which looked like standing still and sent it back to the start.
     */
    private boolean musicianWrapped(boolean forward) {
        if (AppSP.get().readingMode != AppState.READING_MODE_MUSICIAN) {
            return false;
        }
        final Rect limits = ctr.getDocumentController().getScrollLimits();
        final int y = ctr.getDocumentController().getView().getScrollY();
        if (forward && y >= limits.bottom - 1) {
            ctr.getDocumentController().getView().stopScroller();
            ctr.getDocumentController().goToPage(0);
            return true;
        }
        if (!forward && y <= limits.top) {
            ctr.getDocumentController().getView().stopScroller();
            ctr.getDocumentController().goToPage(getPageCount() - 1);
            return true;
        }
        return false;
    }

    @Override
    public void onNextScreen(boolean animate) {
        int nextScreenScrollBy = AppState.get().nextScreenScrollBy;
        LOG.d("nextScreenScrollBy", nextScreenScrollBy, "animate", animate);
        if (musicianWrapped(true)) {
            return;
        }
        if (animate) {
            ctr.getDocumentController().getView().startPageScroll(0, 1 * nextScreenScrollBy * getScrollValue() / 100);
        } else {
            ctr.getDocumentController().getView().scrollBy(0, 1 * nextScreenScrollBy * getScrollValue() / 100);
        }
    }

    @Override
    public void onPrevScreen(boolean animate) {
        int nextScreenScrollBy = AppState.get().nextScreenScrollBy;
        if (musicianWrapped(false)) {
            return;
        }
        if (animate) {
            ctr.getDocumentController().getView().startPageScroll(0, -1 * nextScreenScrollBy * getScrollValue() / 100);
        } else {
            ctr.getDocumentController().getView().scrollBy(0, -1 * nextScreenScrollBy * getScrollValue() / 100);
        }
    }

    @Override
    public void deleteAnnotation(long pageHanderl, final int page, final int index) {
        ctr.getDecodeService().deleteAnnotation(pageHanderl, page - 1, index, new ResultResponse<List<Annotation>>() {

            @Override
            public boolean onResultRecive(List<Annotation> arg0) {
                ctr.getDocumentModel().getPageObject(page - 1).annotations = arg0;
                ctr.getDocumentController().toggleRenderingEffects();
                return false;
            }
        });

    }

    @Override
    public Annotation selectAnnotationAt(float x, float y) {
        if (!(ctr.getDocumentController() instanceof AbstractViewController)) {
            return null;
        }
        final AbstractViewController avc = (AbstractViewController) ctr.getDocumentController();
        selectedAnnotation = avc.drawingAt(x, y);
        avc.selectAnnotation(selectedAnnotation);
        return selectedAnnotation;
    }

    @Override
    public List<Pair<Annotation, RectF>> annotationsIn(RectF screen) {
        if (!(ctr.getDocumentController() instanceof AbstractViewController)) {
            return new ArrayList<>();
        }
        return ((AbstractViewController) ctr.getDocumentController()).annotationsIn(screen);
    }

    @Override
    public void deleteAnnotations(List<Annotation> annotations) {
        for (Map.Entry<Integer, List<Integer>> entry : indexesByPage(annotations).entrySet()) {
            final int index = entry.getKey() - 1;
            ctr.getDecodeService().deleteAnnotations(index, entry.getValue(), new ResultResponse<List<Annotation>>() {

                @Override
                public boolean onResultRecive(List<Annotation> arg0) {
                    ctr.getDocumentModel().getPageObject(index).annotations = arg0;
                    ctr.getDocumentController().toggleRenderingEffects();
                    return false;
                }
            });
        }
    }

    @Override
    public RectF selectedAnnotationOnScreen() {
        if (selectedAnnotation == null || !(ctr.getDocumentController() instanceof AbstractViewController)) {
            return null;
        }
        return ((AbstractViewController) ctr.getDocumentController()).annotationOnScreen(selectedAnnotation);
    }

    @Override
    public void moveSelectedAnnotation(float dx, float dy) {
        final Annotation annotation = selectedAnnotation;
        clearAnnotationSelection();
        if (annotation == null) {
            return;
        }
        final Page page = ctr.getDocumentModel().getPageByDocIndex(annotation.getPage() - 1);
        if (page == null) {
            return;
        }
        // Screen pixels to the page's own units, through the part of the page on screen
        final RectF bounds = page.getBounds(ctr.getZoomModel().getZoom());
        float nx = dx / bounds.width();
        float ny = dy / bounds.height();
        final RectF crop = page.getCroppedBounds();
        if (crop != null) {
            nx *= crop.width();
            ny *= crop.height();
        }
        final int index = annotation.getPage() - 1;
        ctr.getDecodeService().moveAnnotation(annotation.getPageHandler(), index, annotation.getIndex(),
                nx * page.cpi.width, ny * page.cpi.height, new ResultResponse<List<Annotation>>() {

                    @Override
                    public boolean onResultRecive(List<Annotation> annotations) {
                        ctr.getDocumentModel().getPageObject(index).annotations = annotations;
                        ctr.getDocumentController().toggleRenderingEffects();
                        return false;
                    }
                });
        saveAnnotationsToFile();
    }

    @Override
    public void styleSelectedAnnotation(Integer color, float width) {
        final Annotation annotation = selectedAnnotation;
        if (annotation == null) {
            return;
        }
        final int index = annotation.getPage() - 1;
        ctr.getDecodeService().styleAnnotation(annotation.getPageHandler(), index, annotation.getIndex(),
                color == null ? null : Colors.toMupdfColor(color), width, new ResultResponse<List<Annotation>>() {

                    @Override
                    public boolean onResultRecive(List<Annotation> annotations) {
                        ctr.getDocumentModel().getPageObject(index).annotations = annotations;
                        ctr.getDocumentController().toggleRenderingEffects();
                        return false;
                    }
                });
        saveAnnotationsToFile();
    }

    @Override
    public void clearAnnotationSelection() {
        super.clearAnnotationSelection();
        if (ctr.getDocumentController() instanceof AbstractViewController) {
            ((AbstractViewController) ctr.getDocumentController()).selectAnnotation(null);
        }
    }

    @Override
    public boolean isCropCurrentBook() {
        AppBook bookSettings = SettingsManager.getBookSettings();
        if (bookSettings == null) {
            return false;
        }
        return bookSettings.cp;
    }

    @Override
    public float pageUnitOnScreen(float x, float y) {
        try {
            final float zoom = ctr.getZoomModel().getZoom();
            final int scrollX = ctr.getDocumentController().getView().getScrollX();
            final int scrollY = ctr.getDocumentController().getView().getScrollY();
            final int first = ctr.getDocumentController().getFirstVisiblePage();
            final int last = ctr.getDocumentController().getLastVisiblePage() + 1;
            float scale = 0;
            for (Page page : ctr.getDocumentModel().getPages(first, last)) {
                final RectF onScreen = new RectF(page.getBounds(zoom));
                onScreen.offset(-scrollX, -scrollY);
                // What of the page is shown: all of it, or what cropping white space leaves
                final RectF crop = page.getCroppedBounds();
                final float shown = (crop != null ? crop.width() : 1) * page.cpi.width;
                if (shown <= 0) {
                    continue;
                }
                // The page under the finger, else the first one on screen
                if (scale == 0 || onScreen.contains(x, y)) {
                    scale = onScreen.width() / shown;
                }
                if (onScreen.contains(x, y)) {
                    break;
                }
            }
            return scale;
        } catch (Exception e) {
            LOG.e(e);
            return 0;
        }
    }

    @Override
    public void saveChanges(final List<PointF> points, final int color) {
        final float zoom = ctr.getZoomModel().getZoom();
        int scrollX = ctr.getDocumentController().getView().getScrollX();
        int scrollY = ctr.getDocumentController().getView().getScrollY();

        final Map<Integer, List<List<PointF>>> result = new HashMap<Integer, List<List<PointF>>>();

        final int first = ctr.getDocumentController().getFirstVisiblePage();
        final int last = ctr.getDocumentController().getLastVisiblePage() + 1;
        LOG.d("first", first, "last", last);

        // The stroke cut to each page it goes over: a figure drawn across two pages is the part
        // of it on each, not the points that happen to land on one
        Iterable<Page> pages = ctr.getDocumentModel().getPages(first, last);
        for (Page page : pages) {
            RectF pbounds = page.getBounds(zoom);
            RectF onScreen = new RectF(pbounds);
            onScreen.offset(-scrollX, -scrollY);

            List<List<PointF>> pieces = StrokeClip.clip(points, onScreen);
            if (pieces.isEmpty()) {
                continue;
            }
            // When "Crop White Space" is enabled the on-screen page shows only the cropped
            // sub-region of the full page, so remap the normalized point back into the full
            // page before converting to PDF coordinates. Annotations are always stored in full
            // page coordinates so they render correctly cropped or not.
            RectF crop = page.getCroppedBounds();
            for (List<PointF> piece : pieces) {
                for (PointF p : piece) {
                    // Position of the point within the on-screen page box (0..1).
                    float normX = (p.x - onScreen.left) / onScreen.width();
                    float normY = (p.y - onScreen.top) / onScreen.height();
                    if (crop != null) {
                        normX = crop.left + normX * crop.width();
                        normY = crop.top + normY * crop.height();
                    }
                    p.x = normX * page.cpi.width;
                    p.y = normY * page.cpi.height;
                }
            }
            result.put(page.index.docIndex, pieces);
        }

        float width = AppState.get().editLineWidth * 3;
        float alpha = AppState.get().editAlphaColor;
        // Dotted: the dashes as lines of their own, in page units, as wide as the line is kept
        if (AppState.get().editLineDashed) {
            final boolean corners = AppState.get().editShape != DrawView.SHAPE_FREE;
            for (Map.Entry<Integer, List<List<PointF>>> entry : result.entrySet()) {
                entry.setValue(StrokeDash.dashAll(entry.getValue(), width, corners));
            }
        }

        ctr.getDecodeService().addAnnotation(result, color, width, alpha, new ResultResponse<Pair<Integer, List<Annotation>>>() {

            @Override
            public boolean onResultRecive(Pair<Integer, List<Annotation>> p) {
                ctr.getDocumentModel().getPageObject(p.first).annotations = p.second;
                ctr.getDocumentController().toggleRenderingEffects();
                return false;
            }

        });

    }

    @Override
    public synchronized String getTextForPage(int page) {
        String pageHTML = ctr.getDecodeService().getPageHTML(page);

        pageHTML = TxtUtils.replaceHTMLforTTS(pageHTML);

        pageHTML = pageHTML.replace(TxtUtils.TTS_PAUSE, " ");
        pageHTML = pageHTML.replace(TxtUtils.NON_BREAKE_SPACE, " ");

        return pageHTML;
    }

    @Override
    public synchronized String getPageHtml() {
        String pageHTML = ctr.getDecodeService().getPageHTML(getCurentPageFirst1() - 1);
        pageHTML = TxtUtils.replaceHTMLforTTS(pageHTML);
        pageHTML = pageHTML.replace(TxtUtils.TTS_PAUSE, TxtUtils.TTS_PAUSE_VIEW);
        return pageHTML;
    }

    @Override
    public List<PageLink> getLinksForPage(int page) {
        return ctr.getDecodeService().getLinksForPage(page);
    }

    @Override
    public void underlineText(int color, float width, AnnotationType type) {
        if (ctr == null || ctr.getDocumentController() == null || ctr.getDocumentModel() == null) {
            LOG.d("Can't underlineText");
            return;
        }
        if (!isAnnotationsInsideDocument()) {
            markSelection(color, type);
            return;
        }
        final int first = ctr.getDocumentController().getFirstVisiblePage();
        final int last = ctr.getDocumentController().getLastVisiblePage();
        for (int i = first; i < last + 1; i++) {
            final Page page = ctr.getDocumentModel().getPageByDocIndex(i);
            if (page == null || page.selectedText == null) {
                continue;
            }
            List<TextWord> texts = page.selectedText;

            final ArrayList<PointF> quadPoints = new ArrayList<PointF>();


            ArrayList<RectF> rects = new ArrayList<RectF>();
            RectF prevRect = null;
            for (TextWord text : texts) {
                RectF rect = text.getOriginal();
                if (prevRect != null && prevRect.top == rect.top && prevRect.bottom == rect.bottom) {
                    prevRect.union(rect);
                    continue;
                }
                prevRect = new RectF(rect);
                rects.add(prevRect);
            }

            for (RectF rect : rects) {
                quadPoints.add(new PointF(rect.left, rect.bottom));
                quadPoints.add(new PointF(rect.right, rect.bottom));
                quadPoints.add(new PointF(rect.right, rect.top));
                quadPoints.add(new PointF(rect.left, rect.top));

            }

            PointF[] array = quadPoints.toArray(new PointF[quadPoints.size()]);
            ctr.getDecodeService().underlineText(i, array, color, type, new ResultResponse<List<Annotation>>() {

                @Override
                public boolean onResultRecive(List<Annotation> arg0) {
                    page.annotations = arg0;
                    page.selectedText = new ArrayList<TextWord>();
                    ctr.getDocumentController().toggleRenderingEffects();
                    return false;
                }
            });

        }
    }


    /**
     * A mark kept by Librera rather than written into the document.
     *
     * Everything but a PDF comes here. The words are already selected on the pages on screen, so
     * this is only a matter of naming them: the engine is asked for that, off this thread,
     * because for a reflowable book it means putting the page back on screen to look.
     */
    private void markSelection(final int color, final AnnotationType type) {
        final int first = ctr.getDocumentController().getFirstVisiblePage();
        final int last = ctr.getDocumentController().getLastVisiblePage();
        final String colorText = AnnotationsPainter.toHex(color);
        for (int i = first; i < last + 1; i++) {
            final Page page = ctr.getDocumentModel().getPageByDocIndex(i);
            if (page == null || page.selectedText == null || page.selectedText.isEmpty()) {
                continue;
            }
            final int index = i;
            final List<TextWord> words = new ArrayList<TextWord>(page.selectedText);
            new Thread("@T markSelection") {
                @Override
                public void run() {
                    try {
                        final List<RectF> rects = AnnotationsFinder.mergeLines(words);
                        final AppAnnotation annotation = createAnnotation(index, rects,
                                AnnotationsFinder.textOf(words), type, colorText);
                        if (annotation == null) {
                            return;
                        }
                        // Show it at once rather than waiting for the page to be decoded again
                        final List<AnnotationsFinder.Drawn> marks = page.marks == null
                                ? new ArrayList<AnnotationsFinder.Drawn>()
                                : new ArrayList<AnnotationsFinder.Drawn>(page.marks);
                        marks.add(new AnnotationsFinder.Drawn(annotation, rects));
                        page.marks = marks;
                        page.selectedText = new ArrayList<TextWord>();
                        ctr.getActivity().runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                ctr.getDocumentController().toggleRenderingEffects();
                            }
                        });
                    } catch (Throwable e) {
                        LOG.e(e);
                    }
                }
            }.start();
        }
    }

    /** Whether the frame-by-frame scrolling below is running. */
    private boolean autoScrolling;

    /**
     * Scrolls the book on, a frame at a time, while auto scroll is on. It used to sleep on a
     * thread and move one pixel at a time on its own clock, which fell out of step with the
     * screen's frames: some moved none and some two, and the page juddered. Each frame now
     * moves as far as the time since the last one asks for, the part of a pixel left over
     * carried to the next, so the music runs evenly at 60 and 120 Hz alike.
     */
    @Override
    public void onAutoScroll() {
        if (autoScrolling) {
            return;
        }
        autoScrolling = true;
        begin = System.currentTimeMillis();
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            private long last;
            private long start;
            private long holdUntil;
            private float carry;

            @Override
            public void doFrame(long now) {
                if (!AppState.get().isAutoScroll || activity.isFinishing()) {
                    autoScrolling = false;
                    return;
                }
                if (!AppState.get().isLoopAutoplay && System.currentTimeMillis() - begin > TimeUnit.HOURS.toMillis(1)) {
                    // Left on for an hour, it is taken to be forgotten
                    autoScrolling = false;
                    return;
                }
                if (last != 0 && now >= holdUntil) {
                    // A frame missed is not made up in one leap
                    final float seconds = Math.min((now - last) / 1e9f, 0.1f);
                    // Setting off, it eases in rather than jerking the page along
                    final float easeIn = Math.min(1f, (now - start) / 400e6f);
                    carry += autoScrollPixelsPerSecond() * easeIn * seconds;
                    final int step = (int) carry;
                    carry -= step;
                    if (step > 0) {
                        final IView view = ctr.getDocumentController().getView();
                        if (AppState.get().isLoopAutoplay
                                && ctr.getDocumentController().getScrollLimits().bottom == view.getScrollY()) {
                            // At the end it waits, starts over from the top, and waits again
                            onScrollY(0);
                            holdUntil = now + TimeUnit.SECONDS.toNanos(3);
                            start = holdUntil;
                        } else {
                            view.scrollBy(0, step);
                        }
                    }
                } else if (last == 0) {
                    start = now;
                }
                last = now;
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    /**
     * The speed set on the slider, in pixels a second: what the one-pixel steps and the pauses
     * between them came to before, so a speed the user chose stays the speed it was.
     */
    private static float autoScrollPixelsPerSecond() {
        float x = AppState.get().autoScrollSpeed;
        if (x <= 50) {
            x = x * 2;
        } else {
            x = (x - 51) * (149 - 101) / (149 - 51) + 101;
        }
        final float pause = Math.max(AppState.MAX_SPEED - x + 5, 5);
        return 1000f / pause;
    }

    @Override
    public void onScrollY(final int value) {
        final int x = ctr.getDocumentController().getView().getScrollX();
        ctr.getDocumentController().getView().scrollTo(x, value);
        LOG.d("onScrollY", value);
    }

    public int getScrollValue() {
        int value = ctr.getDocumentController().getView().getHeight() - Dips.dpToPx(4);

        View titleBar = activity.findViewById(R.id.titleBar);
        if (titleBar.getVisibility() == View.VISIBLE) {
            value = value - titleBar.getHeight();
        }
        View progress = activity.findViewById(R.id.progressDraw);
        if (progress.getVisibility() == View.VISIBLE) {
            value = value - progress.getHeight();
        }

        return value;
    }

    @Override
    public void onZoomInc() {
        final float zoom = ctr.getZoomModel().getZoom();
        ctr.getZoomModel().setZoom((float) (zoom + ZOOM_VALUE), false);
        commit();

    }

    @Override
    public void onZoomInOut(int x, int y) {
        if (currentZoom == 0) {

            final float zoom = ctr.getZoomModel().getZoom();
            currentZoom = zoom;
            currentX = ctr.getDocumentController().getView().getScrollX();
            currentY = ctr.getDocumentController().getView().getScrollY();
            pageN = ctr.getDocumentController().getFirstVisiblePage();
            int w = Dips.screenWidth() / 2;// center y
            int h = Dips.screenHeight() / 2;// center x
            ctr.getDocumentController().getView().scrollBy(x - w, y - h);
            ctr.getZoomModel().setZoom(zoom + 2f, false);
            commit();
            isLocked = AppSP.get().isLocked;
            AppSP.get().isLocked = false;
        } else {
            ctr.getZoomModel().setZoom(currentZoom, false);
            if (pageN == ctr.getDocumentController().getFirstVisiblePage()) {
                ctr.getDocumentController().getView().scrollTo((int) currentX, (int) currentY);
                commit();
            } else {
                alignDocument();
            }

            currentZoom = 0;
            AppSP.get().isLocked = isLocked;
        }
    }

    @Override
    public void alignDocument() {
        int curentPage = ctr.getDocumentModel().getCurrentDocPageIndex();

        ctr.getZoomModel().initZoom(1);
        ctr.getZoomModel().commit();

        //ctr.getDocumentController().goToPage(curentPage, 0, 0);
        ctr.getDocumentController().goToPageAndCenter(curentPage);

        // The zoom and the jump each lay out what is on screen, and the pages that come into view
        // between them - the end of the page above - were left undrawn: once both have settled,
        // every page on screen is drawn again
        handler.removeCallbacks(redrawAfterAlign);
        handler.postDelayed(redrawAfterAlign, 300);
    }

    private final Runnable redrawAfterAlign = () -> {
        try {
            ctr.getDocumentController().toggleRenderingEffects();
        } catch (Exception e) {
            LOG.e(e);
        }
    };

    @Override
    public void centerHorizontal() {
        final float zoom = ctr.getZoomModel().getZoom();
        int viewWidth = (int) ctr.getDocumentModel().getCurrentPageObject().getBounds(zoom).width();
        int currentY = ctr.getDocumentController().getView().getScrollY();

        int dx = (viewWidth - Dips.screenWidth()) / 2;
        ctr.getDocumentController().getView().scrollTo(dx, currentY);
        LOG.d("viewWidth", viewWidth, dx);
        // commit();
    }

    @Override
    public void updateRendering() {

        ctr.getDocumentController().toggleRenderingEffects();
    }

    @Override
    public void onZoomDec() {
        final float zoom = ctr.getZoomModel().getZoom();
        ctr.getZoomModel().setZoom((float) (zoom - ZOOM_VALUE), false);
        commit();

    }

    /**
     * The zoom the buttons and keys set, drawn sharp once they stop being pressed. It waited 2
     * seconds after each press, the page blurred all that time, and every press drew it again.
     */
    public void commit() {
        zoomHandler.removeCallbacks(commitZoom);
        zoomHandler.postDelayed(commitZoom, 400);
    }

    private final Handler zoomHandler = new Handler(Looper.getMainLooper());
    private final Runnable commitZoom = () -> ctr.getZoomModel().commit();

    @Override
    public void saveAnnotationsToFile() {
//        if (AppState.get().isSaveAnnotatationsAutomatically) {
//
//            String path = getCurrentBook().getAbsolutePath();
//            ctr.getDecodeService().saveAnnotations(path, new Runnable() {
//
//                @Override
//                public void run() {
//                }
//            });
//        }
    }

    @Override
    public void saveAnnotations(final String path, final Runnable done) {
        ctr.getDecodeService().saveAnnotations(path, done);
    }

    @Override
    public void onCloseActivityFinal(Runnable run) {
        stopTimer();
        ctr.closeActivityFinal(run);
    }

    @Override
    public synchronized void onCloseActivityAdnShowInterstial() {
        TempHolder.get().loadingCancelled.set(true);
        handler.removeCallbacksAndMessages(null);
        if (ctr == null || ctr.getDecodeService() == null) {
            return;
        }
        if (ctr.getDecodeService().hasAnnotationChanges()) {
            saveAnnotationsAndClose(this::saveAnnotations, () -> ctr.closeActivity(null));
        } else {
            ctr.closeActivity(null);
        }
    }

    @Override
    public void onNightMode() {
        if (getCurrentBook() == null) {
            return;
        }

        if (true) {
            AppState.get().isDayNotInvert = !AppState.get().isDayNotInvert;
            saveSettings();
            restartActivity();
            return;
        }
        if (ExtUtils.isTextFomat(getCurrentBook().getPath())) {
            saveSettings();
            restartActivity();
        } else {
            ctr.toggleNightMode();
        }

    }

    @Override
    public void restartActivity() {
        try {
            ctr.getDocumentModel().recyclePages();
        } catch (Exception e) {
            LOG.e(e);
        }
        super.restartActivity();
    }

    @Override
    public void onFullScreen() {
        CoreSettings.getInstance().fullScreen = !CoreSettings.getInstance().fullScreen;
        activity.finish();
        activity.startActivity(activity.getIntent());
    }

    @Override
    public int getCurentPage() {
        try {
            return ctr.getDocumentModel().getCurrentViewPageIndex() + 1;
        } catch (Exception e) {
            return 1;
        }
    }

    @Override
    public int getPageCount() {
        try {
            return ctr.getDocumentModel().getPageCount();
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public void doSearch(String text, ResultResponse<Integer> result, int firstPage, int lastPage) {
        ctr.doSearch(text, result, firstPage, lastPage);
    }

    @Override
    public void toPageDialog() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(getActivity());
        final EditText number = new EditText(getActivity());

        number.setInputType(InputType.TYPE_CLASS_NUMBER);
        number.setText(String.valueOf(getCurentPage()));

        builder.setView(number);
        builder.setTitle(R.string.go_to_page_dialog);
        final DialogInterface.OnClickListener onOkListener = new DialogInterface.OnClickListener() {

            @Override
            public void onClick(final DialogInterface dialog, final int id) {
                int page = 1;
                try {
                    page = Integer.valueOf(number.getText().toString());
                } catch (final NumberFormatException e) {
                    number.setText("1");
                }
                if (page >= 0 && page <= getPageCount()) {
                    onGoToPage(page);
                    dialog.dismiss();
                }
            }
        };
        builder.setPositiveButton(R.string.go, onOkListener);
        builder.setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {

            @Override
            public void onClick(final DialogInterface dialog, final int id) {
                dialog.dismiss();
            }
        });
        final AlertDialog dialog = builder.show();

        number.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    switch (keyCode) {
                        case KeyEvent.KEYCODE_DPAD_CENTER:
                        case KeyEvent.KEYCODE_ENTER:
                            onOkListener.onClick(dialog, 0);
                            return true;
                        default:
                            break;
                    }
                }
                return false;
            }
        });
    }

    @Override
    public synchronized void getOutline(final ResultResponse<List<OutlineLinkWrapper>> resultWrapper, boolean forseRealod) {
        if (outline != null) {
            resultWrapper.onResultRecive(outline);
            return;
        }


        final ArrayList<OutlineLinkWrapper> cached =
                (ArrayList<OutlineLinkWrapper>) CacheZipUtils.loadJavaCache(getCurrentBook(), getPageCount());
        // An empty list is what a read that failed left behind, not the book's contents, so it
        // is read again rather than kept
        if (cached != null && !cached.isEmpty()) {
            outline = cached;
            resultWrapper.onResultRecive(outline);
            return;
        }

        ctr.getDocumentModel().decodeService.getOutline(new ResultResponse<List<OutlineLink>>() {

            @Override
            public boolean onResultRecive(List<OutlineLink> outlineLinks) {
                // Filled here and kept only once whole, so nobody is handed half of it
                final ArrayList<OutlineLinkWrapper> result = new ArrayList<OutlineLinkWrapper>();
                if (outlineLinks == null) {
                    return resultWrapper.onResultRecive(null);
                }

                for (OutlineLink ol : outlineLinks) {
                    if (TempHolder.get().loadingCancelled.get()) {
                        return false;
                    }


                    try {
                        if(ctr.getDocumentModel().decodeService.getCodecDocument().isRecycled()){
                            return false;
                        }
                        if (TxtUtils.isNotEmpty(ol.getTitle())) {
                            if (ol.getLink() != null && ol.getLink().startsWith("#") && !ol.getLink().startsWith("#0")) {
                                result.add(new OutlineLinkWrapper(ol.getTitle(), ol.getLink(), ol.getLevel(), ol.linkUri));
                            } else {
                                int page = MuPdfLinks.getLinkPageWrapper(ol.docHandle, ol.linkUri) + 1;
                                result.add(new OutlineLinkWrapper(ol.getTitle(), "#" + page, ol.getLevel(), ol.linkUri));
                            }

                        }
                    } catch (Exception e) {
                        LOG.e(e);
                    }
                }
                com.foobnix.pdf.info.OutlineHelper.placeSectionsInFile(ctr.getDocumentModel().decodeService.getCodecDocument(), result);
                if (!result.isEmpty()) {
                    CacheZipUtils.savaJavaCache(result, getCurrentBook(), getPageCount());
                }
                outline = result;
                resultWrapper.onResultRecive(outline);
                return true;
            }
        });
    }

    @Override
    public String getFootNote(String text, String chapter) {
        return ctr.getDocumentModel().decodeService.getFooterNote(text, chapter);
    }

    @Override
    public List<String> getMediaAttachments() {
        try {
            return ctr.getDocumentModel().decodeService.getAttachemnts();
        } catch (Exception e) {
            return Collections.emptyList();

        }
    }

    public void onDestroy() {
        AppState.get().isAutoScroll = false;
    }

}
