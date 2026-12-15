package com.foobnix.pdf.info.view;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.SharedPreferences.Editor;
import android.view.FocusFinder;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnTouchListener;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.Keyboards;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.widget.DraggbleTouchListener;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

public abstract class DragingPopup {
    protected static final String PREF = "PREF";
    private static final String DRAGGING_POPUPS = "DraggingPopups";
    static Map<String, Place> cache = new HashMap<String, Place>();
    private static int MIN_WH = Dips.dpToPx(50);
    protected String titleAction;
    protected Runnable titleRunnable;
    protected int titlePopupIcon;
    // A mark in the head that does one thing, rather than opening a menu, and what it says it does
    protected Runnable titleIconRunnable;
    protected int titleIconDescription;
    protected MyPopupMenu titlePopupMenu;
    private FrameLayout anchor;
    private View popupView;
    private MyFrameLayout popupContent;
    private LayoutInflater inflater;
    private int rootWidth;
    private int width;
    private int heigth;
    private Runnable onCloseListener;

    Runnable closeRunnable = new Runnable() {

        @Override
        public void run() {
            closeDialog();
        }
    };
    private View topHeaderLayout;

    public DragingPopup(String title, final FrameLayout anchor) {
        this(title, anchor, 250, 250);

    }

    public DragingPopup(int titleResID, final FrameLayout anchor, int width, int heigth) {
        this(anchor.getContext().getString(titleResID), anchor, width, heigth);
    }

    public DragingPopup(String title, final FrameLayout anchor, int width, int heigth) {
        Apps.accessibilityText(anchor.getContext(), anchor.getContext().getString(R.string.dialog_is_open), title);

        this.anchor = anchor;
        if (Dips.isXLargeScreen()) {
            width = (int) (width * 1.5);
            heigth = (int) (heigth * 1.5);
        }
        if (Dips.screenWidth() > Dips.screenHeight()) {
            width = (int) (width * 1.25);
        }
        this.width = width;
        this.heigth = Math.min(Dips.dpToPx(heigth), Dips.screenHeight() - Dips.dpToPx(40));

        inflater = LayoutInflater.from(anchor.getContext());

        popupView = inflater.inflate(R.layout.drag_popup, null, false);
        ImageView appLogo = (ImageView) popupView.findViewById(R.id.droid);
        appLogo.setVisibility(View.GONE);

        topHeaderLayout = popupView.findViewById(R.id.topLayout);
        TintUtil.setTintBgSimple(topHeaderLayout, 230);

        popupContent = (MyFrameLayout) popupView.findViewById(R.id.popupContent);

        TextView titleView = (TextView) popupView.findViewById(R.id.dialogTitle);
        titleView.setText(title);

        View closePopup = popupView.findViewById(R.id.closePopup);
        Apps.accessibilityButtonSize(closePopup);
        closePopup.setOnClickListener(new View.OnClickListener() {

            @Override
            public void onClick(View v) {
                closeDialog();
            }
        });


        rootWidth = ((View) anchor.getParent()).getWidth();

        postAction();
        popupContent.setOnEventDetected(new Runnable() {

            @Override
            public void run() {
                postAction();
            }
        });
    }

