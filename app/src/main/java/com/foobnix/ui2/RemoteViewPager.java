package com.foobnix.ui2;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import java.util.ArrayList;

/**
 * A ViewPager that leaves LEFT and RIGHT to focus search. The stock one turns the page whenever
 * focus has nowhere to go inside it, so with a TV remote RIGHT on the last toolbar button or on
 * the last book of a row flipped the library to the next tab. The tabs are chosen from the tab
 * bar instead.
 */
public class RemoteViewPager extends ViewPager {

    public RemoteViewPager(@NonNull Context context) {
        super(context);
    }

    public RemoteViewPager(@NonNull Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * LEFT or RIGHT off the end of a row stays on it: off the last book of a row, and off the
     * first or last button of a tab's header. Focus search would otherwise take the nearest thing
     * anywhere, which from the last book of a row is the header, and from the header the tab bar.
     */
    @Override
    public View focusSearch(View focused, int direction) {
        View next = super.focusSearch(focused, direction);
        if (direction != View.FOCUS_LEFT && direction != View.FOCUS_RIGHT || focused == null || next == focused) {
            return next;
        }
        RecyclerView list = listOf(focused);
        boolean stays = next == null || !isInside(next, this) || list != null && !isInside(next, list);
        if (!stays) {
            return next;
        }
        // A row with buttons of its own (a bookmark's remove, a folder's star): RIGHT goes into
        // them, LEFT back out onto the row. They lie inside the row, never beside it, so focus
        // search did not see them at all.
        if (list != null) {
            View row = list.findContainingItemView(focused);
            if (direction == View.FOCUS_RIGHT && focused == row) {
                View inner = firstInside(row);
                if (inner != null) {
                    return inner;
                }
            } else if (direction == View.FOCUS_LEFT && row != null && row != focused && row.isFocusable()) {
                return row;
            }
        }
        return focused;
    }

    /** The leftmost focusable view inside a row, or null. */
    private static View firstInside(View row) {
        if (!(row instanceof ViewGroup) || ((ViewGroup) row).getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS) {
            return null;
        }
        ArrayList<View> focusables = new ArrayList<>();
        row.addFocusables(focusables, View.FOCUS_RIGHT);
        View first = null;
        int firstX = Integer.MAX_VALUE;
        int[] at = new int[2];
        for (View v : focusables) {
            if (v == row || !v.isShown()) {
                continue;
            }
            v.getLocationOnScreen(at);
            if (at[0] < firstX) {
                first = v;
                firstX = at[0];
            }
        }
        return first;
    }

    private RecyclerView listOf(View view) {
        for (ViewParent p = view.getParent(); p instanceof View && p != this; p = p.getParent()) {
            if (p instanceof RecyclerView) {
                return (RecyclerView) p;
            }
        }
        return null;
    }

    private static boolean isInside(View view, ViewGroup group) {
        for (ViewParent p = view.getParent(); p != null; p = p.getParent()) {
            if (p == group) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean executeKeyEvent(@NonNull KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            return false;
        }
        return super.executeKeyEvent(event);
    }
}
