package com.foobnix.model;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.android.utils.Objects;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.pdf.info.Urls;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.core.PageIndex;
import org.ebookdroid.core.events.CurrentPageListener;

public class AppBook implements CurrentPageListener {
    public static int LOCK_NONE = 0;
    public static int LOCK_YES = 1;
    public static int LOCK_NOT = 2;


    @Objects.IgnoreCalculateHashCode
    public transient String path;

    public int z = 100;//z
    public boolean sp = false;//split pages
    public volatile boolean cp = false; //crop pages (read by the decode thread)
    public boolean dp = false; //double pages normal
    public boolean dc = false; //double pages cover
    public int lk = LOCK_NONE;
    public float x; //offsetX
    public float y; //offsetY
    public int s = AppState.get().autoScrollSpeed; //speed
    public int d = 0;//delta

    public float p; //percent
    public String pt; //page text at p, restores the position after re-layout (font size change, other device)
    /**
     * The exact place in the book, when the engine can name one - a CFI from foliate-js.
     *
     * It sits beside the percentage rather than replacing it. The percentage is what every other
     * engine, every older version of the app and every other device understands, and a version
     * that knows nothing of this field drops it when it rewrites the book's entry - so the
     * position has to survive without it. When it is there and the engine understands it, it is
     * exact: the same words after any font size, screen or device.
     */
    public String cfi;
    public long t;//time
    public String ln;
    /**
     * Pages of the book as this device lays it out, 0 until it is read. The library keeps the
     * estimated standard pages of a reflowable book to sort by; this is what its card shows once
     * the book has been opened. Not taken from other devices: their screens make other pages.
     */
    public int pc;

    public boolean rtl = Urls.isRtl();

    @Override
    public int hashCode() {
        final String s = "" + path + z + sp + cp + dp + dc + lk + (int) (x * 100) + (int) (y * 100) + this.s + d + p + pt + cfi + ln + rtl + pc;
        LOG.d("hashCode-appbook", s);
        return s.hashCode();
    }

    public AppBook() {
    }

    public AppBook(final String path) {
        this.path = path;
        this.rtl = AppState.get().isRTLByDefault;
    }

    public void updateFromAppState() {
        cp = AppSP.get().isCrop;
        dp = AppSP.get().isDouble;
        sp = AppSP.get().isCut;
        dc = AppSP.get().isDoubleCoverAlone;
        d = TempHolder.get().pageDelta;
        s = AppState.get().autoScrollSpeed;
        rtl = AppSP.get().isRTL;
        setLock(AppSP.get().isLocked);
    }

    public void setLock(Boolean lock) {
        if (lock == null) {
            this.lk = LOCK_NONE;
        } else {
            this.lk = lock ? LOCK_YES : LOCK_NOT;
        }
    }

    public boolean getLock(boolean isTextFormat, boolean lockedByDefault) {
        if (lk == LOCK_NONE) {
            return isTextFormat || lockedByDefault;
        }
        return lk == LOCK_YES;
    }


    /**
     * Writes the page text and the exact place read for the page at {@code p}, scrolled to
     * {@code y} - only if the book is still there. They were read on a thread of their own while
     * the reader may have turned the page; the check and the write are one step with
     * {@link #currentPageChanged}, so the text of a page left behind never sits beside the
     * percentage of the page turned to.
     *
     * @return whether they were written
     */
    public synchronized boolean setPlaceIfStillAt(float p, float y, String pt, String cfi) {
        if (this.p != p || this.y != y) {
            return false;
        }
        this.pt = pt;
        this.cfi = cfi;
        return true;
    }

    public synchronized void currentPageChanged(int page, int pages) {
        if (page <= 0 || pages <= 0) {
            //if (LOG.isEnable) {
            //    throw new RuntimeException("Error!!! " + page + " : " + pages);
            //}
            LOG.d("currentPageChanged ERROR!!!", page + " : " + pages);
            return;
        }
        pc = pages;
        float percent = MyMath.percent(page, pages);
        if (percent != p) {
            //text and place of the old page, DocumentController.saveCurrentPageAsync() sets the new ones
            pt = null;
            cfi = null;
        }
        this.p = percent;
        LOG.d("currentPageChanged", page, pages, p);
        t = System.currentTimeMillis();
        if (page == pages) {
            LOG.d("currentPageChanged listHash", page, pages, p);
            TempHolder.listHash++;
        }

    }


    /**
     * Whether two records keep the reader in the same place: the same percentage, page text and
     * place in the book. A record from another device can keep the percentage, so the page it
     * points at, and still have its text on the page next to it in this layout.
     */
    public static boolean samePlace(AppBook a, AppBook b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return samePlace(a.p, a.pt, a.cfi, b.p, b.pt, b.cfi);
    }

    static boolean samePlace(float p1, String pt1, String cfi1, float p2, String pt2, String cfi2) {
        return p1 == p2
                && TxtUtils.nullToEmpty(pt1).equals(TxtUtils.nullToEmpty(pt2))
                && TxtUtils.nullToEmpty(cfi1).equals(TxtUtils.nullToEmpty(cfi2));
    }

    /**
     * Whether {@link #p} is a page, counted from 1, instead of a part of the book. An old backup
     * can hold the page but not the pages of the book, which only opening it tells: until then the
     * page is kept as it is, and the first page turned to replaces it.
     */
    public boolean isPageNumber() {
        return p >= 2 && p == Math.rint(p);
    }

    /** The part of the book read, 0 while it is not known. */
    public float getPercent() {
        return isPageNumber() ? 0 : p;
    }

    public PageIndex getCurrentPage(int pages) {
        if (pages <= 0) {
            //throw new RuntimeException("Error!!! " + pages);
            return new PageIndex(0,0);
        }
        if (isPageNumber()) {//old import support
            LOG.d("AppBook-getCurrentPage old", p, pages);
            final int old = Math.min(Math.round(this.p), pages) - 1;
            return new PageIndex(old, old);
        }

        int p = Math.round(pages * this.p);
        if (p > 0) {
            p = p - 1;
        }
        LOG.d("AppBook-getCurrentPage", p, this.p, pages);

        return new PageIndex(p, p);
    }

    public float getZoom() {
        return z / 100.0f;
    }

    public void setZoom(final float zoom) {
        this.z = Math.round(zoom * 100);
    }


    public static class Diff {

        private static final short D_SplitPages = 0x0001 << 1;
        private static final short D_AnimationType = 0x0001 << 3;
        private static final short D_CropPages = 0x0001 << 4;
        private static final short D_NightMode = 0x0001 << 5;

        private static final short D_Effects = D_NightMode;

        private short mask;
        private final boolean firstTime;

        public Diff(final AppBook olds, final AppBook news) {
            firstTime = olds == null;
            if (firstTime) {
                mask = (short) 0xFFFF;
            } else if (news != null) {
                if (olds.sp != news.sp) {
                    mask |= D_SplitPages;
                }
                if (olds.cp != news.cp) {
                    mask |= D_CropPages;
                }

            }
        }

        public boolean isFirstTime() {
            return firstTime;
        }

        public boolean isSplitPagesChanged() {
            return 0 != (mask & D_SplitPages);
        }

        public boolean isAnimationTypeChanged() {
            return 0 != (mask & D_AnimationType);
        }

        public boolean isCropPagesChanged() {
            return 0 != (mask & D_CropPages);
        }

        public boolean isEffectsChanged() {
            return 0 != (mask & (D_Effects));
        }
    }
}
