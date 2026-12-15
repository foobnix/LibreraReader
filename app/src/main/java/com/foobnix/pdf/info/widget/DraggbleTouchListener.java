package com.foobnix.pdf.info.widget;

import android.graphics.PointF;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnTouchListener;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.pdf.info.view.AnchorHelper;
import com.foobnix.pdf.info.view.DragingPopup;

public class DraggbleTouchListener implements OnTouchListener {
    PointF initLatout = new PointF();
    PointF initPoint = new PointF();
    private int width;
    private int heigh;
    private int sWidth;
    private int sHeigh;
    private View anchor;
    private View root;
    private DragingPopup popup;
    private OnClickListener onClickListener;

    public DraggbleTouchListener(View anchor, DragingPopup popup, OnClickListener onClickListener) {
        this.anchor = anchor;
        this.popup = popup;
        this.onClickListener = onClickListener;
        this.root = (View) anchor.getParent();
    }

    public DraggbleTouchListener(View anchor, DragingPopup popup) {
        this.anchor = anchor;
        this.popup = popup;
        this.root = (View) anchor.getParent();
    }

    public DraggbleTouchListener(View anchor, View root) {
        this.anchor = anchor;
        this.root = root;
        anchor.setOnTouchListener(this);
    }

    long time1;
    /** Whether the finger has moved far enough to drag; a dialog waits for it, see ACTION_MOVE. */
    private boolean dragging;

    private Runnable onEventDetected;

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        LOG.d("DraggbleTouchListener", event);
        if (onEventDetected != null) {
            onEventDetected.run();
        }
        if (anchor == null || root == null) {
            LOG.d("anchor or root is null");
            return false;
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            width = anchor.getWidth();
            heigh = anchor.getHeight();

            sWidth = root.getWidth();
            sHeigh = root.getHeight();

            initLatout.x = anchor.getX();
            initLatout.y = anchor.getY();

            initPoint.x = event.getRawX();
            initPoint.y = event.getRawY();

            // A double tap on a dialog's title is the dialog's own: DragingPopup.toggleSize
            dragging = popup == null;
        }

        if (event.getAction() == MotionEvent.ACTION_MOVE) {
            float dx = event.getRawX() - initPoint.x;
            float dy = event.getRawY() - initPoint.y;
            if (!dragging) {
                // A dialog is moved only once the finger really drags it. The double tap that
                // resizes it trembles too, and it comes before the new size is laid out: kept
                // to the old size, the dialog was pushed into the top left corner.
                if (Math.abs(dx) + Math.abs(dy) <= Dips.dpToPx(10)) {
                    return true;
                }
                dragging = true;
                width = anchor.getWidth();
                heigh = anchor.getHeight();
                sWidth = root.getWidth();
                sHeigh = root.getHeight();
                initLatout.x = anchor.getX();
                initLatout.y = anchor.getY();
            }
            float x = initLatout.x + dx;

            if (x < 0) {
                x = 0;
            }
            if (x > sWidth - width) {
                x = sWidth - width;
            }

            float y = initLatout.y + dy;
            if (y < 0) {
                y = 0;
            }
            if (y > sHeigh - heigh) {
                y = sHeigh - heigh;
            }

            AnchorHelper.setXY(anchor, x, y);

            // A dialog that fills the screen is made smaller as it is dragged, to stay draggable
            if (popup != null) {
                if (heigh > Dips.screenHeight() - Dips.DP_25) {
                    popup.getView().getLayoutParams().height = Dips.screenHeight() - Dips.DP_25;
                    popup.getView().requestLayout();
                }

                if (width > Dips.screenWidth() - Dips.DP_25) {
                    popup.getView().getLayoutParams().width = Dips.screenWidth() - Dips.DP_25;
                    popup.getView().requestLayout();
                }
            }

            if (onMove != null) {
                long d = System.currentTimeMillis() - time1;
                if (d > 200) {
                    time1 = System.currentTimeMillis();
                    onMove.run();
                }
            }

        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float dx = event.getRawX() - initPoint.x;
            float dy = event.getRawY() - initPoint.y;
            boolean isMove = (Math.abs(dx) + Math.abs(dy)) < Dips.dpToPx(10);
            if (onClickListener != null && isMove) {
                onClickListener.onClick(anchor);
            }
            if (onMoveFinish != null) {
                onMoveFinish.run();
            }
        }
        return true;
    }

    Runnable onMoveFinish, onMove;

    public void setOnMoveFinish(Runnable onMoveFinish) {
        this.onMoveFinish = onMoveFinish;

    }

    public void setOnMove(Runnable onMove) {
        this.onMove = onMove;

    }

    public Runnable getOnEventDetected() {
        return onEventDetected;
    }

    public void setOnEventDetected(Runnable onEventDetected) {
        this.onEventDetected = onEventDetected;
    }
}
