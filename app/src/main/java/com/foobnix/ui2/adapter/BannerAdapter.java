package com.foobnix.ui2.adapter;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.foobnix.pdf.info.ADS;

/**
 * The banner as the first row of a list, joined to the adapter of the list itself by a
 * ConcatAdapter. The row is there from the start, a pixel high until an ad has come: a row put in
 * later, above the rows on the screen, would stay scrolled out of sight, and one of no height at
 * all is recycled at once, after which the list no longer takes itself to stand at its top.
 */
public class BannerAdapter extends RecyclerView.Adapter<BannerAdapter.BannerHolder> {

    public static class BannerHolder extends RecyclerView.ViewHolder {
        BannerHolder(View view) {
            super(view);
        }
    }

    private final RecyclerView.Adapter<?> content;
    private RecyclerView list;

    public BannerAdapter(RecyclerView.Adapter<?> content) {
        this.content = content;
        setHasStableIds(true);
    }

    /**
     * The banner's row and the list's own as one adapter, or null if the list is on show without
     * the banner already. The rows have ids: without them a list read again - every few seconds
     * while the library is scanned - has all its rows taken off the window and put back, and the
     * ad, a WebView, blinks each time.
     */
    public static ConcatAdapter join(RecyclerView.Adapter<?> content) {
        if (!content.hasStableIds()) {
            if (content.hasObservers()) {
                return null;
            }
            content.setHasStableIds(true);
        }
        return new ConcatAdapter(new ConcatAdapter.Config.Builder()
                .setStableIdMode(ConcatAdapter.Config.StableIdMode.ISOLATED_STABLE_IDS)
                .build(), new BannerAdapter(content), content);
    }

    @Override public long getItemId(int position) {
        return position;
    }

    @Override public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        list = recyclerView;
    }

    @NonNull @Override public BannerHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        FrameLayout frame = new FrameLayout(parent.getContext());
        frame.setMinimumHeight(1);
        // A remote or a keyboard goes to the list, not into the ad
        frame.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        frame.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
        return new BannerHolder(frame);
    }

    @Override public void onBindViewHolder(@NonNull BannerHolder holder, int position) {
        // AdMob does not allow an ad on a page that has nothing else to show
        ADS.get().attachBanner((FrameLayout) holder.itemView, list, content.getItemCount() > 0);
    }

    @Override public int getItemCount() {
        return 1;
    }
}
