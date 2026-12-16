package com.foobnix.ui2;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.RecyclerView;

import com.foobnix.android.utils.Dips;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * One focus style for every focusable view of a window, for the TV remote and hardware keyboards.
 * <p>
 * The app's buttons, cards and rows have pressed states only: with the D-pad nothing showed where
 * focus was. Rather than give every drawable a focused state, the focused view gets a ring drawn in
 * its own {@link View#getOverlay() overlay}: a light ring with a dark gap inside it, which shows on
 * the blue bars, the dark and the light themes alike. Small buttons (circles, pills) also get a light
 * fill, so a focused round button differs from its own outline.
 * <p>
 * It is installed on a TV only. Out of touch mode is not enough to tell a remote: a keyboard, a
 * page-turner or the volume keys also leave it, and on a phone or a tablet the page then sat in a
 * frame it was never meant to have. Even on a TV the ring is there only out of touch mode.
 * A view tagged {@link #NO_RING} is never ringed.
 * <p>
 * Out of touch mode it also takes focus away from tap-catchers: panels made clickable only so that a
 * tap on them does not fall through to the page under them. They were focusable like any clickable
 * view, and the remote stopped on them as on an invisible button. See {@link #sweep}.
 */
public final class FocusRing implements ViewTreeObserver.OnGlobalFocusChangeListener,
        ViewTreeObserver.OnTouchModeChangeListener, View.OnLayoutChangeListener, ViewTreeObserver.OnGlobalLayoutListener {

    public static final String NO_RING = "no_focus_ring";
    private static final int SMALL = Dips.dpToPx(64);

    private final View root;
    private final RingDrawable ring = new RingDrawable();
    private final ArrayList<WeakReference<View>> dropped = new ArrayList<>();
    private View target;

    private FocusRing(View root) {
        this.root = root;
    }

    public static void install(@Nullable Window window) {
        if (window == null || !isTv(window.getContext())) {
            return;
        }
        install(window.getDecorView());
    }

    private static Boolean tv;

    /** Whether this is a TV: the UI mode says so, or the device has the leanback feature. */
    public static boolean isTv(@Nullable Context context) {
        if (tv == null && context != null) {
            UiModeManager ui = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
            tv = (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                    || context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        }
        return tv != null && tv;
    }

    public static void install(@Nullable View root) {
        if (root == null || root.getTag(com.foobnix.pdf.info.R.id.focus_ring) != null) {
            return;
        }
        FocusRing focusRing = new FocusRing(root);
        root.setTag(com.foobnix.pdf.info.R.id.focus_ring, focusRing);
        ViewTreeObserver observer = root.getViewTreeObserver();
        observer.addOnGlobalFocusChangeListener(focusRing);
        observer.addOnTouchModeChangeListener(focusRing);
        observer.addOnGlobalLayoutListener(focusRing);
        focusRing.move(root.findFocus());
    }

    @Override
    public void onGlobalLayout() {
        if (!root.isInTouchMode()) {
            sweep(root);
        }
    }

    /**
     * Out of touch mode, takes the focus away from views the remote should pass by: tap-catchers
     * (see above), and lists - a list takes the focus itself only when it has no row to give it
     * to, and an empty one lying under a tab's floating header was a stop with no way out of it.
     * The rows stay focusable. Touch mode gets everything back as it was.
     */
    private void sweep(View view) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        boolean list = group instanceof RecyclerView;
        boolean catcher = !list && group.isClickable() && !group.hasOnClickListeners() && !group.isLongClickable();
        Object was = group.getTag(com.foobnix.pdf.info.R.id.tapCatcher);
        if ((catcher || list) && was == null && group.isFocusable()) {
            group.setTag(com.foobnix.pdf.info.R.id.tapCatcher, group.isFocusableInTouchMode() ? IN_TOUCH_MODE : FOCUSABLE);
            group.setFocusable(false);
            dropped.add(new WeakReference<>(group));
        } else if (was != null && !catcher && !list) {
            // a click listener came after all: a button now
            restore(group);
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            sweep(group.getChildAt(i));
        }
    }

    private static final Integer FOCUSABLE = 1, IN_TOUCH_MODE = 2;

    private static void restore(View view) {
        Object was = view.getTag(com.foobnix.pdf.info.R.id.tapCatcher);
        if (was == null) {
            return;
        }
        view.setTag(com.foobnix.pdf.info.R.id.tapCatcher, null);
        if (IN_TOUCH_MODE.equals(was)) {
            view.setFocusableInTouchMode(true);
        } else if (Build.VERSION.SDK_INT >= 26) {
            view.setFocusable(View.FOCUSABLE_AUTO);
        } else {
            view.setFocusable(true);
        }
    }

    @Override
    public void onGlobalFocusChanged(View oldFocus, View newFocus) {
        move(newFocus);
    }

    @Override
    public void onTouchModeChanged(boolean isInTouchMode) {
        if (isInTouchMode) {
            for (WeakReference<View> ref : dropped) {
                View view = ref.get();
                if (view != null) {
                    restore(view);
                }
            }
            dropped.clear();
        } else {
            sweep(root);
        }
        move(isInTouchMode ? null : root.findFocus());
    }

    @Override
    public void onLayoutChange(View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
        if (v == target) {
            place(v);
        }
    }

    private void move(@Nullable View view) {
        if (view != null && (view.isInTouchMode() || NO_RING.equals(view.getTag()))) {
            view = null;
        }
        if (view == target) {
            if (view != null) {
                place(view);
            }
            return;
        }
        if (target != null) {
            target.getOverlay().remove(ring);
            target.removeOnLayoutChangeListener(this);
        }
        target = view;
        if (view != null) {
            place(view);
            view.getOverlay().add(ring);
            view.addOnLayoutChangeListener(this);
        }
    }

    private void place(View view) {
        int w = view.getWidth();
        int h = view.getHeight();
        ring.small = w <= SMALL && h <= SMALL;
        if (ring.small || h <= Dips.DP_48) {
            ring.radius = Math.min(w, h) / 2f;
        } else if (view instanceof CardView) {
            ring.radius = ((CardView) view).getRadius();
        } else {
            ring.radius = Dips.DP_5;
        }
        ring.setBounds(view.getScrollX(), view.getScrollY(), view.getScrollX() + w, view.getScrollY() + h);
        ring.invalidateSelf();
        view.invalidate();
    }

    static final class RingDrawable extends Drawable {
        private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float lightWidth = Dips.dpToPx(3);
        private final float darkWidth = Dips.dpToPx(2);
        float radius;
        boolean small;

        RingDrawable() {
            light.setStyle(Paint.Style.STROKE);
            light.setStrokeWidth(lightWidth);
            light.setColor(0xFFFFFFFF);
            dark.setStyle(Paint.Style.STROKE);
            dark.setStrokeWidth(darkWidth);
            dark.setColor(0xCC000000);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x4DFFFFFF);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            rect.set(getBounds());
            if (rect.isEmpty()) {
                return;
            }
            if (small) {
                canvas.drawRoundRect(rect, radius, radius, fill);
            }
            float half = lightWidth / 2f;
            rect.inset(half, half);
            float r = Math.max(0, radius - half);
            canvas.drawRoundRect(rect, r, r, light);

            float inner = half + darkWidth / 2f;
            rect.inset(inner, inner);
            r = Math.max(0, r - inner);
            canvas.drawRoundRect(rect, r, r, dark);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
