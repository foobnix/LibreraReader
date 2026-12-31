package com.foobnix.ui2.fragment;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ColorDrawable;
import android.widget.TextView;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.ViewTreeObserver.OnGlobalLayoutListener;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import androidx.core.util.Pair;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.bumptech.glide.Glide;
import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.JsonDB;
import com.foobnix.android.utils.Views;
import com.foobnix.librerax.LibreraX;
import com.foobnix.model.AppState;
import com.foobnix.pdf.SlidingTabLayout;
import com.foobnix.pdf.info.Android6;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.model.LibreraSafSync;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.ADS;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.view.MyProgressBar;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.wrapper.PopupHelper;
import com.foobnix.pdf.search.activity.msg.NotifyAllFragments;
import com.foobnix.pdf.search.activity.msg.OpenDirMessage;
import com.foobnix.pdf.search.activity.msg.UpdateAllFragments;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.MainTabs2;
import com.foobnix.ui2.adapter.AuthorsAdapter2;
import com.foobnix.ui2.adapter.BannerAdapter;
import com.foobnix.ui2.adapter.DefaultListeners;
import com.foobnix.ui2.adapter.FileMetaAdapter;
import com.foobnix.ui2.adapter.SafeGridLayoutManager;
import com.foobnix.ui2.fast.FastScrollRecyclerView;
import com.foobnix.ui2.fast.FastScrollStateChangeListener;
import com.foobnix.ui2.fast.FastScroller;