    public static void loadCache(final Context c) {
        try {
            cache.clear();
            SharedPreferences sp = c.getSharedPreferences(DRAGGING_POPUPS, Context.MODE_PRIVATE);

            Map<String, String> all = (Map<String, String>) sp.getAll();
            for (String key : all.keySet()) {
                cache.put(key, Place.fromString(all.get(key)));
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public static void resetCache(final Context c) {
        try {
            cache.clear();
            SharedPreferences sp = c.getSharedPreferences(DRAGGING_POPUPS, Context.MODE_PRIVATE);
            sp.edit().clear().commit();
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public static void saveCache(final Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(DRAGGING_POPUPS, Context.MODE_PRIVATE);
            Editor edit = sp.edit().clear();
            for (String key : cache.keySet()) {
                edit.putString(key, cache.get(key).toString());
            }
            edit.apply();
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    public View getView() {
        return popupView;
    }

    public void beforeCreate() {

    }

    public void postAction() {
        LOG.d("postAction");
        // anchor.getHandler().removeCallbacksAndMessages(null);
        // anchor.getHandler().postDelayed(closeRunnable, 3000);
    }

    public void initState() {
        try {
            String tag = getTAG() + Dips.screenWidth();
            if (cache.containsKey(tag)) {
                Place place = cache.get(tag);
                AnchorHelper.setXY(anchor, place.x, place.y);
                popupView.getLayoutParams().width = place.width;
                popupView.getLayoutParams().height = place.height;

                LOG.d("Anchor Load", tag, place.x, place.y, place.width, place.height);

                popupView.requestLayout();
            } else {
                defaultPlace();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** The size the dialog opens at the first time, in the middle of the screen. */
    private void defaultPlace() {
        // Centred in the window the dialog stands in, not on the display: the system's display
        // size leaves out the bars an edge-to-edge window draws under, and the dialog sat low
        final View parent = (View) anchor.getParent();
        final int parentWidth = parent != null && parent.getWidth() > 0 ? parent.getWidth() : Dips.screenWidth();
        final int parentHeight = parent != null && parent.getHeight() > 0 ? parent.getHeight() : Dips.screenHeight();
        final int w = Math.min(Dips.dpToPx(width), parentWidth);
        final int h = Math.min(heigth, parentHeight);
        AnchorHelper.setXY(anchor, (parentWidth - w) / 2, (parentHeight - h) / 2);
        popupView.getLayoutParams().width = w;
        popupView.getLayoutParams().height = h;
        popupView.requestLayout();
    }

    /**
     * A double tap on the title: the dialog fills the screen, and one that fills it already goes
     * back to its default size and place. Which of the two is told from the dialog as it is, as
     * it may have been left filling the screen when it was last closed.
     */
    private void toggleSize() {
        try {
            final View parent = (View) anchor.getParent();
            final int parentWidth = parent != null && parent.getWidth() > 0 ? parent.getWidth() : Dips.screenWidth();
            final int parentHeight = parent != null && parent.getHeight() > 0 ? parent.getHeight() : Dips.screenHeight();
            final boolean fills = popupView.getLayoutParams().width >= parentWidth &&
                                  popupView.getLayoutParams().height >= parentHeight;
            if (fills) {
                defaultPlace();
            } else {
                AnchorHelper.setXY(anchor, 0, 0);
                popupView.getLayoutParams().width = parentWidth;
                popupView.getLayoutParams().height = parentHeight;
                popupView.requestLayout();
            }
            saveLayout();
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public void requestLayout() {
        popupView.requestLayout();
    }

    public abstract View getContentView(LayoutInflater inflater);

    public DragingPopup show(String tag) {
        show(tag, false, false);
        return this;
    }

    public DragingPopup show(String tag, boolean always) {
        show(tag, always, false);
        return this;
    }

    public void realod() {
        popupContent.removeAllViews();
        popupContent.addView(getContentView(inflater));
    }

    public void setTitlePopupIcon(int icon) {
        ImageView onIconAction = (ImageView) popupView.findViewById(R.id.onIconAction);
        onIconAction.setImageResource(icon);
    }


    public DragingPopup show(String tag, boolean always, boolean update) {

        postAction();
        if (tag != null) {
            if (!always) {
                if (tag.equals(anchor.getTag())) {
                    if (anchor.getVisibility() == View.VISIBLE) {
                        anchor.setVisibility(View.GONE);
                        return this;
                    } else {
                        anchor.setVisibility(View.VISIBLE);
                        if (!update) {
                            return this;
                        }
                    }

                }
            }
            anchor.setTag(tag);
        }

        popupContent.removeAllViews();
        beforeCreate();

        TextView titleAction = popupView.findViewById(R.id.onTitleAction);

        if (this.titleAction != null) {
            titleAction.setVisibility(View.VISIBLE);
            popupView.findViewById(R.id.onTitleAction1).setVisibility(View.VISIBLE);
            titleAction.setOnClickListener(new OnClickListener() {

                @Override
                public void onClick(View v) {
                    if (titleRunnable != null) {
                        titleRunnable.run();
                    }

                }
            });
            TxtUtils.underlineTextView(titleAction);
        } else {
            titleAction.setVisibility(View.GONE);
            popupView.findViewById(R.id.onTitleAction1).setVisibility(View.GONE);
        }

        View contentView;
        try {
            contentView = getContentView(inflater);
        } catch (Exception e) {
            LOG.e(e);
            contentView = new SelectableTextView(popupView.getContext());
            ((TextView) contentView).setText(LOG.toString(e));
            ((TextView) contentView).setTextIsSelectable(true);
        }

        popupContent.addView(contentView);


        ImageView onIconAction = (ImageView) popupView.findViewById(R.id.onIconAction);
        if (titlePopupMenu == null && titleIconRunnable != null) {
            onIconAction.setVisibility(View.VISIBLE);
            onIconAction.setImageResource(titlePopupIcon);
            if (titleIconDescription != 0) {
                onIconAction.setContentDescription(onIconAction.getContext().getString(titleIconDescription));
            }
            onIconAction.setOnClickListener(v -> titleIconRunnable.run());
        } else if (titlePopupMenu == null) {
            onIconAction.setVisibility(View.GONE);
            onIconAction.setImageResource(titlePopupIcon);
        } else {
            onIconAction.setVisibility(View.VISIBLE);
            onIconAction.setOnClickListener(new OnClickListener() {

                @Override
                public void onClick(View v) {
                    titlePopupMenu.setAnchor(v);
                    titlePopupMenu.show();

                }
            });
        }

        anchor.setVisibility(View.VISIBLE);
        anchor.removeAllViews();

        TxtUtils.updateAllLinks(popupView, true);

        anchor.addView(popupView);
        final DraggbleTouchListener draggbleTouchListener = new DraggbleTouchListener(anchor, this);
        draggbleTouchListener.setOnMoveFinish(new Runnable() {

            @Override
            public void run() {
                saveLayout();
            }
        });
        draggbleTouchListener.setOnEventDetected(new Runnable() {

            @Override
            public void run() {
                postAction();
            }
        });
        topHeaderLayout.setOnTouchListener(new OnTouchListener() {

            private GestureDetector gestureDetector = new GestureDetector(topHeaderLayout.getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    toggleSize();
                    return true;
                }
            });

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                gestureDetector.onTouchEvent(event);
                return draggbleTouchListener.onTouch(v, event);
            }
        });
        initState();

        View right = popupView.findViewById(R.id.rigth);
        right.setOnTouchListener(new OnTouchListener() {
            float x, y, x2, y2;
            int w, h;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                postAction();
                if (event.getAction() == MotionEvent.ACTION_DOWN && popupView.getLayoutParams() != null) {
                    x = event.getRawX();
                    y = event.getRawY();
                    w = popupView.getLayoutParams().width;
                    h = popupView.getLayoutParams().height;
                    x2 = anchor.getX();
                    y2 = anchor.getY();
                } else if (event.getAction() == MotionEvent.ACTION_MOVE && popupView.getLayoutParams() != null) {

                    int nWidth = (int) (w + (event.getRawX() - x));
                    if (nWidth > MIN_WH) {
                        popupView.getLayoutParams().width = nWidth;
                    }
                    int nHeight = (int) (h + (event.getRawY() - y));
                    if (nHeight > MIN_WH) {
                        popupView.getLayoutParams().height = nHeight;
                    }

                    AnchorHelper.setXY(anchor, x2, y2);
                    popupView.requestLayout();

                    LOG.d("Anchor WxH", Dips.pxToDp(anchor.getWidth()), Dips.pxToDp(anchor.getHeight()));

                } else if (event.getAction() == MotionEvent.ACTION_UP) {
                    saveLayout();
                }
                return true;
            }
        });
        View left = popupView.findViewById(R.id.left);
        left.setOnTouchListener(new OnTouchListener() {
            float x, y, x2, y2;
            int w, h;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                postAction();
                if (event.getAction() == MotionEvent.ACTION_DOWN && popupView.getLayoutParams() != null) {
                    x = event.getRawX();
                    y = event.getRawY();
                    w = popupView.getLayoutParams().width;
                    h = popupView.getLayoutParams().height;
                    x2 = anchor.getX();
                    y2 = anchor.getY();
                } else if (event.getAction() == MotionEvent.ACTION_MOVE && popupView.getLayoutParams() != null) {
                    int nWidth = (int) (w + (x - event.getRawX()));
                    if (nWidth > MIN_WH) {
                        popupView.getLayoutParams().width = nWidth;
                        anchor.setX(event.getRawX() + (x2 - x));
                    }

                    int nHeight = (int) (h + (event.getRawY() - y));
                    if (nHeight > MIN_WH) {
                        popupView.getLayoutParams().height = nHeight;
                    }

                    anchor.setY(y2);
                    popupView.requestLayout();

                    LOG.d("Anchor WxH", Dips.pxToDp(anchor.getWidth()), Dips.pxToDp(anchor.getHeight()));

                } else if (event.getAction() == MotionEvent.ACTION_UP) {
                    saveLayout();
                }
                return true;
            }
        });
        TintUtil.setTintBg(left);
        TintUtil.setTintBg(right);
        focusInside();
        return this;

    }

    /**
     * With a TV remote the dialog takes the focus as it opens, on its first control, and gives it
     * back to the button that opened it when it closes; otherwise the remote went on moving behind
     * it.
     */
    private void focusInside() {
        if (anchor.isInTouchMode()) {
            return;
        }
        View opener = anchor.getRootView().findFocus();
        if (opener != null && !isInside(opener, anchor)) {
            anchor.setTag(R.id.focusOpener, new java.lang.ref.WeakReference<>(opener));
        }
        anchor.post(() -> {
            if (anchor.getVisibility() != View.VISIBLE || anchor.isInTouchMode()) {
                return;
            }
            View focused = anchor.getRootView().findFocus();
            if (focused != null && isInside(focused, anchor)) {
                return;
            }
            View first = FocusFinder.getInstance().findNextFocus(popupContent, null, View.FOCUS_DOWN);
            if (first == null || !first.requestFocus()) {
                View close = popupView.findViewById(R.id.closePopup);
                if (close != null) {
                    close.requestFocus();
                }
            }
        });
    }

    private void focusBack() {
        Object ref = anchor.getTag(R.id.focusOpener);
        anchor.setTag(R.id.focusOpener, null);
        if (anchor.isInTouchMode() || !(ref instanceof java.lang.ref.WeakReference)) {
            return;
        }
        Object opener = ((java.lang.ref.WeakReference<?>) ref).get();
        if (opener instanceof View && ((View) opener).isShown()) {
            ((View) opener).requestFocus();
        }
    }

    private static boolean isInside(View view, View group) {
        for (View v = view; v != null; ) {
            if (v == group) {
                return true;
            }
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    public boolean isVisible() {
        return anchor.getVisibility() == View.VISIBLE;
    }

    public void closeDialog() {
        anchor.getHandler().removeCallbacksAndMessages(null);
        saveLayout();

        anchor.setVisibility(View.GONE);
        if (onCloseListener != null) {
            onCloseListener.run();
        }
        focusBack();
        Keyboards.close(anchor);
        Keyboards.hideNavigation((Activity) anchor.getContext());
        AppProfile.save(anchor.getContext());
    }

    private void saveLayout() {
        try {
            Place place = new Place();
            place.x = (int) anchor.getX();
            place.y = (int) anchor.getY();
            place.width = popupView.getLayoutParams().width;
            place.height = popupView.getLayoutParams().height;

            String tag = getTAG() + Dips.screenWidth();
            cache.put(tag, place);
            LOG.d("Anchor Save", tag, place.x, place.y, place.width, place.height);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public String getTAG() {
        String tag = anchor.getTag().toString();
        if (tag.contains(PREF)) {
            tag = PREF;
        }
        return tag;

    }

    public DragingPopup setOnCloseListener(Runnable onCloseListener) {
        this.onCloseListener = onCloseListener;
        return this;
    }

    static class Place {
        public int x, y, width, height;

        public static Place fromString(String str) {
            Place p = new Place();
            if (TxtUtils.isEmpty(str)) {
                return p;
            }
            try {
                String[] split = str.split(",");
                p.x = Integer.valueOf(split[0]);
                p.y = Integer.valueOf(split[1]);
                p.width = Integer.valueOf(split[2]);
                p.height = Integer.valueOf(split[3]);
                return p;
            } catch (Exception e) {
                LOG.e(e);
            }
            return p;
        }

        @Override
        public String toString() {
            return String.format("%s,%s,%s,%s", x, y, width, height);
        }
    }

}
