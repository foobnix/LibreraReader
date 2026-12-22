package com.foobnix.sys;

import android.content.Context;
import android.graphics.Rect;
import android.view.GestureDetector.SimpleOnGestureListener;
import android.util.Pair;
import android.view.MotionEvent;
import android.widget.Toast;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.Vibro;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.search.activity.msg.MessageEditMark;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.model.AnnotationType;
import com.foobnix.pdf.info.view.BrightnessHelper;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.search.activity.msg.MessagePageXY;

import org.ebookdroid.BookType;
import org.ebookdroid.common.touch.IGestureDetector;
import org.ebookdroid.common.touch.IMultiTouchListener;
import org.ebookdroid.common.touch.TouchManager;
import org.ebookdroid.core.AbstractViewController;
import org.ebookdroid.core.Page;
import org.ebookdroid.core.codec.Annotation;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;

public class AdvGuestureDetector extends SimpleOnGestureListener implements IMultiTouchListener {

    private final AbstractViewController avc;
    private final DocumentController docCtrl;
    private boolean isTextFormat;

    private boolean isLongMovement = false;

    ClickUtils clickUtils;
    BrightnessHelper brightnessHelper;

    public AdvGuestureDetector(final AbstractViewController avc, final DocumentController listener) {
        this.avc = avc;

        this.docCtrl = listener;
        try {
            String path = avc.base.getListener().getCurrentBook().getPath();
            isTextFormat = ExtUtils.isTextFomat(path) && !BookType.TXT.is(path);
        } catch (Exception e) {
            LOG.e(e);
        }

        contex = avc.getView().getView().getContext();

        clickUtils = new ClickUtils();
        updateBorders();
        brightnessHelper = new BrightnessHelper(contex);
        EventBus.getDefault().register(this);
    }

    public void updateBorders() {
        clickUtils.initMusician();
    }

    long time2 = 0;

