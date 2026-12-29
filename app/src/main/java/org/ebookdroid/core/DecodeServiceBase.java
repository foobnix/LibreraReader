package org.ebookdroid.core;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Bitmap.Config;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Pair;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.Views;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.AnnotationType;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.Colors;
import com.foobnix.sys.ImageExtractor;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.BookType;
import org.ebookdroid.common.bitmaps.BitmapManager;
import org.ebookdroid.common.bitmaps.BitmapRef;
import org.ebookdroid.common.settings.CoreSettings;
import org.ebookdroid.core.codec.Annotation;
import org.ebookdroid.core.codec.CodecContext;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.core.codec.CodecPageHolder;
import org.ebookdroid.core.codec.CodecPageInfo;
import org.ebookdroid.core.codec.OutlineLink;
import org.ebookdroid.core.codec.PageLink;
import org.ebookdroid.core.crop.PageCropper;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.ebookdroid.ui.viewer.IView;
import org.ebookdroid.ui.viewer.IViewController.InvalidateSizeReason;
import org.emdev.utils.LengthUtils;
import org.emdev.utils.MathUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class DecodeServiceBase implements DecodeService {

    static final AtomicLong TASK_ID_SEQ = new AtomicLong();

    // Bumped whenever the crop setting is toggled so that decode tasks scheduled
    // for the previous crop state can be recognised as obsolete and dropped
    // instead of publishing stale cropped/uncropped geometry or bitmaps.
    final java.util.concurrent.atomic.AtomicInteger cropStamp = new java.util.concurrent.atomic.AtomicInteger();

    final CodecContext codecContext;
    final AtomicBoolean isRecycled = new AtomicBoolean();
    final AtomicReference<ViewState> viewState = new AtomicReference<ViewState>();
    final Map<PageTreeNode, DecodeTask> decodingTasks = new IdentityHashMap<PageTreeNode, DecodeTask>();
    final List<Task> tasks = new ArrayList<Task>();
    ExecutorRunnable executor = new ExecutorRunnable();
    private CodecDocument codecDocument;
    private Map<Integer, CodecPageHolder> pages = new LinkedHashMap<Integer, CodecPageHolder>() {

        private static final long serialVersionUID = -8845124816503128098L;

        @Override
        protected boolean removeEldestEntry(final Map.Entry<Integer, CodecPageHolder> eldest) {
            if (this.size() > getCacheSize()) {
                final CodecPageHolder value = eldest != null ? eldest.getValue() : null;
                if (value != null) {
                    if (value.isInvalid(-1)) {
                        return true;
                    } else {
                        boolean recycled = value.recycle(-1, false);
                        return recycled;
                    }
                }
            }
            return false;
        }

    };
    private IView view;

    public DecodeServiceBase(final CodecContext codecContext, IView view) {
        this.codecContext = codecContext;
        this.view = view;
    }

    @Override
    public int getPixelFormat() {
        final Config cfg = getBitmapConfig();
        switch (cfg) {
            case ALPHA_8:
                return PixelFormat.A_8;
            case ARGB_8888:
                return PixelFormat.RGBA_8888;
            default:
                return PixelFormat.RGB_565;
        }
    }

    @Override
    public synchronized boolean hasAnnotationChanges() {
        return codecDocument != null && !codecDocument.isRecycled() && codecDocument.hasChanges();
    }

    @Override
    public void saveAnnotations(final String path, final Runnable response) {

        executor.addAny(new Task(0) {

            @Override
            public void run() {
                LOG.d("saveAnnotations Begin");
                if (hasAnnotationChanges()) {
                    codecDocument.saveAnnotations(path);
                } else {
                    LOG.d("NO Annotations for save!!!");
                }
                LOG.d("saveAnnotations DONE");
                response.run();
            }
        });
    }

    @Override
    public Config getBitmapConfig() {
        return this.codecContext.getBitmapConfig();
    }

    @Override
    public void open(final String fileName, final String password) {
        ImageExtractor.awaitClosed();
        ImageExtractor.clearCodeDocument();
        codecDocument = codecContext.openDocument(fileName, password);
        ImageExtractor.init(codecDocument, fileName);

    }

    @Override
    public CodecPageInfo getUnifiedPageInfo() {
        return codecDocument != null ? codecDocument.getUnifiedPageInfo() : null;
    }

    @Override
    public CodecPageInfo getPageInfo(final int pageIndex) {
        return codecDocument != null ? codecDocument.getPageInfo(pageIndex) : null;
    }

    @Override
    public void updateViewState(final ViewState viewState) {
        this.viewState.set(viewState);
    }

    @Override
    public void invalidateCropStamp() {
        cropStamp.incrementAndGet();
    }

    @Override
    public void addAnnotation(Map<Integer, List<List<PointF>>> points, int color, float width, float alpha, ResultResponse<Pair<Integer, List<Annotation>>> result) {
        final AddAnnotationTask anTask = new AddAnnotationTask(points, color, width, alpha, result);
        executor.addAny(anTask);
    }

    @Override
    public void decodePage(final ViewState viewState, final PageTreeNode node) {
        if (isRecycled.get()) {
            return;
        }

        final DecodeTask decodeTask = new DecodeTask(viewState, node);
        updateViewState(viewState);
        executor.add(decodeTask);
    }

    @Override
    public void stopDecoding(final PageTreeNode node, final String reason) {
        executor.stopDecoding(null, node, reason);
    }

    @Override
    public void updateAnnotation(int page, float[] color, PointF[][] points, float width, float alpha) {
        if (points != null) {
            getPage(page).addAnnotation(color, points, width, alpha);
        }

    }

    @Override
    public void deleteAnnotation(final long pageHandle, final int page, final int index, final ResultResponse<List<Annotation>> response) {
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                codecDocument.deleteAnnotation(pageHandle, index);
                pages.clear();
                response.onResultRecive(getPage(page).getAnnotations());
            }
        });

    }

    @Override
    public void deleteAnnotations(final int page, final List<Integer> indexes, final ResultResponse<List<Annotation>> response) {
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                // One handle for them all: a page is recycled once the cache is cleared
                final long pageHandle = getPage(page).getPageHandle();
                for (final int index : indexes) {
                    codecDocument.deleteAnnotation(pageHandle, index);
                }
                pages.clear();
                response.onResultRecive(getPage(page).getAnnotations());
            }
        });
    }

    @Override
    public void moveAnnotation(final long pageHandle, final int page, final int index, final float dx, final float dy,
                               final ResultResponse<List<Annotation>> response) {
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                codecDocument.moveAnnotation(pageHandle, index, dx, dy);
                // The pages are opened again, as after an erase: a page draws what it held at open
                pages.clear();
                response.onResultRecive(getPage(page).getAnnotations());
            }
        });
    }

    @Override
    public void styleAnnotation(final long pageHandle, final int page, final int index, final float[] color,
                                final float width, final ResultResponse<List<Annotation>> response) {
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                codecDocument.styleAnnotation(pageHandle, index, color, width);
                pages.clear();
                response.onResultRecive(getPage(page).getAnnotations());
            }
        });
    }

    @Override
    public void searchText(final String text, final Page[] pages, final ResultResponse<Integer> response, final Runnable finish, int firstPage, int lastPage) {
        Thread t = new Thread("@T searchText") {
            @Override
            public void run() {
                PageSearcher pageSearcher = new PageSearcher();
                pageSearcher.setTextForSearch(text);
                pageSearcher.setListener(new PageSearcher.OnWordSearched() {
                    @Override
                    public void onSearch(TextWord word, Object data) {
                        if (!(data instanceof Page)) return;
                        Page page = (Page) data;
                        if (page.selectedText == null || page.selectedText.size() <= 0) {
                            response.onResultRecive(page.index.docIndex);
                            LOG.d("Find on page", page.index.docIndex, text);
                        }
                        if (page.selectedText == null) page.selectedText = new ArrayList<>();
                        if (!page.selectedText.contains(word)) page.selectedText.add(word);
                    }
                });
                for (Page page : pages) {


                    if (!TempHolder.isSeaching) {
                        response.onResultRecive(Integer.MAX_VALUE);
                        finish.run();
                        return;
                    }
                    if (page.index.docIndex < firstPage) {
                        continue;
                    }
                    if (page.index.docIndex >= lastPage) {
                        continue;
                    }

                    if (page.index.docIndex > 1) {
                        response.onResultRecive(page.index.docIndex * -1);
                    }

                    if (isRecycled.get()) {
                        TempHolder.isSeaching = false;
                        return;
                    }
                    if (page.texts == null) {
                        final CodecPage page2;
                        try {
                            page2 = codecDocument.getPage(page.index.docIndex);
                        } catch (RuntimeException e) {
                            // MuPDF could not open the page: out of memory, or the book was
                            // closed meanwhile. The search goes on, this thread has no other
                            // catch and took the app down with it (10.2.51)
                            LOG.e(e);
                            continue;
                        }
                        if (page2 == null) {
                            continue;
                        }
                        page.texts = page2.getText();
                        if (!page2.isRecycled()) {
                            executor.addAny(new Task(0) {

                                @Override
                                public void run() {
                                    page2.recycle();
                                }
                            });
                        }
                    }

                    page.selectedText = new ArrayList<TextWord>();
                    List<TextWord> findText = page.findText(text);
                    if (findText != null && !findText.isEmpty()) {
                        page.selectedText = findText;
                        response.onResultRecive(page.index.docIndex);
                        LOG.d("Find on page1", page.index.docIndex, text);
                    }
                    pageSearcher.searchAtPage(page);
                }
                response.onResultRecive(-1);
                finish.run();
                TempHolder.isSeaching = false;
            }

            ;

        };
        t.start();
    }

    @Override
    public void underlineText(final int page, final PointF[] points, final int color, final AnnotationType type, final ResultResponse<List<Annotation>> callback) {
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                getPage(page).addMarkupAnnotation(points, type, Colors.toMupdfColor(color));
                pages.clear();
                callback.onResultRecive(getPage(page).getAnnotations());
            }
        });

    }

    void performDecode(final DecodeTask task) {
        if (executor.isTaskDead(task)) {
            return;
        }

        CodecPageHolder holder = null;
        CodecPage vuPage = null;
        Rect r = null;
        RectF croppedPageBounds = null;

        // TempHolder.lock.lock();
        try {
            holder = getPageHolder(task.id, task.pageNumber);
            vuPage = holder.getPage(task.id);
            if (executor.isTaskDead(task)) {
                return;
            }

            // A turned page is not cropped: the margins are found on the page as it stands
            final int rotation = Page.rotation();
            croppedPageBounds = rotation == 0 ? checkCropping(task, vuPage) : null;
            if (executor.isTaskDead(task)) {
                return;
            }

            r = getScaledSize(task.node, task.viewState.zoom, croppedPageBounds, vuPage);

            // Only render the cropped slice when cropping is currently enabled.
            // A crop-ON decode that was already in flight when the user turned
            // crop off could otherwise keep rendering the cropped region using a
            // stale node.croppedBounds, so the page never appears to un-crop.
            final boolean cropping = rotation == 0 && task.viewState.book != null && task.viewState.book.cp;
            final RectF actualSliceBounds = (cropping && task.node.croppedBounds != null) ? task.node.croppedBounds : task.node.pageSliceBounds;

            // TempHolder.lock.lock();
            final BitmapRef bitmap = rotation == 0
                    ? vuPage.renderBitmap(r.width(), r.height(), actualSliceBounds, true)
                    : renderTurned(vuPage, r.width(), r.height(), actualSliceBounds, rotation);
            // TempHolder.lock.unlock();

            if (executor.isTaskDead(task) || task.cropStamp != cropStamp.get()) {
                BitmapManager.release(bitmap);
                return;
            }
            // Sent to the GPU now, in the background, and not by the frame that first draws it:
            // that frame waited for a tile of 3-14 MB to upload, a stall in a scroll or a zoom
            if (bitmap != null && bitmap.getBitmap() != null) {
                bitmap.getBitmap().prepareToDraw();
            }
            // TempHolder.lock.lock();
            // Words, links and marks are where they stand on the page as it is: on a turned one
            // they would be drawn and touched in the wrong place, so it has none, as a turned
            // page in the paged view has none
            if (rotation != 0) {
                if (task.node.page.links == null) {
                    task.node.page.links = new ArrayList<>();
                }
                if (task.node.page.annotations == null) {
                    task.node.page.annotations = new ArrayList<>();
                }
                if (task.node.page.texts == null) {
                    task.node.page.texts = new TextWord[0][];
                }
                if (task.node.page.marks == null) {
                    task.node.page.marks = new ArrayList<>();
                }
            }
            if (task.node.page.links == null) {
                List<PageLink> links = vuPage.getPageLinks();
                if (links == null) {
                    // The page was closed meanwhile (the document hands one page object to every
                    // thread, a search closes it): opened anew, or its links would never be read.
                    // The holder is locked once more by it, and let go of once here: it stays
                    // locked, as it was, until this decode is done
                    vuPage = holder.getPage(task.id);
                    holder.unlock();
                    links = vuPage.getPageLinks();
                }
                // still null: read on the page's next decode
                task.node.page.links = links;
            }


            if (codecDocument.getBookType() == BookType.PDF && task.node.page.annotations == null) {
                task.node.page.annotations = vuPage.getAnnotations();
            }

            if (task.node.page.texts == null) {
                task.node.page.texts = vuPage.getText();
            }

            // The reader's own marks. Resolved here, on the decode thread, because finding one in
            // a reflowable book means searching text - not something to do while drawing.
            if (task.node.page.marks == null) {
                task.node.page.marks = AnnotationsFinder.forCurrentBook()
                        .forPage(codecDocument, vuPage, task.node.page.index.docIndex);
            }
            // TempHolder.lock.unlock();

            // Final validity check with no slow work before completion: if the
            // task became obsolete (e.g. the crop setting was toggled) drop it so
            // it cannot install a stale bitmap or cancel the replacement task.
            if (executor.isTaskDead(task) || task.cropStamp != cropStamp.get()) {
                BitmapManager.release(bitmap);
                return;
            }

            finishDecoding(task, vuPage, bitmap, r, croppedPageBounds);
            // test
            // vuPage.recycle();

        } catch (final OutOfMemoryError ex) {
            for (int i = 0; i <= CoreSettings.getInstance().pagesInMemory; i++) {
                getPages().put(Integer.MAX_VALUE - i, null);
            }
            getPages().clear();
            if (vuPage != null) {
                vuPage.recycle();
            }

            //BitmapManager.clear("DecodeService OutOfMemoryError: ");

            abortDecoding(task, null, null);
        } catch (final Throwable th) {
            th.printStackTrace();
            abortDecoding(task, vuPage, null);
        } finally {
            // TempHolder.lock.unlock();
            if (holder != null) {
                holder.unlock();
            }

        }
    }

    /**
     * A slice of the page turned clockwise by {@code rotation}: the matching slice of the page as
     * it stands, drawn as high as the turned one is wide where it lies on its side, then turned.
     */
    static BitmapRef renderTurned(final CodecPage vuPage, final int width, final int height, final RectF slice,
                                  final int rotation) {
        final RectF src;
        final boolean sideways = rotation == 90 || rotation == 270;
        if (rotation == 90) {
            // A point x,y of the page shows at 1-y,x
            src = new RectF(slice.top, 1 - slice.right, slice.bottom, 1 - slice.left);
        } else if (rotation == 180) {
            src = new RectF(1 - slice.right, 1 - slice.bottom, 1 - slice.left, 1 - slice.top);
        } else {
            // 270: a point x,y of the page shows at y,1-x
            src = new RectF(1 - slice.bottom, slice.left, 1 - slice.top, slice.right);
        }
        final int w = sideways ? height : width;
        final int h = sideways ? width : height;
        final BitmapRef upright = vuPage.renderBitmap(w, h, src, true);
        if (upright == null || upright.getBitmap() == null) {
            return upright;
        }
        final Matrix m = new Matrix();
        m.postRotate(rotation);
        final Bitmap turned = Bitmap.createBitmap(upright.getBitmap(), 0, 0, w, h, m, true);
        BitmapManager.release(upright);
        return new BitmapRef(turned, 0L);
    }

    RectF checkCropping(final DecodeTask task, final CodecPage vuPage) {
        // Checks if cropping setting is not set
        if (task.viewState.book == null || !task.viewState.book.cp) {
            return null;
        }
        // Checks if page has been cropped before
        if (task.node.croppedBounds != null) {
            // Page size is actuall now
            return null;
        }

        RectF croppedPageBounds = null;

        // Checks if page root node has been cropped before
        final PageTreeNode root = task.node.page.nodes.root;
        if (root.croppedBounds == null) {
            final Rect rootRect = new Rect(0, 0, Math.min(PageCropper.MAX_WIDTH, vuPage.getWidth()), Math.min(PageCropper.MAX_HEIGHT, vuPage.getHeight()));
            // final Rect rootRect = new Rect(0, 0, rootRect.width(), rootRect.height());

            // TempHolder.lock.lock();
            LOG.d("DJVU1-1", rootRect.width(), rootRect.height());
            final BitmapRef rootBitmap = vuPage.renderBitmapSimple(rootRect.width(), rootRect.height(), new RectF(0, 0, 1f, 1f));
            // TempHolder.lock.unlock();

            LOG.d("DJVU1-1a", vuPage.getWidth(), vuPage.getHeight());
            LOG.d("DJVU1-1b", rootBitmap.getBitmap().getWidth(), rootBitmap.getBitmap().getHeight());

            final RectF cropBounds = PageCropper.getCropBounds(rootBitmap.getBitmap(), rootRect, new RectF(0, 0, 1f, 1f));
            LOG.d("DJVU1-2", cropBounds.width(), cropBounds.height());

            BitmapManager.release(rootBitmap);

            // The crop detection above is slow; re-check right before publishing
            // (with no slow work in between) that cropping is still enabled and
            // this task is still current. This prevents a decode started while
            // crop was on from re-cropping the page after the user turned crop
            // off - the stale cropped aspect ratio would otherwise stick.
            if (task.viewState.book == null || !task.viewState.book.cp || executor.isTaskDead(task)
                    || task.cropStamp != cropStamp.get()) {
                return null;
            }

            root.croppedBounds = cropBounds;

            final ViewState viewState = task.viewState;
            final float pageWidth = vuPage.getWidth() * root.croppedBounds.width();
            final float pageHeight = vuPage.getHeight() * root.croppedBounds.height();

            LOG.d("DJVU1-3", pageWidth, pageHeight);

            final PageIndex currentPage = viewState.book.getCurrentPage(codecDocument.getPageCount());
            final float offsetX = viewState.book.x;
            final float offsetY = viewState.book.y;

            root.page.setAspectRatio(pageWidth, pageHeight);
            viewState.ctrl.invalidatePageSizes(InvalidateSizeReason.PAGE_LOADED, task.node.page);

            croppedPageBounds = root.page.getBounds(task.viewState.zoom);


        }

        if (task.node != root) {
            task.node.croppedBounds = PageTreeNode.evaluateCroppedPageSliceBounds(task.node.pageSliceBounds, task.node.parent);
        }

        return croppedPageBounds;
    }

    Rect getScaledSize(final PageTreeNode node, final float zoom, final RectF croppedPageBounds, final CodecPage vuPage) {
        final RectF pageBounds = MathUtils.zoom(croppedPageBounds != null ? croppedPageBounds : node.page.bounds, zoom);
        final RectF r = Page.getTargetRect(node.page.type, pageBounds, node.pageSliceBounds);
        return new Rect(0, 0, (int) r.width(), (int) r.height());
    }

    void finishDecoding(final DecodeTask currentDecodeTask, final CodecPage page, final BitmapRef bitmap, final Rect bitmapBounds, final RectF croppedPageBounds) {
        stopDecoding(currentDecodeTask.node, "complete");
        updateImage(currentDecodeTask, page, bitmap, bitmapBounds, croppedPageBounds);
    }

    void abortDecoding(final DecodeTask currentDecodeTask, final CodecPage page, final BitmapRef bitmap) {
        stopDecoding(currentDecodeTask.node, "failed");
        updateImage(currentDecodeTask, page, bitmap, null, null);
    }

    CodecPage getPage(final int pageIndex) {
        return getPageHolder(-2, pageIndex).getPage(-2);
    }

    private synchronized CodecPageHolder getPageHolder(final long taskId, final int pageIndex) {
        for (final Iterator<Map.Entry<Integer, CodecPageHolder>> i = getPages().entrySet().iterator(); i.hasNext(); ) {
            final Map.Entry<Integer, CodecPageHolder> entry = i.next();
            final int index = entry.getKey();
            final CodecPageHolder ref = entry.getValue();
            if (ref.isInvalid(-1)) {
                i.remove();
            }
        }

        CodecPageHolder holder = getPages().get(pageIndex);
        if (holder == null) {
            holder = new CodecPageHolder(codecDocument, pageIndex);
            getPages().put(pageIndex, holder);
        }

        // Preventing problem inside the MuPDF
        if (!codecContext.isParallelPageAccessAvailable()) {
            // holder.getPage(taskId);
            // TODO TEST!!!
        }
        return holder;
    }

    void updateImage(final DecodeTask currentDecodeTask, final CodecPage page, final BitmapRef bitmap, final Rect bitmapBounds, final RectF croppedPageBounds) {
        currentDecodeTask.node.decodeComplete(page, bitmap, bitmapBounds, croppedPageBounds);
    }

    @Override
    public int getPageCount() {
        return codecDocument != null ? codecDocument.getPageCount(view.getWidth(), view.getHeight(), BookCSS.get().fontSizeSp) : 0;
    }

    @Override
    public void getOutline(final ResultResponse<List<OutlineLink>> response) {

//        if (true) {
//            AppsConfig.executorService.execute(new Runnable() {
//                @Override
//                public void run() {
//                    if (codecDocument == null) {
//                        response.onResultRecive(null);
//                        return;
//                    }
//                    response.onResultRecive(codecDocument.getOutline());
//                }
//            });
//
//            return;//STOP
//        }
        executor.addAny(new Task(0) {

            @Override
            public void run() {
                if (codecDocument == null) {
                    response.onResultRecive(null);
                    return;
                }
                response.onResultRecive(codecDocument.getOutline());
            }
        });
    }

    @Override
    public void recycle() {
        // TempHolder.codecDocument = null;
        // TempHolder.path = null;
        if (isRecycled.compareAndSet(false, true)) {
            executor.recycle();
        }
    }

    protected int getCacheSize() {
        final ViewState vs = viewState.get();
        int minSize = 1;
        if (vs != null) {
            minSize = vs.pages.lastVisible - vs.pages.firstVisible + 1;
        }
        int pagesInMemory = CoreSettings.getInstance().pagesInMemory;
        return pagesInMemory == 0 ? 1 : Math.max(minSize, pagesInMemory);
    }

    @Override
    public boolean isPageSizeCacheable() {
        return codecContext.isPageSizeCacheable();
    }

    @Override
    public Map<Integer, CodecPageHolder> getPages() {
        return pages;
    }

    @Override
    public void processTextForPages(Page[] pages) {
        for (Page page : pages) {
            if (isRecycled.get()) {
                return;
            }
            if (page.texts == null) {
                CodecPage page2 = codecDocument.getPage(page.index.docIndex);
                page.texts = page2.getText();
                page2.recycle();
            }
        }
    }

    @Override
    public List<PageLink> getLinksForPage(int page) {
        if (codecDocument == null || codecDocument.getPage(page) == null) {
            return null;
        }
        return codecDocument.getPage(page).getPageLinks();
    }

    @Override
    public TextWord[][] getTextForPage(int page) {
        if (codecDocument == null) {
            return null;
        }
        final CodecPage page1 = codecDocument.getPage(page);
        if (page1 == null) {
            return null;
        }
        return page1.getText();
    }

    @Override
    public String getPageHTML(int page) {
        if (codecDocument == null) {
            return null;
        }
        final CodecPage page1 = codecDocument.getPage(page);
        if (page1 == null) {
            return null;
        }
        return page1.getPageHTML();
    }

    @Override
    public String getFooterNote(String input, String chapter) {
        if (codecDocument == null || codecDocument.getFootNotes() == null) {
            return "";
        }
        return TxtUtils.getFooterNote(input, chapter, codecDocument.getFootNotes());
    }

    @Override
    public List<String> getAttachemnts() {
        return codecDocument.getMediaAttachments();
    }

    @Override
    public CodecDocument getCodecDocument() {
        return codecDocument;
    }

    @Override
    public void releasePages() {
        try {
            // A copy: the map belongs to the decoding thread. A page it is using stays locked and
            // is passed over, and a page released stays in the map until that thread drops it.
            for (final CodecPageHolder holder : new ArrayList<CodecPageHolder>(pages.values())) {
                holder.recycle(-1, false);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    @Override
    public void shutdown() {
        try {
            executor.run.set(false);
            synchronized (executor.run) {
                executor.run.notifyAll();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    @Override
    public void restore() {
        try {
            if (executor.run.get()) {
                return;
            }
            executor = null;
            executor = new ExecutorRunnable();
            synchronized (executor.run) {
                executor.run.notifyAll();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    class ExecutorRunnable implements Runnable, org.ebookdroid.core.ExecutorRunnable {

        final AtomicBoolean run = new AtomicBoolean(true);

        ExecutorRunnable() {
            //Thread t = new Thread(this, "@T Decoding");
            //t.setPriority(CoreSettings.getInstance().decodingThreadPriority);
            //t.start();
            AppsConfig.executorService.execute(this);
        }

        @Override
        public void run() {
            try {
                while (run.get()) {
                    final Runnable r = nextTask();
                    if (r != null) {
                        //BitmapManager.release();
                        r.run();
                    }
                }
                LOG.d("Executor stopped");
            } catch (final Throwable th) {
                th.printStackTrace();
            } finally {
                //BitmapManager.release();
            }
        }

        Runnable nextTask() {
            // TempHolder.lock.lock();
            try {

                if (tasks != null && !tasks.isEmpty()) {
                    final TaskComparator comp = new TaskComparator(viewState.get());
                    Task candidate = null;
                    int cindex = 0;

                    int index = 0;
                    while (index < tasks.size() && candidate == null) {
                        candidate = tasks.get(index);
                        cindex = index;
                        index++;
                    }
                    if (candidate == null) {
                        tasks.clear();
                    } else {
                        while (index < tasks.size()) {
                            final Task next = tasks.get(index);
                            if (next != null && comp.compare(next, candidate) < 0) {
                                candidate = next;
                                cindex = index;
                            }
                            index++;
                        }
                        tasks.set(cindex, null);
                    }
                    return candidate;
                }
            } catch (Exception e) {
                LOG.e(e);
            } finally {
                // TempHolder.lock.unlock();
            }
            synchronized (run) {
                try {
                    run.wait(1000);
                } catch (final InterruptedException ex) {
                    Thread.interrupted();
                }
            }
            return null;
        }

        public void addAny(final Task task) {

            // TempHolder.lock.lock();
            try {
                boolean added = false;
                for (int index = 0; index < tasks.size(); index++) {
                    if (null == tasks.get(index)) {
                        tasks.set(index, task);
                        added = true;
                        break;
                    }
                }
                if (!added) {
                    tasks.add(task);
                }

                synchronized (run) {
                    run.notifyAll();
                }
            } catch (Exception e) {
                LOG.e(e);
            } finally {
                // TempHolder.lock.unlock();
            }
        }

        public void add(final DecodeTask task) {

            // TempHolder.lock.lock();
            try {
                final DecodeTask running = decodingTasks.get(task.node);
                if (running != null && running.equals(task) && !isTaskDead(running)) {
                    return;
                }

                decodingTasks.put(task.node, task);

                boolean added = false;
                for (int index = 0; index < tasks.size(); index++) {
                    if (null == tasks.get(index)) {
                        tasks.set(index, task);
                        added = true;
                        break;
                    }
                }
                if (!added) {
                    tasks.add(task);
                }

                synchronized (run) {
                    run.notifyAll();
                }

                if (running != null) {
                    stopDecoding(running, null, "canceled by new one");
                }
            } catch (Exception e) {
                LOG.e(e);
            } finally {
                // TempHolder.lock.unlock();
            }
        }

        public void stopDecoding(final DecodeTask task, final PageTreeNode node, final String reason) {
            // TempHolder.lock.lock();
            try {
                final DecodeTask removed = task == null ? decodingTasks.remove(node) : task;

                if (removed != null) {
                    removed.cancelled.set(true);
                    for (int i = 0; i < tasks.size(); i++) {
                        if (removed == tasks.get(i)) {
                            tasks.set(i, null);
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                LOG.e(e);
            } finally {
                // TempHolder.lock.unlock();
            }
        }

        public boolean isTaskDead(final DecodeTask task) {
            return task.cancelled.get();
        }

        public void recycle() {
            // TempHolder.lock.lock();
            try {
                for (final DecodeTask task : decodingTasks.values()) {
                    stopDecoding(task, null, "recycling");
                }

                // tasks.add(new ShutdownTask());
                ImageExtractor.closeInBackground(this::shutdownInner);

                synchronized (run) {
                    run.notifyAll();
                }
            } catch (Exception e) {
                LOG.e(e);
            } finally {
                // TempHolder.lock.unlock();
            }
        }


        public void shutdown() {
            Views.handler.post(new Runnable() {

                @Override
                public void run() {
                    shutdownInner();
                }
            });
        }

        private void shutdownInner() {

            LOG.d("Begin shutdown 1");
            run.set(false);

            for (final CodecPageHolder ref : getPages().values()) {
                ref.recycle(-3, true);
            }

            LOG.d("Begin shutdown 2");

            getPages().clear();

            LOG.d("Begin shutdown 3");
            if (getCodecDocument() != null) {
                getCodecDocument().recycle();
                codecDocument = null;
            }
            LOG.d("Begin shutdown 4");
            codecContext.recycle();
            LOG.d("Begin shutdown 5");

            LOG.d("Begin shutdown 6");

            ImageExtractor.clearCodeDocument();

        }

    }

    class TaskComparator implements Comparator<Task> {

        final PageTreeNodeComparator cmp;

        public TaskComparator(final ViewState viewState) {
            cmp = viewState != null ? new PageTreeNodeComparator(viewState) : null;
        }

        @Override
        public int compare(final Task r1, final Task r2) {
            if (r1.priority < r2.priority) {
                return -1;
            }
            if (r2.priority < r1.priority) {
                return +1;
            }

            if (r1 instanceof DecodeTask && r2 instanceof DecodeTask) {
                final DecodeTask t1 = (DecodeTask) r1;
                final DecodeTask t2 = (DecodeTask) r2;

                if (cmp != null) {
                    return cmp.compare(t1.node, t2.node);
                }
                return 0;
            }

            return Long.compare(r1.id, r2.id);
        }

    }

    abstract class Task implements Runnable {

        final long id = TASK_ID_SEQ.incrementAndGet();
        final AtomicBoolean cancelled = new AtomicBoolean();
        final int priority;

        Task(final int priority) {
            this.priority = priority;
        }

    }

    class ShutdownTask extends Task {

        public ShutdownTask() {
            super(0);
        }

        @Override
        public void run() {
            executor.shutdown();
        }
    }

    class AddAnnotationTask extends Task {

        private Map<Integer, List<List<PointF>>> points;
        private int color;
        private ResultResponse<Pair<Integer, List<Annotation>>> onResult;
        private float width;
        private float alpha;

        public AddAnnotationTask(Map<Integer, List<List<PointF>>> points, int color, float width, float alpha, ResultResponse<Pair<Integer, List<Annotation>>> result) {
            super(1);
            this.points = points;
            this.width = width;
            this.alpha = alpha;
            this.onResult = result;
            this.color = color;

        }

        @Override
        public void run() {
            Set<Integer> keySet = points.keySet();
            // Every page of the stroke is written before any is shown again: a page shown in
            // between - a figure over two pages is written page by page - can be rendered from
            // the page it was being written through, and so never shows its part
            for (int docIndex : keySet) {
                List<List<PointF>> good = points.get(docIndex);
                if (good == null || good.isEmpty()) {
                    continue;
                }
                // Each piece of the stroke on the page is a line of the one ink annotation
                PointF[][] path = new PointF[good.size()][];
                for (int i = 0; i < good.size(); i++) {
                    path[i] = good.get(i).toArray(new PointF[0]);
                }

                updateAnnotation(docIndex, Colors.toMupdfColor(color), path, width, alpha);
            }
            pages.clear();
            for (int docIndex : keySet) {
                onResult.onResultRecive(new Pair<Integer, List<Annotation>>(docIndex, getPage(docIndex).getAnnotations()));
            }
        }
    }

    class DecodeTask extends Task {

        final long id = TASK_ID_SEQ.incrementAndGet();
        final AtomicBoolean cancelled = new AtomicBoolean();

        final PageTreeNode node;
        final ViewState viewState;
        final int pageNumber;
        final int cropStamp;

        DecodeTask(final ViewState viewState, final PageTreeNode node) {
            super(2);
            this.pageNumber = node.page.index.docIndex;
            this.viewState = viewState;
            this.node = node;
            this.cropStamp = DecodeServiceBase.this.cropStamp.get();
        }

        @Override
        public void run() {
            performDecode(this);
        }

        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj instanceof DecodeTask) {
                final DecodeTask that = (DecodeTask) obj;
                return this.pageNumber == that.pageNumber && this.viewState.viewRect.width() == that.viewState.viewRect.width() && this.viewState.zoom == that.viewState.zoom;
            }
            return false;
        }

        @Override
        public String toString() {
            final StringBuilder buf = new StringBuilder("DecodeTask");
            buf.append("[");

            buf.append("id").append("=").append(id);
            buf.append(", ");
            buf.append("target").append("=").append(node);
            buf.append(", ");
            buf.append("width").append("=").append((int) viewState.viewRect.width());
            buf.append(", ");
            buf.append("z").append("=").append(viewState.zoom);

            buf.append("]");
            return buf.toString();
        }

    }


}
