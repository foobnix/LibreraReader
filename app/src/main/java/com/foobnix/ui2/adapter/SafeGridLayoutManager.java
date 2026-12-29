package com.foobnix.ui2.adapter;

import android.content.Context;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.foobnix.android.utils.LOG;

/**
 * A grid that lives through its rows changing under it. A row's width in columns comes from the
 * kind of its book, and the same book object may be changed by another thread - favourites read,
 * a scan saving - between the two times one layout asks: the row then ends past the last column
 * and GridLayoutManager throws ArrayIndexOutOfBoundsException (crash in the library, 10.2.51).
 * The list is laid out again from the start instead.
 */
public class SafeGridLayoutManager extends GridLayoutManager {

    private RecyclerView list;

    public SafeGridLayoutManager(Context context, int spanCount) {
        super(context, spanCount);
    }

    @Override
    public void onAttachedToWindow(RecyclerView view) {
        super.onAttachedToWindow(view);
        list = view;
    }

    @Override
    public void onDetachedFromWindow(RecyclerView view, RecyclerView.Recycler recycler) {
        super.onDetachedFromWindow(view, recycler);
        list = null;
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            super.onLayoutChildren(recycler, state);
        } catch (IndexOutOfBoundsException e) {
            LOG.e(e);
            final RecyclerView view = list;
            if (view != null) {
                view.post(() -> {
                    if (view.getAdapter() != null) {
                        view.getAdapter().notifyDataSetChanged();
                    }
                });
            }
        }
    }
}