import org.ebookdroid.common.settings.books.SharedBooks;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public abstract class UIFragment<T> extends Fragment {
    public static String INTENT_TINT_CHANGE = "INTENT_TINT_CHANGE";
    protected volatile MyProgressBar MyProgressBar;
    protected RecyclerView recyclerView;
    /** The header floated over this tab's page, and the room it stood in before it did. */
    private View floatingHeader;
    private int headerHeight;
    private int headerPaddingTop;
    private boolean headerSquared;
    /** Whether the header's colour is ours to keep up with, or the tab's own. */
    private boolean headerPainted;
    /** A notice the tab raises in the chrome, painted with it rather than against it. */
    private final List<View> floatingNotices = new ArrayList<View>();
    Handler handler;
    View adFrame;
    SwipeRefreshLayout swipeRefreshLayout;
    int listHash = 0;
    BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {

        @Override
        public void onReceive(Context context, Intent intent) {
            String txt = intent.getStringExtra(MainTabs2.EXTRA_SEACH_TEXT);
            if (TxtUtils.isNotEmpty(txt)) {
                onTextRecive(txt);
            } else {
                onTintChanged();
                repaintFloatingHeader();
            }
        }
    };

    volatile boolean inProgress = false;

    public abstract Pair<Integer, Integer> getNameAndIconRes();

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        handler = new Handler(Looper.getMainLooper());
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        keepFocusOffPage(view);
        // Asked for in onCreateView, before there was a view, or while the old view was gone
        if (populateAgain) {
            populate(populateAgainQuietly);
        }

        //TxtUtils.updateAllLinks(view);
        if (AppState.get().appTheme == AppState.THEME_INK) {
            TxtUtils.setInkTextView(view);
        }

        floatChromeOverPage(view);

        if (recyclerView instanceof FastScrollRecyclerView) {
            swipeRefreshLayout = getActivity().findViewById(R.id.swipeRefreshLayout);

            ((FastScrollRecyclerView) recyclerView).setFastScrollStateChangeListener(new FastScrollStateChangeListener() {

                @Override
                public void onFastScrollStop() {
                    IMG.resumeRequests(getContext());
                    if (MainTabs2.isPullToRefreshEnable(getActivity(), swipeRefreshLayout)) {
                        if (swipeRefreshLayout != null) {
                            swipeRefreshLayout.setEnabled(true);
                        }
                    }
                }

                @Override
                public void onFastScrollStart() {
                    IMG.pauseRequests(getContext());
                    if (swipeRefreshLayout != null) {
                        swipeRefreshLayout.setEnabled(false);
                    }

                }
            });
        }

    }

    /**
     * The library's own filter line is the screen rather than a title over it, so it keeps
     * the room it stands in; every other tab lets its header float.
     */
    public boolean hasFloatingHeader() {
        return true;
    }

    private View onGrantPanel;

    /**
     * The notice a clear install opens on: it asks for the permission to go looking for books.
     * A folder of books handed over through the system's picker (+ Storage in the menu) is the
     * other way in; with one, the notice asks for the Librera folder instead.
     */
    protected void bindOnGrantPanel(View layoutOnGrant) {
        onGrantPanel = layoutOnGrant;
        if (layoutOnGrant == null) {
            return;
        }
        View onPermission = layoutOnGrant.findViewById(R.id.onGrantPermission);
        if (onPermission != null) {
            onPermission.setOnClickListener(v -> Android6.checkPermissions(getActivity(), false));
        }
        View onLibrera = layoutOnGrant.findViewById(R.id.onGrantLibrera);
        if (onLibrera != null) {
            onLibrera.setOnClickListener(v -> LibreraSafSync.startPick(getActivity()));
        }
        View onMigrate = layoutOnGrant.findViewById(R.id.onGrantMigrateButton);
        if (onMigrate != null) {
            onMigrate.setOnClickListener(v -> LibreraX.migrate(getActivity()));
        }
        View onMigrateClose = layoutOnGrant.findViewById(R.id.onGrantMigrateClose);
        if (onMigrateClose != null) {
            onMigrateClose.setOnClickListener(v -> closeMigrateNotice());
        }
        ImageView migrateIcon = layoutOnGrant.findViewById(R.id.onGrantMigrateIcon);
        if (migrateIcon != null) {
            // At the size it is shown: the icon is 512 pixels, and every page has the notice
            final int size = Math.max(1, migrateIcon.getLayoutParams().width);
            final Bitmap full = BitmapFactory.decodeResource(getResources(), R.drawable.icon_librerax);
            final Bitmap icon = Bitmap.createScaledBitmap(full, size, size, true);
            if (icon != full) {
                full.recycle();
            }
            RoundedBitmapDrawable round = RoundedBitmapDrawableFactory.create(getResources(), icon);
            round.setCircular(true);
            migrateIcon.setImageDrawable(round);
        }
        updateOnGrantPanel();
    }

    /** Closed on every page at once: the library and the folders each carry the notice. */
    private void closeMigrateNotice() {
        LibreraX.migrateNoticeClosed = true;
        if (getActivity() instanceof MainTabs2) {
            ((MainTabs2) getActivity()).updateOnGrantPanels();
        } else {
            updateOnGrantPanel();
        }
    }

    /**
     * Whether this page asks for books at all. A page standing in a dialog has no room to, and
     * says so by answering false.
     */
    protected boolean isOnGrantPanelAllowed() {
        return true;
    }

    /**
     * Whether the notice asks for the permission: by default while there is none and no folder
     * of books has been handed over through the picker either.
     */
    protected boolean isAskingPermission(boolean canWrite, boolean safFolders) {
        return !canWrite && !safFolders;
    }

    /** What the notice says the permission would give this page. */
    protected int permissionMessage() {
        return R.string.add_all_books_with_permission;
    }

    /**
     * Without the permission, the notice asks for it while no folder of books has been handed
     * over through the picker. Once one has, that offer goes, and the notice asks for the Librera
     * folder instead - for as long as the settings and reading progress are only in the app's own
     * storage, where they would go with the app. With the permission there is nothing to ask.
     *
     * It is worked out again whenever the page comes back up - the answer changes while the user
     * is away in the system's own screens - and whenever the folders list changes (see
     * MainTabs2.updateOnGrantPanels).
     */
    public void updateOnGrantPanel() {
        if (onGrantPanel == null) {
            return;
        }
        boolean canWrite = Android6.canWrite(getContext());
        boolean safFolders = false;
        for (String folder : JsonDB.get(BookCSS.get().searchPathsJson)) {
            safFolders |= ExtUtils.isExteralSD(folder);
        }
        // On a TV there is no screen to grant it on: the notice would only lead to an error
        boolean askPermission = isAskingPermission(canWrite, safFolders) && Android6.canAskAllFiles(getContext());
        boolean askLibrera = !askPermission && !canWrite && safFolders && !LibreraSafSync.isActive(getContext())
                && LibreraSafSync.isProfileHidden(getContext());
        TextView message = onGrantPanel.findViewById(R.id.onGrantPermissionText);
        if (message != null) {
            message.setText(permissionMessage());
        }

        boolean migrate = LibreraX.isMigrateNotice();
        TextView migrateMessage = onGrantPanel.findViewById(R.id.onGrantMigrateText);
        TextView migrateButton = onGrantPanel.findViewById(R.id.onGrantMigrateButtonText);
        if (migrate && migrateMessage != null && migrateButton != null) {
            boolean installed = LibreraX.isInstalled(getContext());
            migrateMessage.setText(installed ? R.string.librerax_migrate_installed : R.string.librerax_migrate);
            migrateButton.setText(installed ? R.string.export_to_librerax : R.string.librerax);
        }

        Views.visible(onGrantPanel, isOnGrantPanelAllowed() && (askPermission || askLibrera || migrate));
        Views.visible(onGrantPanel.findViewById(R.id.onGrantMigrate), migrate);
        Views.visible(onGrantPanel.findViewById(R.id.onGrantPermission), askPermission);
        Views.visible(onGrantPanel.findViewById(R.id.onGrantLibrera), askLibrera);
    }

    /**
     * With the tabs floating at the foot of the library, the tab's own header floats at the
     * top: the page runs the whole height of the screen and the chrome is drawn over it,
     * the header carrying up behind the status bar so the two read as one surface.
     * <p>
     * What that costs the page is the space it keeps clear at each end, and that is worked
     * out again on every layout pass: the status bar's height is only known once the view
     * is on screen, and what a tab stands above and below its list comes and goes.
     */
    private void floatChromeOverPage(final View root) {
        // Only the tabs themselves: the settings are also the drawer, and the floating chrome
        // reaches over neither.
        if (getId() != R.id.pager || !(root instanceof LinearLayout)) {
            return;
        }
        final ViewGroup column = (ViewGroup) root;
        if (column.getChildCount() < 2) {
            return;
        }
        floatingHeader = column.getChildAt(0);
        // The head of a page is chrome, in the main screen and in a dialog alike: it is drawn
        // in the theme colour rather than left to show whatever is behind it, and it runs the
        // full width, with no margin to break it away from the bar above it.
        if (floatingHeader.getBackground() == null) {
            floatingHeader.setBackgroundColor(headerColor());
            headerPainted = true;
        }
        if (floatingHeader.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams headerLp =
                    (ViewGroup.MarginLayoutParams) floatingHeader.getLayoutParams();
            headerLp.leftMargin = headerLp.topMargin = headerLp.rightMargin = headerLp.bottomMargin = 0;
            floatingHeader.setLayoutParams(headerLp);
        }
        // Over a page the bar is held back the same amount the tabs are, so the two read as
        // one surface with the books showing faintly through. In a dialog there is no page
        // under it to show through, and a held-back bar only looks unlike the one above it.
        if (getActivity() instanceof MainTabs2) {
            floatingHeader.getBackground()
                          .setAlpha(TintUtil.panelAlpha());
        }
        // Every notice raised at the top of a page stands in the chrome, whichever it is, and
        // so does a second row a tab keeps under its header (the Sync tab's status and button).
        floatingNotices.clear();
        for (int id : new int[]{R.id.layoutOnGrant, R.id.layoutError, R.id.headerChrome}) {
            View notice = column.findViewById(id);
            if (notice != null) {
                floatingNotices.add(notice);
            }
        }
        paintFloatingNotice();
        inkHeader();

        // Everything past here is the main screen's alone: pulling the list up behind the
        // chrome and carrying the status bar make no sense inside a dialog, which stands in
        // its own sheet with the window's insets already dealt with.
        if (!(getActivity() instanceof MainTabs2)) {
            return;
        }
        // The window runs the whole height of the screen now, so the header carries the
        // status bar itself rather than sitting under a strip.
        headerHeight = floatingHeader.getLayoutParams().height;
        headerPaddingTop = floatingHeader.getPaddingTop();

        column.getViewTreeObserver().addOnGlobalLayoutListener(new OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                layOutAroundChrome(column);
            }
        });
    }

    /**
     * Each step writes only what has changed and then leaves, so the layout it asks for
     * settles instead of running on.
     */
    private void layOutAroundChrome(ViewGroup column) {
        if (getActivity() == null || floatingHeader == null || !liftHeaderOverStatusBar(column)) {
            return;
        }
        squareHeaderCorners();
        View scroller = recyclerView != null ? recyclerView : column.findViewById(R.id.scroll);
        View holder = childHolding(column, scroller);
        if (holder == null || scroller == null) {
            return;
        }
        // Everything the tab stands above its list floats over it: the list is pulled up to
        // the top of the page and keeps that much as padding it can scroll through.
        // The page runs on under the chrome wherever the tabs sit: it is drawn over the
        // books at the head the same way it is at the foot.
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) holder.getLayoutParams();
        int above = hasFloatingHeader() ? holder.getTop() - lp.topMargin : 0;
        if (lp.topMargin != -above) {
            lp.topMargin = -above;
            holder.setLayoutParams(lp);
            return;
        }
        // A row of views draws in the order it holds them, so the list - the later child -
        // would be drawn over the chrome it has just been pulled up behind. Lifting the
        // chrome puts it back on top, and gives it the same shadow the tabs cast below.
        for (int i = 0; above > 0 && i < column.indexOfChild(holder); i++) {
            View chrome = column.getChildAt(i);
            if (chrome.getElevation() < Dips.DP_4) {
                chrome.setElevation(Dips.DP_4);
                // Lifted for the order it is drawn in, not for a shadow: the panels are one
                // colour, and a shadow cast from one onto the next would band the seam.
                chrome.setOutlineProvider(null);
            }
        }
        // At the foot the same again for the tabs, unless the tab stands something of its
        // own down there - then the space comes off the tab's edge, or the bar would sit on
        // top of it.
        boolean listReachesFoot = isLastShown(column, holder);
        // The bar's own room, and under it whatever the system's buttons take: the page runs
        // beneath both, and comes to rest clear of both.
        WindowInsetsCompat below = ViewCompat.getRootWindowInsets(column);
        int space = SlidingTabLayout.floatingSpace()
                + DocumentController.keptClearOf(getActivity(), below).bottom;
        int under = listReachesFoot ? space : 0;
        if (column.getPaddingBottom() != space - under) {
            column.setPadding(column.getPaddingLeft(),
                              column.getPaddingTop(),
                              column.getPaddingRight(),
                              space - under);
            return;
        }
        if (scroller.getPaddingTop() != above || scroller.getPaddingBottom() != under) {
            boolean atTop = scroller == recyclerView && !recyclerView.canScrollVertically(-1);
            ((ViewGroup) scroller).setClipToPadding(false);
            scroller.setPadding(scroller.getPaddingLeft(), above, scroller.getPaddingRight(), under);
            if (atTop) {
                recyclerView.scrollToPosition(0);
            }
        }
    }

    /**
     * The header runs the full width of the screen and meets the strips above and below it.
     * Rounded, its corners let the page through in four small notches along those seams.
     */
    private void squareHeaderCorners() {
        if (headerSquared) {
            return;
        }
        try {
            Drawable face = floatingHeader.getBackground().getCurrent();
            if (face instanceof GradientDrawable) {
                ((GradientDrawable) face).setCornerRadius(0);
            }
            headerSquared = true;
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * The trim colour has changed under the header. A tab that paints its own header has
     * just done so, in the colour's full strength and with the corners it is drawn with;
     * one whose header we painted has had nothing done to it at all.
     */
    private void repaintFloatingHeader() {
        if (floatingHeader == null) {
            return;
        }
        if (headerPainted) {
            floatingHeader.setBackgroundColor(headerColor());
        }
        if (floatingHeader.getBackground() != null) {
            floatingHeader.getBackground().setAlpha(TintUtil.panelAlpha());
        }
        headerSquared = false;
        floatingHeader.requestLayout();
        paintFloatingNotice();
        inkHeader();
    }

    private static boolean isInk() {
        return AppState.get().appTheme == AppState.THEME_INK;
    }

    /**
     * The colour the header is painted in: the theme's, or on Ink paper white like the tab
     * strip above it. An e-ink reader showed the black band as white - with the white
     * buttons on it gone - so on Ink the header is drawn black on white, which reads the
     * same on any screen.
     */
    private static int headerColor() {
        return isInk() ? Color.WHITE : TintUtil.color;
    }

    /**
     * On Ink the header and the notices under it are paper, and what stands on them ink. A
     * tab that paints its own header, or a panel in it, in the theme colour has that fill
     * turned white here, after it has done so.
     */
    private void inkHeader() {
        if (!isInk() || floatingHeader == null) {
            return;
        }
        whiten(floatingHeader, true);
        inkOver(floatingHeader);
        for (View notice : floatingNotices) {
            whiten(notice, true);
            inkOver(notice);
        }
    }

    /** Turns the theme-coloured fills under a view white - every fill for the band itself. */
    private static void whiten(View view, boolean band) {
        Drawable background = view.getBackground();
        if (background != null) {
            if (background instanceof ColorDrawable) {
                if (band || sameColor(((ColorDrawable) background).getColor(), TintUtil.color)) {
                    int alpha = background.getAlpha();
                    ((ColorDrawable) background).setColor(Color.WHITE);
                    background.setAlpha(alpha);
                }
            } else {
                whitenFills(background.mutate(), band, 0);
            }
            view.invalidate();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                whiten(group.getChildAt(i), false);
            }
        }
    }

    private static void whitenFills(Drawable drawable, boolean band, int depth) {
        if (drawable == null || depth > 4) {
            return;
        }
        if (drawable instanceof GradientDrawable) {
            GradientDrawable shape = (GradientDrawable) drawable;
            ColorStateList fill = shape.getColor();
            if (fill != null && (band || sameColor(fill.getDefaultColor(), TintUtil.color))) {
                shape.setColor(Color.WHITE);
            }
        } else if (drawable instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) drawable;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                if (layers.getId(i) != android.R.id.mask) {
                    whitenFills(layers.getDrawable(i), band, depth + 1);
                }
            }
        } else if (drawable instanceof DrawableContainer) {
            whitenFills(drawable.getCurrent(), band, depth + 1);
        } else if (drawable instanceof InsetDrawable) {
            whitenFills(((InsetDrawable) drawable).getDrawable(), band, depth + 1);
        }
    }

    private static boolean sameColor(int a, int b) {
        return (a & 0xFFFFFF) == (b & 0xFFFFFF) && Color.alpha(a) > 0;
    }

    private static void inkOver(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                inkOver(group.getChildAt(i));
            }
        } else if (view instanceof ImageView) {
            TintUtil.setTintImageNoAlpha((ImageView) view, Color.BLACK);
        } else if (view instanceof TextView) {
            TextView text = (TextView) view;
            text.setTextColor(Color.BLACK);
            text.setHintTextColor(Color.DKGRAY);
            text.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
            // A ringed button's ring is drawn in the colour of its words
            if (text.getTag(R.id.linkButton) != null || "textLinkWhite".equals(text.getTag()) || "textLink".equals(text.getTag())) {
                TintUtil.setRingColor(text, Color.BLACK);
            }
        }
    }

    private void paintFloatingNotice() {
        boolean overPage = getActivity() instanceof MainTabs2;
        for (View notice : floatingNotices) {
            notice.setBackgroundColor(headerColor());
            if (overPage) {
                notice.getBackground()
                      .setAlpha(TintUtil.panelAlpha());
            }
        }
    }

    /**
     * The header runs up under whatever the library floats above the page. At the foot that
     * is the status bar alone, and the header grows to carry it - it is the only thing up
     * there to paint it. At the head the tabs are already standing over that space and
     * painting it, so the header only clears their strip: growing into it would lay the same
     * tint down a second time and shut the page out from under both.
     */
    private boolean liftHeaderOverStatusBar(View attached) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) floatingHeader.getLayoutParams();
        int carried = 0;
        int cleared = 0;
        if (SlidingTabLayout.isFloating()) {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(attached);
            carried = DocumentController.keptClearOf(getActivity(), insets).top;
        } else {
            View strip = getActivity().findViewById(R.id.imageParent1);
            cleared = strip == null ? 0 : strip.getHeight();
        }
        if (floatingHeader.getPaddingTop() == headerPaddingTop + carried && lp.topMargin == cleared) {
            return true;
        }
        lp.topMargin = cleared;
        if (headerHeight > 0) {
            lp.height = headerHeight + carried;
        }
        floatingHeader.setLayoutParams(lp);
        floatingHeader.setPadding(floatingHeader.getPaddingLeft(),
                                  headerPaddingTop + carried,
                                  floatingHeader.getPaddingRight(),
                                  floatingHeader.getPaddingBottom());
        return false;
    }

    /** The child of the column the list sits in, which may well be the list itself. */
    private static View childHolding(ViewGroup column, View view) {
        while (view != null && view.getParent() != column) {
            view = view.getParent() instanceof View ? (View) view.getParent() : null;
        }
        return view;
    }

    /** True when nothing a reader can see stands between the child and the foot of the tab. */
    private static boolean isLastShown(ViewGroup column, View child) {
        for (int i = column.indexOfChild(child) + 1; i < column.getChildCount(); i++) {
            if (column.getChildAt(i).getVisibility() != View.GONE) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onDetach() {
        super.onDetach();
        handler.removeCallbacksAndMessages(null);
    }

    public boolean isBackPressed() {
        return false;
    }

    public abstract void notifyFragment();

    /** Binds the items shown again, for their covers, without reading the list again. */
    public void rebindItems() {
        if (recyclerView != null && recyclerView.getAdapter() != null) {
            recyclerView.getAdapter().notifyDataSetChanged();
        }
    }

    public abstract void resetFragment();

    public void onDoubleClick() {

    }

    public final void onSelectFragment() {
        if (getActivity() == null) {
            return;
        }
        if (listHash != TempHolder.listHash) {
            LOG.d("TempHolder.listHash", listHash, TempHolder.listHash);
            resetFragment();
            listHash = TempHolder.listHash;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void notifyUpdateFragment(UpdateAllFragments event) {
        TempHolder.listHash++;
        onSelectFragment();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void notifyUpdateFragment(NotifyAllFragments event) {
        notifyFragment();
    }

    public void bindAdapter(FileMetaAdapter searchAdapter) {
        DefaultListeners.bindAdapter(getActivity(), searchAdapter);
    }

    public void bindAuthorsSeriesAdapter(FileMetaAdapter searchAdapter) {
        DefaultListeners.bindAdapterAuthorSerias(getActivity(), searchAdapter);
    }

    private List<T> prepareDataInBackgroundSync() {
        LOG.d("UI-Fragment","prepareDataInBackground",getString(getNameAndIconRes().first));
        return prepareDataInBackground();
    }

    public List<T> prepareDataInBackground() {
        return null;
    }

    public void populateDataInUI(List<T> items) {

    }

    public void onTintChanged() {

    }

    public void sendNotifyTintChanged() {
        if (getActivity() != null) {
            Intent intent = new Intent(INTENT_TINT_CHANGE);
            LocalBroadcastManager.getInstance(getActivity()).sendBroadcast(intent);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        TempHolder.listHash++;
        onSelectFragment();
    }

    boolean isSecondTime = false;

    /**
     * A page focusable in touch mode, so that a tap does not leave its search field focused and
     * the keyboard up. Out of touch mode that made the whole page a stop of its own for the TV
     * remote, and the one focus fell back on: there it lets its own buttons and rows go first.
     */
    private static void keepFocusOffPage(final View page) {
        if (!(page instanceof ViewGroup) || !page.isFocusableInTouchMode()) {
            return;
        }
        final ViewGroup group = (ViewGroup) page;
        final ViewTreeObserver.OnTouchModeChangeListener follow = inTouchMode ->
                group.setDescendantFocusability(inTouchMode ? ViewGroup.FOCUS_BEFORE_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        follow.onTouchModeChanged(page.isInTouchMode());
        page.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                follow.onTouchModeChanged(v.isInTouchMode());
                v.getViewTreeObserver().addOnTouchModeChangeListener(follow);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnTouchModeChangeListener(follow);
            }
        });
        if (page.isAttachedToWindow()) {
            page.getViewTreeObserver().addOnTouchModeChangeListener(follow);
        }
    }

    /*
     * With a TV remote the list keeps its focus: a book opened from it, and closed again, comes
     * back focused; a folder opened from it comes up focused on its first row. The list is read
     * again on the way back, and the views that had the focus are gone with the old reading, so
     * the item is focused again once the new one is shown.
     */
    private int focusedPosition = RecyclerView.NO_POSITION;
    private long refocusUntil;

    /** When an arrow key last moved the focus: see {@link #onArrowKey()}. */
    private static long lastArrowKey;

    /** The activity saw an arrow key: the focus change it makes is the user's own. */
    public static void onArrowKey() {
        lastArrowKey = SystemClock.uptimeMillis();
    }

    /**
     * Focus the user moved out of the list with the arrows stays where they put it: the list is
     * not focused again behind their back. Focus lost because a new reading took its row away
     * is given back.
     */
    private final ViewTreeObserver.OnGlobalFocusChangeListener userMovedFocus = (oldFocus, newFocus) -> {
        if (recyclerView == null || newFocus == null || focusedPosition == RecyclerView.NO_POSITION) {
            return;
        }
        int now = focusedItemPosition();
        if (now != RecyclerView.NO_POSITION) {
            focusedPosition = now; // moved along the list: that row is the one to come back to
        } else if (SystemClock.uptimeMillis() - lastArrowKey < 300) {
            focusedPosition = RecyclerView.NO_POSITION;
        }
    };

    private void watchFocus() {
        if (recyclerView != null) {
            ViewTreeObserver observer = recyclerView.getViewTreeObserver();
            observer.removeOnGlobalFocusChangeListener(userMovedFocus);
            observer.addOnGlobalFocusChangeListener(userMovedFocus);
        }
    }

    private int focusedItemPosition() {
        if (recyclerView == null) {
            return RecyclerView.NO_POSITION;
        }
        View focused = recyclerView.findFocus();
        View item = focused == null ? null : recyclerView.findContainingItemView(focused);
        return item == null ? RecyclerView.NO_POSITION : recyclerView.getChildAdapterPosition(item);
    }

    /** The list had the focus: the next reading of it is focused on this item. */
    protected void focusListAfterUpdate(int position) {
        if (recyclerView == null || recyclerView.isInTouchMode() || focusedItemPosition() == RecyclerView.NO_POSITION) {
            return;
        }
        focusedPosition = position;
        refocusUntil = SystemClock.uptimeMillis() + REFOCUS_MS;
        watchFocus();
    }

    /** How long after the list was left or a folder opened a new reading of it is still waited for. */
    private static final long REFOCUS_MS = 15000;

    private void refocusList(final int attempt) {
        if (recyclerView == null || focusedPosition == RecyclerView.NO_POSITION || getActivity() == null
                || recyclerView.isInTouchMode() || SystemClock.uptimeMillis() > refocusUntil) {
            return;
        }
        RecyclerView.Adapter<?> adapter = recyclerView.getAdapter();
        // Until the new reading is laid out, the old rows - the focused one among them - are
        // still there, on their way out
        if (adapter != null && adapter.getItemCount() > 0 && !recyclerView.hasPendingAdapterUpdates()) {
            if (focusedItemPosition() != RecyclerView.NO_POSITION) {
                return; // focused in the list already: by the user, or kept through the reading
            }
            final int position = Math.min(focusedPosition, adapter.getItemCount() - 1);
            RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(position);
            if (holder == null) {
                recyclerView.scrollToPosition(position);
            } else {
                // that row, or the first one after it that can be focused: a list may open on a
                // header, a divider
                for (int p = position; p < adapter.getItemCount() && p < position + 20; p++) {
                    RecyclerView.ViewHolder row = recyclerView.findViewHolderForAdapterPosition(p);
                    if (row == null) {
                        break;
                    }
                    if (row.itemView.requestFocus()) {
                        return;
                    }
                }
            }
        }
        if (attempt < 10) {
            recyclerView.postDelayed(() -> refocusList(attempt + 1), 100);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (focusedPosition != RecyclerView.NO_POSITION && recyclerView != null) {
            refocusUntil = SystemClock.uptimeMillis() + REFOCUS_MS;
            watchFocus();
            recyclerView.postDelayed(() -> refocusList(0), 200);
        }
        updateOnGrantPanel();
        LOG.d("isSecondTime",isSecondTime);
        if (isSecondTime) {
            try {
                Glide.with(LibreraApp.context).resumeRequests();
            } catch (Exception e) {
                LOG.e(e);
            }

            notifyFragment();
        }

        if (getActivity() != null) {
            LocalBroadcastManager.getInstance(getActivity())
                                 .registerReceiver(broadcastReceiver, new IntentFilter(INTENT_TINT_CHANGE));
            EventBus.getDefault().register(this);
        }

        isSecondTime = true;

    }

    @Override
    public void onPause() {
        super.onPause();
        focusedPosition = focusedItemPosition();
        if (recyclerView != null) {
            recyclerView.getViewTreeObserver().removeOnGlobalFocusChangeListener(userMovedFocus);
        }
        if (getActivity() != null) {
            LocalBroadcastManager.getInstance(getActivity()).unregisterReceiver(broadcastReceiver);
            EventBus.getDefault().unregister(this);
        }
    }

    @Subscribe
    public void onReviceOpenDir(OpenDirMessage msg) {
        onReviceOpenDir(msg.getPath());
    }

    public void onReviceOpenDir(String path) {

    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        floatingHeader = null;
        floatingNotices.clear();
        if (recyclerView != null) {
            try {
                recyclerView.setAdapter(null);
            } catch (Exception e) {
                LOG.e(e);
            }
        }
    }

    public void onTextRecive(String txt) {

    }

    public boolean isInProgress() {
        return MyProgressBar != null && MyProgressBar.getVisibility() == View.VISIBLE;
    }

    public void populate() {
        populate(false);
    }

    /**
     * Reads the list again without the progress bar: for a list refreshed while it is shown, as
     * the library is while a scan saves books into it.
     */
    public void populateQuietly() {
        populate(true);
    }

    /*
     * The list is read on one thread at a time, and everything about it is decided on the main
     * thread (PR 1703). A refresh asked for while the list is read - or while there is no view to
     * show it in - is not dropped: the list is read once more when that is done, or once the view
     * is there. The posts go through a handler of their own, as onDetach clears `handler`.
     */
    private final Handler populationHandler = new Handler(Looper.getMainLooper());
    /** Asked for while the list was being read, or while there was no view. */
    private boolean populateAgain;
    /** Every refresh asked for meanwhile was a quiet one: a scan saving books, not the user. */
    private boolean populateAgainQuietly = true;
    /** Which reading may still show its list: a newer one, or a new view, puts the older out. */
    private int populateGeneration;
    private final Runnable showProgress = () -> {
        if (inProgress && MyProgressBar != null) {
            MyProgressBar.setVisibility(View.VISIBLE);
        }
    };

    @Override
    public void onDestroyView() {
        if (!withBanner.isEmpty()) {
            ADS.get().removeBannerList(recyclerView);
            withBanner.clear();
        }
        // A list read for this view is not shown in the next one: that one reads its own
        populateGeneration++;
        populateAgain = true;
        populateAgainQuietly = false;
        populationHandler.removeCallbacks(showProgress);
        super.onDestroyView();
    }

    private void populate(final boolean quietly) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            populationHandler.post(() -> populate(quietly));
            return;
        }
        if (inProgress || !isAdded() || getView() == null) {
            LOG.d("IN_PROGRESS", inProgress, "view", getView() != null);
            populateAgain = true;
            populateAgainQuietly &= quietly;
            return;
        }

        final int generation = ++populateGeneration;
        inProgress = true;
        populateAgain = false;
        populateAgainQuietly = true;
        if (!quietly) {
            populationHandler.postDelayed(showProgress, 100);
        }

        try {
            AppsConfig.executorService.submit(() -> {
                List<T> result = null;
                boolean read = false;
                try {
                    // The reader just left may still be writing where the book was closed
                    SharedBooks.awaitRows();
                    result = prepareDataInBackgroundSync();
                    read = true;
                } catch (Throwable e) {
                    // A refresh asked for meanwhile still runs
                    LOG.e(e);
                }
                final List<T> list = result;
                final boolean ready = read;
                populationHandler.post(() -> {
                    inProgress = false;
                    populationHandler.removeCallbacks(showProgress);
                    if (!isAdded() || getView() == null) {
                        return; // onViewCreated reads it again
                    }
                    if (MyProgressBar != null) {
                        MyProgressBar.setVisibility(View.GONE);
                    }
                    // Read before the user changed what the list shows - a filter, the sorting -
                    // it would flash up wrong: the next reading is shown instead. A scan's quiet
                    // refreshes do not put it out, or a list slower to read than the scan saves
                    // books would show nothing new until the scan ends.
                    final boolean outdated = populateAgain && !populateAgainQuietly;
                    if (ready && !outdated && generation == populateGeneration) {
                        try {
                            populateDataInUI(list);
                        } catch (Exception e) {
                            LOG.e(e);
                        }
                        if (recyclerView != null) {
                            recyclerView.post(() -> refocusList(0));
                        }
                    }
                    if (populateAgain) {
                        populate(populateAgainQuietly);
                    }
                });
            });
        } catch (RuntimeException e) {
            inProgress = false;
            populationHandler.removeCallbacks(showProgress);
            throw e;
        }
    }

    /** Width of one grid column in dp, 0 when the list is not a grid. */
    private int gridColumnDP;
    private int gridMinColumns = 1;

    /**
     * How many columns fit the list's own width. Not the display's: in a freeform window, split
     * screen or on a desktop the app gets only part of the display, and columns counted for all of
     * it squeeze every cover to a sliver.
     */
    private int gridColumns() {
        int widthDP = Dips.pxToDp(recyclerView.getWidth());
        if (widthDP <= 0) {
            // Not laid out yet: the window's width, which the list will soon fill.
            widthDP = recyclerView.getResources().getConfiguration().screenWidthDp;
        }
        return Math.max(gridMinColumns, widthDP / Math.max(1, gridColumnDP));
    }

    /** Recounts the columns when the window is resized, without waiting for the list to be rebuilt. */
    private final View.OnLayoutChangeListener onGridResize = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
        if (right - left == oldRight - oldLeft || gridColumnDP <= 0) {
            return;
        }
        if (!(recyclerView.getLayoutManager() instanceof GridLayoutManager)) {
            return;
        }
        final GridLayoutManager grid = (GridLayoutManager) recyclerView.getLayoutManager();
        final int num = gridColumns();
        if (grid.getSpanCount() != num) {
            // Not in the middle of the layout pass that reported the new width.
            recyclerView.post(() -> grid.setSpanCount(num));
        }
    };

    /** Each adapter this page shows with the banner over it. Joined once: the two are listened to. */
    private final Map<RecyclerView.Adapter<?>, ConcatAdapter> withBanner = new HashMap<>();

    /** Whether the list of this page is to have the ads banner for its first row: the first tab's is. */
    private boolean isBannerOverList() {
        return ADS.IS_BANNER_ENABLED && getId() == R.id.pager && getActivity() instanceof MainTabs2
                && AppsConfig.isShowAdsInApp(getActivity()) && ((MainTabs2) getActivity()).isBannerTab(this);
    }

    /** How many rows of the list stand over its own first one. */
    protected int rowsOverList() {
        return recyclerView != null && recyclerView.getAdapter() instanceof ConcatAdapter ? 1 : 0;
    }

    /** Whether the list shows this adapter, with the banner over it or without. */
    protected boolean isListOf(RecyclerView.Adapter<?> content) {
        RecyclerView.Adapter<?> shown = recyclerView.getAdapter();
        return shown != null && (shown == content || shown == withBanner.get(content));
    }

    /** Shows the adapter in the list of this page, under the banner where there is one. */
    protected void setListAdapter(final RecyclerView.Adapter<?> content) {
        ConcatAdapter joined = withBanner.get(content);
        if (joined == null && isBannerOverList()) {
            joined = BannerAdapter.join(content);
            if (joined != null) {
                withBanner.put(content, joined);
            }
        }
        if (joined == null) {
            recyclerView.setAdapter(content);
            return;
        }
        if (recyclerView.getAdapter() == joined) {
            renewRows(joined, content); // another folder opened, say
            return;
        }
        recyclerView.setAdapter(joined);
        if (recyclerView instanceof FastScrollRecyclerView && content instanceof FastScroller.SectionIndexer) {
            ((FastScrollRecyclerView) recyclerView).setSectionIndexer(
                    row -> ((FastScroller.SectionIndexer) content).getSectionText(Math.max(0, row - rowsOverList())));
        }
        ADS.get().setBannerList(getActivity(), recyclerView);
    }

    /** The mode the list was last built for by {@link #onGridList}. */
    private int shownMode = -1;

    /**
     * Builds the list anew in the mode it is in already, all but the banner: a tab come back to
     * after a book was read does it.
     */
    private boolean rebuildUnderBanner(final int mode, final RecyclerView.Adapter<?> content) {
        final ConcatAdapter joined = withBanner.get(content);
        if (mode != shownMode || joined == null || recyclerView.getAdapter() != joined) {
            return false;
        }
        if (recyclerView.getLayoutManager() instanceof GridLayoutManager) {
            if (mode != AppState.MODE_LIST_COMPACT) {
                gridColumnDP = AppState.get().coverBigSize;
            }
            ((GridLayoutManager) recyclerView.getLayoutManager()).setSpanCount(gridColumns());
        }
        renewRows(joined, content);
        return true;
    }

    /**
     * What setting the adapter again does - rows made anew, the list at its top - with the banner
     * left where it is: the ad, a WebView, blinks when taken off the window and put back.
     */
    private void renewRows(final ConcatAdapter joined, final RecyclerView.Adapter<?> content) {
        // Without the animation of rows going and coming
        final RecyclerView list = recyclerView;
        final RecyclerView.ItemAnimator animator = list.getItemAnimator();
        if (animator != null) {
            list.setItemAnimator(null);
            OneShotPreDrawListener.add(list, () -> {
                list.setItemAnimator(animator);
                list.getRecycledViewPool().clear(); // the old rows, of no use to the new
            });
        }
        joined.removeAdapter(content);
        joined.addAdapter(content);
        joined.notifyItemChanged(0, "banner"); // there may be nothing under it now, or something again
        list.scrollToPosition(0);
    }

    public void onGridList(int mode,
                           ImageView onGridlList,
                           final FileMetaAdapter searchAdapter,
                           AuthorsAdapter2 authorsAdapter) {
        if (searchAdapter == null) {
            return;
        }
        if (onGridlList != null) {
            PopupHelper.updateGridOrListIcon(onGridlList, mode);
        }

        if (rebuildUnderBanner(mode, isListOf(searchAdapter) ? searchAdapter : authorsAdapter)) {
            if (recyclerView instanceof FastScrollRecyclerView) {
                ((FastScrollRecyclerView) recyclerView).myConfiguration();
            }
            return;
        }
        shownMode = mode;

        gridColumnDP = 0;
        recyclerView.removeOnLayoutChangeListener(onGridResize);
        recyclerView.addOnLayoutChangeListener(onGridResize);

        if (mode == AppState.MODE_LIST) {
            RecyclerView.LayoutManager mLayoutManager = new LinearLayoutManager(getActivity());
            recyclerView.setLayoutManager(mLayoutManager);
            searchAdapter.setAdapterType(FileMetaAdapter.ADAPTER_LIST);
            setListAdapter(searchAdapter);

        } else if (mode == AppState.MODE_COVERS || mode == AppState.MODE_GRID) {
            gridColumnDP = AppState.get().coverBigSize;
            gridMinColumns = 1;

            GridLayoutManager mGridManager = new SafeGridLayoutManager(getActivity(), gridColumns());

            mGridManager.setSpanSizeLookup(new SpanSizeLookup() {

                @Override
                public int getSpanSize(int row) {
                    final int num = mGridManager.getSpanCount();
                    final int pos = row - rowsOverList();
                    if (pos < 0) {
                        return num;
                    }
                    if (pos >= searchAdapter.getItemCount()) {
                        return 1;
                    }

                    int type = searchAdapter.getItemViewType(pos);
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_FOLDERS) {
                        return num;
                    }
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TAG) {
                        return 1;
                    }

                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_NONE) {
                        return num;
                    }
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_DIVIDER) {
                        return num;
                    }
                    if (type == FileMetaAdapter.DISPLAY_TYPE_DIRECTORY || type == FileMetaAdapter.DISPLAY_TYPE_PLAYLIST) {
                        if (num == 1) {
                            return 1;
                        } else if (num == 2) {
                            return 1;
                        } else if (num == 3) {
                            return 3;
                        }
                        return 2;
                    }

                    if (type == FileMetaAdapter.DISPALY_TYPE_SERIES) {
                        return num;
                    }
                    return (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_BOOKS) ? num : 1;
                }
            });

            searchAdapter.setAdapterType(mode == AppState.MODE_COVERS ? FileMetaAdapter.ADAPTER_COVERS : FileMetaAdapter.ADAPTER_GRID);
            recyclerView.setLayoutManager(mGridManager);
            setListAdapter(searchAdapter);

        } else if (Arrays.asList(AppState.MODE_PUBLICATION_DATE, AppState.MODE_PUBLISHER, AppState.MODE_AUTHORS, AppState.MODE_SERIES, AppState.MODE_GENRE, AppState.MODE_USER_TAGS, AppState.MODE_KEYWORDS, AppState.MODE_LANGUAGES)
                         .contains(mode)) {
            RecyclerView.LayoutManager mLayoutManager = new LinearLayoutManager(getActivity());
            recyclerView.setLayoutManager(mLayoutManager);
            setListAdapter(authorsAdapter);
        } else if (mode == AppState.MODE_LIST_COMPACT) {
            gridColumnDP = 300;
            gridMinColumns = 2;
            GridLayoutManager mGridManager = new SafeGridLayoutManager(getActivity(), gridColumns());

            mGridManager.setSpanSizeLookup(new SpanSizeLookup() {

                @Override
                public int getSpanSize(int row) {
                    final int num = mGridManager.getSpanCount();
                    final int pos = row - rowsOverList();
                    if (pos < 0) {
                        return num;
                    }

                    if (pos >= searchAdapter.getItemCount()) {
                        return 1;
                    }

                    int type = searchAdapter.getItemViewType(pos);
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_FOLDERS) {
                        return num;
                    }
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TAG) {
                        return 1;
                    }

                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_NONE) {
                        return num;
                    }
                    if (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_DIVIDER) {
                        return num;
                    }

                    return (type == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_BOOKS) ? num : 1;
                }
            });

            searchAdapter.setAdapterType(FileMetaAdapter.ADAPTER_LIST_COMPACT);
            recyclerView.setLayoutManager(mGridManager);
            setListAdapter(searchAdapter);

        }

        if (recyclerView instanceof FastScrollRecyclerView) {
            ((FastScrollRecyclerView) recyclerView).myConfiguration();
        }
    }

    public boolean onKeyDown(int keyCode) {
        if (recyclerView == null) {
            return false;
        }
        View childAt = recyclerView.getChildAt(0);
        if (childAt != null && recyclerView.getChildAdapterPosition(childAt) < rowsOverList() && recyclerView.getChildCount() > 1) {
            childAt = recyclerView.getChildAt(1); // the banner: scrolled by a book's height all the same
        }
        if (childAt == null) {
            return false;
        }
        int size = childAt.getHeight() + childAt.getPaddingTop() + Dips.dpToPx(2);

        if (AppState.get().getNextKeys().contains(keyCode)) {
            recyclerView.scrollBy(0, size);
            return true;

        }
        if (AppState.get().getPrevKeys().contains(keyCode)) {
            recyclerView.scrollBy(0, size * -1);
            return true;
        }
        return false;
    }

}