    public IGestureDetector innerDetector = new IGestureDetector() {

        float x, y;
        float xInit, yInit;

        @Override
        public boolean onTouchEvent(MotionEvent ev) {


            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                x = ev.getX();
                y = ev.getY();
                xInit = ev.getX();
                yInit = ev.getY();
            }
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                if (isLongMovement) {
                    if (TxtUtils.isNotEmpty(AppState.get().selectedText)) {
                        docCtrl.onLongPress(ev);
                    }
                }
                isLongMovement = false;
            }
            int delta = Dips.DP_5;
            if (isLongMovement && (Math.abs(y - ev.getY()) > delta || Math.abs(x - ev.getX()) > delta)) {
                long d = System.currentTimeMillis() - time2;
                if (d > 150) {
                    time2 = System.currentTimeMillis();
                    AppState.get().selectedText = avc.processLongTap(false, null, ev, true);
                    time2 = System.currentTimeMillis();
                }
                x = ev.getX();
                y = ev.getY();

                if (TxtUtils.isNotEmpty(AppState.get().selectedText)) {
                    EventBus.getDefault().post(new MessagePageXY(MessagePageXY.TYPE_SHOW, -1, xInit, yInit, x, y));
                }

            }
            return false;
        }

        @Override
        public boolean enabled() {
            return true;
        }
    };

    /**
     * {@inheritDoc}
     *
     * @see android.view.GestureDetector.SimpleOnGestureListener#onDoubleTap(android.view.MotionEvent)
     */
    @Override
    public boolean onDoubleTap(final MotionEvent e) {
        if (clickUtils.isClickCenter(e.getX(), e.getY())) {
            docCtrl.onDoubleTap((int) e.getX(), (int) e.getY());
            // listener.onZoomInc();
            return true;
        }
        // Two quick taps at an edge are two turns: the second comes as a double tap and not as a
        // tap of its own, so it would be lost - every other tap when the screen is turned a
        // little at a time and tapped quickly
        if (AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) {
            return true;
        }
        updateBorders();
        if (clickUtils.isClickRight(e.getX(), e.getY())) {
            docCtrl.onRightPress();
        } else if (clickUtils.isClickLeft(e.getX(), e.getY())) {
            docCtrl.onLeftPress();
        } else if (clickUtils.isClickTop(e.getX(), e.getY())) {
            docCtrl.onTopPress();
        } else if (clickUtils.isClickBottom(e.getX(), e.getY())) {
            docCtrl.onBottomPress();
        }
        return true;
    }

    private boolean isScrollFinished = true;
    private Context contex;

    @Override
    public boolean onDown(final MotionEvent e) {
        clearPending();
        EventBus.getDefault().post(new MessagePageXY(MessagePageXY.TYPE_HIDE));
        isScrollFinished = avc.getView().getScroller().isFinished();
        if (!isScrollFinished) {
            avc.getView().getScroller().forceFinished(true);
            isScrollFinished = true;
        }

        clickUtils.initMusician();

        brightnessHelper.onActoinDown(e.getX(), e.getY());

        return true;
    }

    Annotation annotation;

    @Override
    public boolean onSingleTapConfirmed(final MotionEvent e) {
        // if (isScrollFinished) {

        if (alowConfirm && clickUtils.isClickCenter(e.getX(), e.getY())) {
            docCtrl.onSingleTap();
        }
        // }
        return true;
    }

    boolean alowConfirm = false;

    @Override
    public boolean onSingleTapUp(final MotionEvent e) {
        updateBorders();
        if (AppState.get().editWith != AppState.EDIT_DELETE && docCtrl.closeDialogs()) {
            alowConfirm = false;
            return true;
        }

        if (!(AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) && !AppState.get().isIgnoreAnnotatations || AppState.get().editWith == AppState.EDIT_DELETE) {
            alowConfirm = false;
            // A drawing ahead of anything else under the tap: a page can carry a link over all of it
            Annotation annotation2 = avc.drawingAt(e.getX(), e.getY());
            if (annotation2 == null) {
                annotation2 = avc.isAnnotationTap(e.getX(), e.getY());
            }

            if (annotation2 == null && AppState.get().editWith == AppState.EDIT_DELETE) {
                // Librera's own marks, which every format can have - the eraser removes one the
                // same way it removes an annotation written into a PDF
                final Pair<Page, AnnotationsFinder.Drawn> mark = avc.isMarkTap(e.getX(), e.getY());
                if (mark != null) {
                    docCtrl.removeAnnotation(mark.second.annotation);
                    final java.util.List<AnnotationsFinder.Drawn> marks =
                            new java.util.ArrayList<AnnotationsFinder.Drawn>(mark.first.marks);
                    marks.remove(mark.second);
                    mark.first.marks = marks;
                    avc.toggleRenderingEffects();
                    return true;
                }
            }

            if (annotation2 == null && annotation != null) {
                annotation = null;
                docCtrl.selectedAnnotation = null;
                avc.selectAnnotation(null);
                return true;
            }

            if (annotation2 == null) {
                final Pair<Page, AnnotationsFinder.Drawn> mark = avc.isMarkTap(e.getX(), e.getY());
                if (mark != null) {
                    EventBus.getDefault().post(new MessageEditMark(mark.second.annotation,
                            avc::toggleRenderingEffects, () -> {
                                final java.util.List<AnnotationsFinder.Drawn> marks =
                                        new java.util.ArrayList<AnnotationsFinder.Drawn>(mark.first.marks);
                                marks.remove(mark.second);
                                mark.first.marks = marks;
                                avc.toggleRenderingEffects();
                            }));
                    return true;
                }
            }
            annotation = annotation2;

            if (annotation != null) {
                avc.selectAnnotation(annotation);
                if (AppState.get().editWith == AppState.EDIT_DELETE) {
                    docCtrl.onAnnotationTap(annotation.getPageHandler(), annotation.getPage(), annotation.getIndex());
                    avc.selectAnnotation(null);
                    annotation = null;
                } else {
                    if (annotation.type == AnnotationType.TEXT) {
                        docCtrl.showAnnotation(annotation);
                    } else {
                        // Picked out, so the drawing panel opening for it offers to erase it
                        docCtrl.selectedAnnotation = annotation;
                        docCtrl.showEditDialogIfNeed();
                    }
                }
                return true;
            }

            if (isTextFormat) {
                if (!TempHolder.isSeaching) {
                    String text = avc.processLongTap(true, e, e, false);
                    if (TxtUtils.isFooterNote(text)) {
                        AppState.get().selectedText = text;
                        avc.processLongTap(true, e, e, true);
                        docCtrl.onLongPress(e);
                        return false;
                    }
                    // A reference without brackets: only a link in the book tells it from a number
                    final String note = avc.isInternalLinkTap(e.getX(), e.getY()) ? docCtrl.getTappedNote(text) : null;
                    if (note != null) {
                        avc.processLongTap(true, e, e, true);
                        AppState.get().selectedText = note;
                        docCtrl.onLongPress(e);
                        return false;
                    }
                    if (TxtUtils.isNotEmpty(text)) {
                        docCtrl.clearSelectedText();
                        // docCtrl.closeFooterNotesDialog();
                        AppState.get().selectedText = null;
                        EventBus.getDefault().post(new MessagePageXY(MessagePageXY.TYPE_HIDE));

                    }
                }
            }

        }
        if (!(AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN)) {
            boolean processTap = avc.processTap(TouchManager.Touch.SingleTap, e);
            if (processTap) {
                return false;
            }
        }

        if (clickUtils.isClickRight(e.getX(), e.getY())) {
            docCtrl.onRightPress();

        } else if (clickUtils.isClickLeft(e.getX(), e.getY())) {
            docCtrl.onLeftPress();

        } else if (clickUtils.isClickTop(e.getX(), e.getY())) {
            docCtrl.onTopPress();

        } else if (clickUtils.isClickBottom(e.getX(), e.getY())) {
            docCtrl.onBottomPress();

        } else if (clickUtils.isClickCenter(e.getX(), e.getY())) {
            if (AppState.get().doubleClickAction1 == AppState.DOUBLE_CLICK_NOTHING) {
                // No double tap to wait for: the panels come at once, not once the system has
                // ruled one out (300 ms)
                alowConfirm = false;
                docCtrl.onSingleTap();
                return true;
            }
            alowConfirm = true;
            return false;
        }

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
        try {

            if (AppState.get().isBrightnessEnable && e1.getX() < BrightnessHelper.BRIGHTNESS_WIDTH) {
                return false;
            }

            if (AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) {
                return false;
            }
            applyPending(); // the fling goes on from where the fingers left the page
            final Rect l = avc.getScrollLimits();
            float x = vX, y = vY;
            if (Math.abs(vX / vY) < 0.5) {
                x = 0;
            }
            if (Math.abs(vY / vX) < 0.5) {
                y = 0;
            }
            if (isNoLock()) {
                avc.getView().startFling(x, y, l);
                avc.getView().redrawView();
            } else {
                avc.getView().startFling(0, y, l);
                avc.getView().redrawView();

            }

            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * {@inheritDoc}
     *
     * @see android.view.GestureDetector.SimpleOnGestureListener#onScroll(android.view.MotionEvent,
     * android.view.MotionEvent, float, float)
     */
    // Moves and zoom waiting for the next frame. Touch events come faster than frames on some
    // screens and slower on others; each frame applies, once, all that came since the last one.
    // A timer instead (10 ms for a move, 25 ms for a zoom) skipped frames at random, and the
    // whole pixels it scrolled by dropped the fractions of every move.
    private float pendingDx, pendingDy;
    private float pendingZoom = 1f;
    private float zoomFocusX, zoomFocusY;
    private boolean framePosted;
    private final Runnable applyFrame = this::applyPending;

    private void postFrame() {
        if (!framePosted) {
            framePosted = true;
            avc.getView().getView().postOnAnimation(applyFrame);
        }
    }

    private void applyPending() {
        framePosted = false;
        if (pendingZoom != 1f) {
            final float factor = pendingZoom;
            pendingZoom = 1f;
            avc.getView().setZoomFocus(zoomFocusX, zoomFocusY);
            try {
                avc.base.getZoomModel().scaleZoom(factor);
            } finally {
                avc.getView().setZoomFocus(Float.NaN, Float.NaN);
            }
        }
        final int dx = (int) pendingDx;
        final int dy = (int) pendingDy;
        if (dx != 0 || dy != 0) {
            // the fractions stay for the next frame
            pendingDx -= dx;
            pendingDy -= dy;
            avc.getView().scrollBy(dx, dy);
        }
    }

    private void clearPending() {
        pendingDx = pendingDy = 0;
        pendingZoom = 1f;
    }

    @Override
    public boolean onScroll(final MotionEvent e1, final MotionEvent e2, final float distanceX, final float distanceY) {
        if (docCtrl.checkReadingTimer()) {
            return true;
        }
        if (brightnessHelper.onActionMove(e2)) {
            return true;
        }
        if (isNoLock() || (e2.getPointerCount() == 2 && !(AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) && AppState.get().isZoomInOutWithLock)) {
            pendingDx += distanceX;
        }
        pendingDy += distanceY;
        postFrame();
        return true;
    }

    private boolean isNoLock() {
        return !AppSP.get().isLocked;
    }

    /**
     * {@inheritDoc}
     *
     * @see android.view.GestureDetector.SimpleOnGestureListener#onLongPress(android.view.MotionEvent)
     */
    @Override
    public void onLongPress(final MotionEvent e) {
        LOG.d("ADV-onLongPress");
        if (!AppState.get().isAllowTextSelection) {
            Toast.makeText(LibreraApp.context, R.string.text_highlight_mode_is_disable, Toast.LENGTH_LONG).show();
            return;
        }
        if(AppState.get().isCropNotification) {
            Vibro.vibrate();
        }
        // Cropping no longer blocks selection: Page.getPageRegion() maps word rectangles from
        // full-page space into the cropped page. Splitting pages (isCut) still has no such
        // mapping, so it stays unsupported.
        if (AppSP.get().isCut) {
            if(AppState.get().isCropNotification) {
                Toast.makeText(LibreraApp.context, R.string.the_page_is_clipped_the_text_selection_does_not_work,
                             Toast.LENGTH_LONG)
                     .show();
            }
            return;
        }

        isLongMovement = true;

        AppState.get().selectedText = avc.processLongTap(true, e, e, true);
    }

    @Subscribe
    public void onSelectTextByAnchors(MessagePageXY event) {
        if (MessagePageXY.TYPE_SELECT_TEXT == event.getType()) {

            float x = event.getX() - Dips.DP_36;
            float y = event.getY() - Dips.DP_36 / 2;

            MotionEvent e1 = MotionEvent.obtain(0, 0, 0, x, y, 0);
            MotionEvent e2 = MotionEvent.obtain(0, 0, 0, event.getX1(), event.getY1(), 0);
            AppState.get().selectedText = avc.processLongTap(false, e1, e2, true);
        }

    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.common.touch.IMultiTouchListener#onTwoFingerPinch(float,
     * float)
     */

    @Override
    public void onTwoFingerPinch(final MotionEvent e, final float oldDistance, final float newDistance) {
        LOG.d("onTwoFingerPinch", oldDistance, newDistance);
        if (AppSP.get().isLocked) {
            if (AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) {
                return;
            }
            if (!AppState.get().isZoomInOutWithLock) {
                return;
            }
        }

        if (oldDistance <= 0 || newDistance <= 0) {
            return;
        }
        // As far as the fingers spread: the page stays under both of them. The square root of it
        // zoomed half as much, and the page slid from under the fingers.
        pendingZoom *= newDistance / oldDistance;
        // e is the middle of the fingers
        zoomFocusX = e.getX();
        zoomFocusY = e.getY();
        postFrame();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.common.touch.IMultiTouchListener#onTwoFingerPinchEnd()
     */
    @Override
    public void onTwoFingerPinchEnd(final MotionEvent e) {
        if (AppSP.get().isLocked) {
            if (AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN) {
                return;
            }
            if (!AppState.get().isZoomInOutWithLock) {
                return;
            }
        }

        applyPending(); // the last step before the zoom is committed
        avc.base.getZoomModel().commit();
    }

    /**
     * {@inheritDoc}
     *
     * @see org.ebookdroid.common.touch.IMultiTouchListener#onTwoFingerTap()
     */
    @Override
    public void onTwoFingerTap(final MotionEvent e) {
        if (isScrollFinished && clickUtils.isClickCenter(e.getX(), e.getY()) && avc.getView().getScroller().isFinished()) {
            docCtrl.onSingleTap();
        }
    }

}
