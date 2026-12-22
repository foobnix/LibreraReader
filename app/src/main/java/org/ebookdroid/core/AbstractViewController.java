package org.ebookdroid.core;

import android.graphics.PointF;
import android.os.Looper;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.GestureDetector.SimpleOnGestureListener;
import android.view.MotionEvent;

import android.util.Pair;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.info.wrapper.ReadingPlace;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.model.AnnotationType;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.view.AlertDialogs;
import com.foobnix.sys.AdvGuestureDetector;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.common.bitmaps.BitmapManager;
import org.ebookdroid.common.bitmaps.Bitmaps;
import org.ebookdroid.common.settings.SettingsManager;
import org.ebookdroid.common.settings.types.DocumentViewMode;
import org.ebookdroid.common.settings.types.PageAlign;
import org.ebookdroid.common.settings.types.PageType;
import org.ebookdroid.common.touch.DefaultGestureDetector;
import org.ebookdroid.common.touch.IGestureDetector;
import org.ebookdroid.common.touch.IMultiTouchListener;
import org.ebookdroid.common.touch.MultiTouchGestureDetector;
import org.ebookdroid.common.touch.TouchManager;
import org.ebookdroid.common.touch.TouchManager.Touch;
import org.ebookdroid.core.codec.Annotation;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;
import org.ebookdroid.core.codec.PageLink;
import org.ebookdroid.core.models.DocumentModel;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.ebookdroid.ui.viewer.IActivityController;
import org.ebookdroid.ui.viewer.IView;
import org.ebookdroid.ui.viewer.IViewController;
import org.emdev.ui.actions.AbstractComponentController;
import org.emdev.ui.actions.ActionEx;
import org.emdev.ui.actions.params.Constant;
import org.emdev.ui.progress.IProgressIndicator;
import org.emdev.utils.LengthUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class AbstractViewController extends AbstractComponentController<IView> implements IViewController {


    public final IActivityController base;

    public final DocumentModel model;

    public final DocumentViewMode mode;
    protected final AtomicBoolean inZoom = new AtomicBoolean();
    protected final AtomicBoolean inQuickZoom = new AtomicBoolean();
    protected volatile boolean isInitialized = false;
    protected boolean isShown = false;

    //protected final PageIndex pageToGo;
    protected int firstVisiblePage;

    protected int lastVisiblePage;

    protected boolean layoutLocked;
    float xLong;
    float yLong;
    private List<IGestureDetector> detectors;

    public AbstractViewController(final IActivityController base, final DocumentViewMode mode) {
        super(base, base.getView());

        this.base = base;
        this.mode = mode;
        this.model = base.getDocumentModel();

        this.firstVisiblePage = -1;
        this.lastVisiblePage = -1;

        //this.pageToGo = SettingsManager.getBookSettings().getCurrentPage(base.getDocumentModel().getPageCount());

        //createAction(R.id.adFrame, new Constant("direction", -1));
        //createAction(R.id.adFrame, new Constant("direction", +1));

    }

    protected List<IGestureDetector> getGestureDetectors() {
        if (detectors == null) {
            detectors = initGestureDetectors(new ArrayList<IGestureDetector>());
        }
        return detectors;
    }

    protected List<IGestureDetector> initGestureDetectors(final List<IGestureDetector> list) {
        final AdvGuestureDetector listener = new AdvGuestureDetector(this, base.getListener());
        list.add(listener.innerDetector);
        list.add(new MultiTouchGestureDetector(listener));
        list.add(new DefaultGestureDetector(base.getContext(), listener));
        return list;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#getView()
     */
    @Override
    public final IView getView() {
        return base.getView();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#getBase()
     */
    @Override
    public final IActivityController getBase() {
        return base;
    }

    @Override
    public final void init(final IProgressIndicator task) {
        if (!isInitialized) {
            try {
                model.initPages(base, task);
            } finally {
                isInitialized = true;
            }
        }
    }

    @Override
    public boolean isInitialized() {
        return isInitialized;
    }

    /**
     *
     */
    @Override
    public final void onDestroy() {
        // isShown = false;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#show()
     */
    @Override
    public final void show() {
        if (!isInitialized) {
            return;
        }
        if (!isShown) {
            isShown = true;

            invalidatePageSizes(InvalidateSizeReason.INIT, null);

            final AppBook bs = SettingsManager.getBookSettings();

            PageIndex currentPage = bs.getCurrentPage(getBase().getDocumentModel().getPageCount());
            int toPage = currentPage != null ? currentPage.docIndex : 0;

            CodecDocument doc = getBase().getDecodeService() != null ? getBase().getDecodeService().getCodecDocument() : null;
            // foliate reads no page on the UI thread, where this runs: the book opens at the
            // percentage and the exact place is looked for on a thread of its own
            final boolean later = doc instanceof FoliateDocument && Looper.myLooper() == Looper.getMainLooper();
            final boolean split = AppSP.get().isCut;
            if (!later && !split) {
                final int found = placeOf(doc, bs.cfi, bs.pt, toPage);
                if (found > 0) {
                    toPage = found - 1;
                }
            }

            final boolean page1 = DocumentController.openOnPage1(base.getActivity());
            if (page1) {
                toPage = 0;
            }


            // The words the reader had at the top of the screen are looked for on the page found,
            // on a thread of its own, and brought to the top: the page alone is only where the
            // place is, and on another device's layout it may be well down that page
            final boolean find = !split && !page1
                                 && (later || TxtUtils.isNotEmpty(bs.pt));
            final String cfi = bs.cfi;
            final String pt = bs.pt;
            goToPage(toPage, bs.x, bs.y);
            // The view can take the scroll before it has laid the pages out, and it then stops
            // at the top: the book opened again for the font size stood on page 1. Once laid
            // out, the page is gone to again.
            final int opened = toPage;
            final float x = bs.x;
            final float y = bs.y;
            if (opened > 0 && getBase().getDocumentModel().getCurrentViewPageIndex() != opened) {
                LOG.d("show: on", getBase().getDocumentModel().getCurrentViewPageIndex(), "not", opened);
                getView().getView().post(() -> {
                    if (getBase().getDocumentModel().getCurrentViewPageIndex() != opened) {
                        goToPage(opened, x, y);
                    }
                });
            }
            if (find) {
                goToPlaceLater(doc, later, cfi, pt, bs.x, toPage);
            }

        }
    }

    /**
     * The 1-based page the book was left on, or -1. The exact place, when the engine that laid it
     * out can name one, is the whole answer when it resolves, so the page text is not searched on
     * top of it - that would trade an exact page for an approximate one.
     */
    private static int placeOf(final CodecDocument doc, final String cfi, final String pt, final int near) {
        if (doc == null) {
            return -1;
        }
        final int exact = TxtUtils.isNotEmpty(cfi) ? doc.findLocationPage(cfi) : -1;
        if (exact > 0) {
            return exact;
        }
        return TxtUtils.isNotEmpty(pt) ? doc.findBookmarkPage(near + 1, null, pt) : -1;
    }

    /**
     * Moves to the place found unless the reader has already moved on from the page opened at.
     * The place is taken before the book is opened at the percentage: that clears it for the page
     * opened at, and the save that follows writes that page's own.
     */
    private void goToPlaceLater(final CodecDocument doc, final boolean findPage, final String cfi, final String pt,
                                final float x, final int opened) {
        // null while the decode service is not up yet: nothing to look in (NPE in 10.2.51)
        if (doc == null || TxtUtils.isEmpty(cfi) && TxtUtils.isEmpty(pt)) {
            return;
        }
        new Thread(() -> {
            int found = findPage ? placeOf(doc, cfi, pt, opened) : -1;
            if (found <= 0) {
                found = opened + 1;
            }
            // The page found by the CFI or the page text, or a page either side of it: the words
            // were taken from the top of the screen, which can be in the page above the current one
            int page = found;
            float y = ReadingPlace.topOf(ReadingPlace.words(doc, found - 1), pt);
            for (int near : new int[]{found - 1, found + 1}) {
                if (y >= 0 || near < 1 || near > getBase().getDocumentModel().getPageCount()) {
                    continue;
                }
                y = ReadingPlace.topOf(ReadingPlace.words(doc, near - 1), pt);
                if (y >= 0) {
                    page = near;
                }
            }
            if (y < 0 && TxtUtils.isNotEmpty(pt)) {
                // Not where the percentage and the usual ten pages put it: further out
                final int wide = doc.findBookmarkPage(found, null, pt, ReadingPlace.WIDE_RANGE);
                if (wide > 0) {
                    page = wide;
                    y = ReadingPlace.topOf(ReadingPlace.words(doc, wide - 1), pt);
                    LOG.d("goToPlaceLater wide", found, "->", wide, y);
                }
            }
            if (y < 0 && page - 1 == opened) {
                return;
            }
            final int to = page - 1;
            final float top = Math.max(0f, y);
            LOG.d("goToPlaceLater", opened, "->", to, top);
            base.getActivity().runOnUiThread(() -> {
                if (getBase().getDocumentModel().getCurrentViewPageIndex() == opened) {
                    goToPage(to, x, top);
                }
            });
        }, "@T PlaceFind").start();
    }

    protected final void updatePosition(final Page page, final ViewState viewState) {
        if (page != null) {
            final PointF pos = viewState.getPositionOnPage(page);
            SettingsManager.positionChanged(pos.x, pos.y);
            // The place in words follows the scroll within a page, not only page turns
            final com.foobnix.sys.VerticalModeController dc = base != null ? base.getListener() : null;
            if (dc != null) {
                dc.onPositionMoved();
            }
        }
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.core.events.ZoomListener#zoomChanged(float, float,
     * boolean)
     */
    @Override
    public final void zoomChanged(final float oldZoom, final float newZoom, final boolean committed) {
        if (!isShown) {
            return;
        }

        inZoom.set(!committed);
        EventPool.newEventZoom(this, oldZoom, newZoom, committed).process();

        if (!committed) {
            inQuickZoom.set(false);
        }
    }

    public final void quickZoom(final ActionEx action) {
        if (inZoom.get()) {
            return;
        }
        float zoomFactor = 2.0f;
        if (inQuickZoom.compareAndSet(true, false)) {
            zoomFactor = 1.0f / zoomFactor;
        } else {
            inQuickZoom.set(true);
        }
        base.getZoomModel().scaleAndCommitZoom(zoomFactor);
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#updateMemorySettings()
     */
    @Override
    public final void updateMemorySettings() {
        EventPool.newEventReset(this, null, false).process();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#recycleHiddenPages()
     */
    @Override
    public final void recycleHiddenPages() {
        final List<Bitmaps> bitmapsToRecycle = new ArrayList<Bitmaps>();
        for (final Page page : getBase().getDocumentModel().getPages()) {
            if (page.index.viewIndex < firstVisiblePage || page.index.viewIndex > lastVisiblePage) {
                page.nodes.recycleAll(bitmapsToRecycle, true);
            }
        }
        BitmapManager.release(bitmapsToRecycle);
    }

    public final int getScrollX() {
        return getView().getScrollX();
    }

    public final int getWidth() {
        return getView().getWidth();
    }

    public final int getScrollY() {
        return getView().getScrollY();
    }

    public final int getHeight() {
        return getView().getHeight();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#onTouchEvent(android.view.MotionEvent)
     */
    @Override
    public final boolean onTouchEvent(final MotionEvent ev) {
        for (final IGestureDetector d : getGestureDetectors()) {
            if (d.enabled() && d.onTouchEvent(ev)) {
                return true;
            }
        }

        return false;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#onLayoutChanged(boolean,
     * boolean, android.graphics.Rect, android.graphics.Rect)
     */
    @Override
    public boolean onLayoutChanged(final boolean layoutChanged) {
        if (layoutChanged) {
            if (isShown) {
                EventPool.newEventReset(this, InvalidateSizeReason.LAYOUT, true).process();
                return true;
            }
        }
        return false;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#toggleRenderingEffects()
     */
    @Override
    public final void toggleRenderingEffects() {
        EventPool.newEventReset(this, null, true).process();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#invalidateScroll()
     */
    @Override
    public final void invalidateScroll() {
        if (!isShown) {
            return;
        }
        getView().invalidateScroll();
    }

    /**
     * Sets the page align flag.
     *
     * @param align the new flag indicating align
     */
    @Override
    public final void setAlign(final PageAlign align) {
        EventPool.newEventReset(this, InvalidateSizeReason.PAGE_ALIGN, false).process();
    }

    /**
     * Checks if view is initialized.
     *
     * @return true, if is initialized
     */
    protected final boolean isShown() {
        return isShown;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#getFirstVisiblePage()
     */
    @Override
    public final int getFirstVisiblePage() {
        return firstVisiblePage;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#getLastVisiblePage()
     */
    @Override
    public final int getLastVisiblePage() {
        return lastVisiblePage;
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#redrawView()
     */
    @Override
    public final void redrawView() {
        getView().redrawView(new ViewState(this));
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.ui.viewer.IViewController#redrawView(org.ebookdroid.core.ViewState)
     */
    @Override
    public final void redrawView(final ViewState viewState) {
        getView().redrawView(viewState);
    }

    @Override
    public void clearSelectedText() {
        for (final Page page : model.getPages()) {
            page.selectedText.clear();
        }
        redrawView();
    }

    public final String processLongTap(boolean single, final MotionEvent e1, final MotionEvent e2, boolean draw) {
        if (e1 != null) {
            xLong = e1.getX();
            yLong = e1.getY();
        }

        float x2 = e2.getX();
        float y2 = e2.getY();

        final float zoom = base.getZoomModel().getZoom();

        final RectF tapRect = new RectF(xLong, yLong, x2, y2);
        if (yLong > y2) {
            tapRect.sort();
        }
        tapRect.offset(getScrollX(), getScrollY());

        StringBuilder build = new StringBuilder();

        boolean isHyphenWorld = false;

        LOG.d("Add Word page", "----", firstVisiblePage, lastVisiblePage + 1);
        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            if (draw)
                page.selectedText.clear();
            LOG.d("Add Word page", page.hashCode());
            final RectF bounds = page.getBounds(zoom);
            TextWord prevWord = null;
            if (RectF.intersects(bounds, tapRect)) {
                if (LengthUtils.isNotEmpty(page.texts)) {

                    for (final TextWord[] lines : page.texts) {
                        final TextWord current[] = lines;
                        for (final TextWord line : current) {
                            if (!BookCSS.get().isTextFormat() && (line.left < 0 || line.top < 0)) {
                                continue;
                            }
                            RectF wordRect = page.getPageRegion(bounds, line);
                            if (wordRect == null) {
                                continue;
                            }

                            if (isHyphenWorld || (single && RectF.intersects(wordRect, tapRect))) {
                                if (prevWord != null && prevWord.w.endsWith("-") && !isHyphenWorld) {
                                    build.append(prevWord.w.replace("-", ""));
                                    if (draw)
                                        page.selectedText.add(prevWord);
                                }

                                build.append(line.w + " ");

                                if (!isHyphenWorld) {
                                    if (draw)
                                        page.selectedText.add(line);
                                }

                                LOG.d("Add Word", line.w);

                                if (isHyphenWorld && TxtUtils.isNotEmpty(line.w)) {
                                    if (draw)
                                        page.selectedText.add(line);
                                    isHyphenWorld = false;
                                }

                                if (line.w.endsWith("-")) {
                                    isHyphenWorld = true;
                                }

                                // get links
                                if (LengthUtils.isNotEmpty(page.links)) {
                                    for (final PageLink link : page.links) {
                                        final RectF linkRect = page.getLinkSourceRect(bounds, link);
                                        if (linkRect == null) {
                                            continue;
                                        }

                                        if (RectF.intersects(linkRect, wordRect)) {
                                            TempHolder.get().linkPage = link.targetPage;
                                        }
                                    }
                                }

                            } else if (!single) {
                                if (y2 > yLong) {
                                    if (wordRect.top < tapRect.top && wordRect.bottom > tapRect.top && wordRect.right > tapRect.left) {
                                        if (draw)
                                            page.selectedText.add(line);
                                        build.append(line.w + TxtUtils.space());

                                        LOG.d("Add Word", line.w);
                                    } else if (wordRect.top < tapRect.bottom && wordRect.bottom > tapRect.bottom && wordRect.left < tapRect.right) {
                                        if (draw)
                                            page.selectedText.add(line);
                                        build.append(line.w + TxtUtils.space());

                                        LOG.d("Add Word", line.w);
                                    } else if (wordRect.top > tapRect.top && wordRect.bottom < tapRect.bottom) {
                                        if (draw)
                                            page.selectedText.add(line);
                                        build.append(line.w + TxtUtils.space());

                                        LOG.d("Add Word", line.w);
                                    }

                                } else if (RectF.intersects(wordRect, tapRect)) {
                                    if (draw)
                                        page.selectedText.add(line);
                                    if (AppState.get().selectingByLetters) {
                                        build.append(line.w);
                                    } else {
                                        build.append(line.w.trim() + " ");
                                    }

                                    LOG.d("Add Word", line.w);
                                }
                            }
                            if (TxtUtils.isNotEmpty(line.w)) {
                                prevWord = line;
                            }
                        }
                        String k;
                        if (AppState.get().selectingByLetters && current.length >= 2 && !(k = current[current.length - 1].getWord()).equals(" ") && !k.equals("-")) {
                            build.append(" ");
                        }
                    }

                }

            }

        }
        if (build.length() > 0) {
            redrawView();

            String txt = build.toString();
            try {
                if (txt.endsWith("- ")) {
                    TextWord[][] texts = model.getPageByDocIndex(firstVisiblePage + 1).texts;
                    if (texts[0].length > 1) {
                        txt += texts[0][1].w;
                    } else {
                        txt += texts[0][0].w;
                    }
                }
            } catch (Exception e) {
                LOG.e(e);
            }

            String filterString = TxtUtils.filterString(txt);
            LOG.d("Add Word SELECT-TEXT", filterString);
            LOG.d("Add Word SELECT-TEXT-ACTION");

            return filterString;
        }

        return null;

    }

    public final boolean processTap(final TouchManager.Touch type, final MotionEvent e) {
        final float x = e.getX();
        final float y = e.getY();

        if (type == Touch.SingleTap) {
            if (processLinkTap(x, y)) {
                return true;
            }
        }

        return processActionTap(type, x, y);
    }

    protected boolean processActionTap(final TouchManager.Touch type, final float x, final float y) {
        // final Integer actionId = TouchManager.getAction(type, x, y,
        // getWidth(), getHeight());
        final Integer actionId = null;
        final ActionEx action = actionId != null ? getOrCreateAction(actionId) : null;
        if (action != null && action.getMethod().isValid()) {
            action.run();
            return true;
        }
        return false;
    }

    public void selectAnnotation(Annotation annotation) {
        if (annotation == null) {
            for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
                page.selectionAnnotion = null;
            }
            base.getDocumentController().redrawView();
            return;
        }
        Page pageByDocIndex = base.getDocumentModel().getPageByDocIndex(annotation.getPage() - 1);
        pageByDocIndex.selectionAnnotion = annotation;
        base.getDocumentController().redrawView();
    }

    /** Where an annotation stands on screen, or null when its page is not laid out. */
    public final RectF annotationOnScreen(final Annotation annotation) {
        final Page page = base.getDocumentModel().getPageByDocIndex(annotation.getPage() - 1);
        if (page == null) {
            return null;
        }
        final RectF rect = page.getPageRegion(page.getBounds(base.getZoomModel().getZoom()), new RectF(annotation));
        if (rect != null) {
            rect.offset(-getScrollX(), -getScrollY());
        }
        return rect;
    }

    /** The annotations a box on screen reaches, each with where it stands on screen. */
    public final List<Pair<Annotation, RectF>> annotationsIn(final RectF screen) {
        final List<Pair<Annotation, RectF>> found = new ArrayList<>();
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(screen);
        rect.offset(getScrollX(), getScrollY());
        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (!RectF.intersects(bounds, rect) || page.annotations == null) {
                continue;
            }
            for (final Annotation a : page.annotations) {
                if (!com.foobnix.pdf.info.wrapper.DocumentController.isPickable(a)) {
                    continue;
                }
                final RectF onScreen = page.getPageRegion(bounds, new RectF(a));
                if (onScreen != null && RectF.intersects(onScreen, rect)) {
                    onScreen.offset(-getScrollX(), -getScrollY());
                    found.add(new Pair<>(a, onScreen));
                }
            }
        }
        return found;
    }

    /** The drawing under a point on screen, or null; links and notes are passed over. */
    public final Annotation drawingAt(final float x, final float y) {
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());
        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (!RectF.intersects(bounds, rect) || page.annotations == null) {
                continue;
            }
            // The last one drawn first: where drawings overlap, it is the one on top
            for (int i = page.annotations.size() - 1; i >= 0; i--) {
                final Annotation a = page.annotations.get(i);
                final RectF onScreen = page.getPageRegion(bounds, new RectF(a));
                if (a.type.isDrawing() && onScreen != null && RectF.intersects(onScreen, rect)) {
                    return a;
                }
            }
        }
        return null;
    }

    public final Annotation isAnnotationTap(final float x, final float y) {

        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());

        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (RectF.intersects(bounds, rect)) {
                if (page.annotations == null) {
                    continue;
                }
                for (Annotation a : page.annotations) {
                    if (a.type == AnnotationType.LINK || a.type == AnnotationType.POPUP
                            || a.type == AnnotationType.WIDGET) {
                        // PDFium lists a page's links with its annotations: a tap on one goes to
                        // the link, not to the drawing panel
                        continue;
                    }
                    RectF wordRect = page.getPageRegion(bounds, new RectF(a));
                    if (wordRect == null) {
                        continue;
                    }
                    boolean intersects = RectF.intersects(wordRect, rect);
                    LOG.d("Annotation", wordRect, rect, intersects);
                    if (intersects) {
                        LOG.d("Intersects with Annotation", a);
                        return a;
                    }
                }
            }
        }
        return null;

    }

    /**
     * The mark of Librera's own under a tap, with the page it is on, or null.
     *
     * The same walk as {@link #isAnnotationTap}, over the marks Librera keeps rather than the
     * ones inside the document, so the eraser works the same for either.
     */
    public final Pair<Page, AnnotationsFinder.Drawn> isMarkTap(final float x, final float y) {
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());

        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (!RectF.intersects(bounds, rect) || LengthUtils.isEmpty(page.marks)) {
                continue;
            }
            for (AnnotationsFinder.Drawn mark : page.marks) {
                for (RectF normalized : mark.rects) {
                    final RectF onScreen = page.getPageRegion(bounds, new RectF(normalized));
                    if (onScreen != null && RectF.intersects(onScreen, rect)) {
                        return new Pair<Page, AnnotationsFinder.Drawn>(page, mark);
                    }
                }
            }
        }
        return null;
    }

    protected final boolean processLinkTap(final float x, final float y) {
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());

        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (RectF.intersects(bounds, rect)) {
                if (LengthUtils.isNotEmpty(page.links)) {
                    for (final PageLink link : page.links) {
                        if (processLinkTap(page, link, bounds, rect)) {
                            return true;
                        }
                    }
                }
                return false;
            }
        }
        return false;
    }

    /** Whether a link to a page of the book is under the point. */
    public boolean isInternalLinkTap(final float x, final float y) {
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());
        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (!RectF.intersects(bounds, rect) || LengthUtils.isEmpty(page.links)) {
                continue;
            }
            for (final PageLink link : page.links) {
                final RectF linkRect = link == null || link.url != null ? null : page.getLinkSourceRect(bounds, link);
                if (linkRect != null && RectF.intersects(linkRect, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    public int getLinkPage(final float x, final float y) {
        final float zoom = base.getZoomModel().getZoom();
        final RectF rect = new RectF(x, y, x, y);
        rect.offset(getScrollX(), getScrollY());

        for (final Page page : model.getPages(firstVisiblePage, lastVisiblePage + 1)) {
            final RectF bounds = page.getBounds(zoom);
            if (RectF.intersects(bounds, rect)) {
                if (LengthUtils.isNotEmpty(page.links)) {
                    for (final PageLink link : page.links) {
                        final RectF linkRect = page.getLinkSourceRect(bounds, link);

                        if (linkRect == null || !RectF.intersects(linkRect, rect)) {
                            return -1;
                        }

                        // if (link != null && link.url != null &&
                        // link.url.startsWith("http")) {
                        // openUrl(link.url);
                        // return true;
                        // }

                        if (link != null) {
                            return link.targetPage;
                        }

                    }
                }
                return -1;
            }
        }
        return -1;
    }

    protected final boolean processLinkTap(final Page page, final PageLink link, final RectF pageBounds, final RectF tapRect) {

        LOG.d("TEST", "processLinkTap");

        final RectF linkRect = page.getLinkSourceRect(pageBounds, link);

        if (linkRect == null || !RectF.intersects(linkRect, tapRect)) {
            return false;
        }

        if (link != null && link.url != null) {
            AlertDialogs.openUrl(base.getActivity(), link.url);
            return true;
        }

        if (link != null) {
            goToLink(link.targetPage, link.targetRect, true);
        }
        return true;
    }

    @Override
    public ViewState goToLink(final int pageDocIndex, final RectF targetRect, final boolean addToHistory) {
        if (pageDocIndex >= 0) {
            Page target = model.getPageByDocIndex(pageDocIndex);
            if (target == null) {
                return null;
            }
            float offsetX = 0;
            float offsetY = 0;
            if (targetRect != null) {
                offsetX = targetRect.left;
                offsetY = targetRect.top;
                if (target.type == PageType.LEFT_PAGE && offsetX >= 0.5f) {
                    target = model.getPageObject(target.index.viewIndex + 1);
                    offsetX -= 0.5f;
                }
            }
            if (target != null) {
                return base.jumpToPage(target.index.viewIndex, offsetX, offsetY, addToHistory);
            }
        }
        return null;
    }

    protected class GestureListener extends SimpleOnGestureListener implements IMultiTouchListener {

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onDoubleTap(android.view.MotionEvent)
         */
        @Override
        public boolean onDoubleTap(final MotionEvent e) {
            return processTap(TouchManager.Touch.DoubleTap, e);
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onDown(android.view.MotionEvent)
         */
        @Override
        public boolean onDown(final MotionEvent e) {
            getView().forceFinishScroll();
            return true;
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onFling(android.view.MotionEvent,
         * android.view.MotionEvent, float, float)
         */
        @Override
        public boolean onFling(final MotionEvent e1, final MotionEvent e2, final float vX, final float vY) {
            final Rect l = getScrollLimits();
            float x = vX, y = vY;
            if (Math.abs(vX / vY) < 0.5) {
                x = 0;
            }
            if (Math.abs(vY / vX) < 0.5) {
                y = 0;
            }
            getView().startFling(x, y, l);
            getView().redrawView();
            return true;
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onScroll(android.view.MotionEvent,
         * android.view.MotionEvent, float, float)
         */
        @Override
        public boolean onScroll(final MotionEvent e1, final MotionEvent e2, final float distanceX, final float distanceY) {
            float x = distanceX, y = distanceY;
            if (Math.abs(distanceX / distanceY) < 0.5) {
                x = 0;
            }
            if (Math.abs(distanceY / distanceX) < 0.5) {
                y = 0;
            }
            getView().scrollBy((int) x, (int) y);
            return true;
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onSingleTapUp(android.view.MotionEvent)
         */
        @Override
        public boolean onSingleTapUp(final MotionEvent e) {
            return true;
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onSingleTapConfirmed(android.view.MotionEvent)
         */
        @Override
        public boolean onSingleTapConfirmed(final MotionEvent e) {
            return processTap(TouchManager.Touch.SingleTap, e);
        }

        /**
         * {@inheritDoc}
         *
         * @see android.view.GestureDetector.SimpleOnGestureListener#onLongPress(android.view.MotionEvent)
         */
        @Override
        public void onLongPress(final MotionEvent e) {
            // LongTap operation cause side-effects
            // processTap(TouchManager.Touch.LongTap, e);
        }


        @Override
        public void onTwoFingerPinch(final MotionEvent e, final float oldDistance, final float newDistance) {
            final float factor = (float) Math.sqrt(newDistance / oldDistance);
            base.getZoomModel().scaleZoom(factor);
        }


        @Override
        public void onTwoFingerPinchEnd(final MotionEvent e) {
            base.getZoomModel().commit();
        }


        @Override
        public void onTwoFingerTap(final MotionEvent e) {
            processTap(TouchManager.Touch.TwoFingerTap, e);
        }
    }

}
