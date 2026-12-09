package com.foobnix.ui2;

import android.app.Activity;
import android.graphics.Rect;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import com.foobnix.android.utils.Dips;

import java.util.ArrayList;

/**
 * The reader with a TV remote (or a keyboard's arrows).
 * <p>
 * The page is one focusable view the size of the screen, and the panels float over it, so focus
 * search never finds a panel "above" or "below" the page, and the activity's own key handling
 * turned pages on LEFT/RIGHT before focus could move inside a panel. Here:
 * <ul>
 * <li>on the page, OK toggles the panels; without panels the four arrows turn pages, with panels
 * LEFT/RIGHT still do and UP/DOWN go into the top or the bottom panel;</li>
 * <li>in a panel the arrows move between its buttons, and moving out of it towards the page puts
 * focus back on the page;</li>
 * <li>{@link #isPageFocused()} tells the activity whether its arrow keys are page turns at all.</li>
 * </ul>
 */
public final class ReaderRemote {

    public interface Host {
        boolean arePanelsShown();

        void togglePanels();

        /** DOWN on the page without panels: false leaves the key to the reader (a scroll). */
        boolean nextPage();

        /** UP on the page without panels: false leaves the key to the reader (a scroll). */
        boolean prevPage();
    }

    private final Activity activity;
    private final View page;
    private final View[] top;
    private final View[] bottom;
    private final Host host;

    public ReaderRemote(Activity activity, View page, View[] top, View[] bottom, Host host) {
        this.activity = activity;
        this.page = page;
        this.top = top;
        this.bottom = bottom;
        this.host = host;
    }

    /** Whether focus is on the page, or nowhere: the arrow keys are then the reader's own. */
    public boolean isPageFocused() {
        View focused = activity.getCurrentFocus();
        return focused == null || focused == page;
    }

    /** Puts focus on the page, unless the user is somewhere else on purpose (a panel, a dialog). */
    public void focusPage() {
        if (page.isInTouchMode()) {
            return;
        }
        View focused = activity.getCurrentFocus();
        if (focused == null || focused == page || !focused.isShown() || !host.arePanelsShown() && (isIn(focused, top) || isIn(focused, bottom))) {
            page.requestFocus();
        }
    }

    /** @return true when the key was the remote's and has been handled. */
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean arrow = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER;
        if (!arrow && !ok) {
            return false;
        }
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        View focused = activity.getCurrentFocus();

        if (focused == null || focused == page) {
            boolean vertical = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
            if (ok) {
                if (down && event.getRepeatCount() == 0) {
                    host.togglePanels();
                    page.requestFocus();
                }
                return true;
            }
            if (!vertical) {
                // the activity's onKeyDown turns the page, as it always has
                return false;
            }
            boolean up = code == KeyEvent.KEYCODE_DPAD_UP;
            if (host.arePanelsShown()) {
                if (down) {
                    focusInto(up ? top : bottom);
                }
                return true;
            }
            if (!down) {
                return true;
            }
            return up ? host.prevPage() : host.nextPage();
        }

        // In a panel: leaving it towards the page lands on the page
        int direction;
        View[] panel;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && isIn(focused, top)) {
            direction = View.FOCUS_DOWN;
            panel = top;
        } else if (code == KeyEvent.KEYCODE_DPAD_UP && isIn(focused, bottom)) {
            direction = View.FOCUS_UP;
            panel = bottom;
        } else {
            return false;
        }
        View next = FocusFinder.getInstance().findNextFocus((ViewGroup) page, focused, direction);
        if (next != null && isIn(next, panel)) {
            return false;
        }
        if (down) {
            page.requestFocus();
        }
        return true;
    }

    /**
     * An arrow that would take focus out of an open dialog (into the panels or onto the page behind
     * it) is swallowed: focus stays in the dialog until it is closed.
     */
    public static boolean keepFocusIn(@Nullable View dialog, KeyEvent event) {
        if (dialog == null || dialog.getVisibility() != View.VISIBLE) {
            return false;
        }
        int direction;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
                direction = View.FOCUS_UP;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                direction = View.FOCUS_DOWN;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                direction = View.FOCUS_LEFT;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                direction = View.FOCUS_RIGHT;
                break;
            default:
                return false;
        }
        View focused = dialog.getRootView().findFocus();
        if (focused == null || !isInside(focused, dialog) || event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        // the dialog's own views (a list, a slider) use the key first
        if (focused.dispatchKeyEvent(event)) {
            return true;
        }
        View next = focused.focusSearch(direction);
        if (next != null && next != focused && isInside(next, dialog)) {
            next.requestFocus(direction);
        }
        return true;
    }

    /**
     * Into a panel from the page: the row of buttons nearest the page, its first button. Focus
     * search from no view starts at a corner of the screen, and picked whatever lay nearest it,
     * a small pin in the title's corner.
     */
    private void focusInto(View[] panels) {
        boolean fromBelow = panels == top;
        int row = Dips.DP_15;
        View best = null;
        int bestRow = 0, bestLeft = 0;
        Rect rect = new Rect();
        ArrayList<View> focusables = new ArrayList<>();
        for (View panel : panels) {
            if (panel == null || !panel.isShown()) {
                continue;
            }
            focusables.clear();
            panel.addFocusables(focusables, fromBelow ? View.FOCUS_UP : View.FOCUS_DOWN);
            for (View v : focusables) {
                if (!v.isShown() || !v.getGlobalVisibleRect(rect) || rect.isEmpty()) {
                    continue;
                }
                int r = (fromBelow ? -rect.bottom : rect.top) / row;
                if (best == null || r < bestRow || r == bestRow && rect.left < bestLeft) {
                    best = v;
                    bestRow = r;
                    bestLeft = rect.left;
                }
            }
        }
        if (best != null) {
            best.requestFocus();
        }
    }

    private static boolean isIn(@Nullable View view, View[] panels) {
        for (View panel : panels) {
            if (panel != null && isInside(view, panel)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInside(@Nullable View view, View group) {
        for (View v = view; v != null; ) {
            if (v == group) {
                return true;
            }
            ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }
}
