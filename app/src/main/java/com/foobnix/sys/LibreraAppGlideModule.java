package com.foobnix.sys;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Priority;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.executor.GlideExecutor;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.bumptech.glide.load.resource.bitmap.BitmapEncoder;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;
import com.bumptech.glide.module.AppGlideModule;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.signature.ObjectKey;
import com.foobnix.android.utils.LOG;

import com.foobnix.LibreraApp;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.search.activity.PageImageState;

import java.io.File;
import java.io.InputStream;
import java.security.MessageDigest;

import static com.bumptech.glide.load.engine.executor.GlideExecutor.newSourceBuilder;
import static com.foobnix.pdf.info.AppsConfig.CURRENT_BITMAP;
import static com.foobnix.pdf.info.AppsConfig.CURRENT_BITMAP_ARGB;

@GlideModule
public class LibreraAppGlideModule extends AppGlideModule {

    /**
     * The last page decoded and its url, as one pair: two threads decode. Handed back only under
     * the same {@link PageImageState#pagesGeneration}: the page's text, links and crop are read
     * while it is decoded, so a page handed back after they were thrown away (the book closed and
     * opened again, the reader recreated) would show with no links to tap and no text to select.
     */
    private static final class Last {
        final String path;
        final Bitmap bitmap;
        final int generation;

        Last(final String path, final Bitmap bitmap, final int generation) {
            this.path = path;
            this.bitmap = bitmap;
            this.generation = generation;
        }
    }

    private static volatile Last last;

    /**
     * Below what a view may draw: Android throws "Canvas: trying to draw too large bitmap" from
     * RecordingCanvas past 100 MB, and nothing here scales the picture down on its way to the view -
     * a picture file is decoded whole, and Glide passes a Bitmap on at the size it is handed.
     */
    private static final int MAX_DRAWABLE_BYTES = 90 * 1024 * 1024;

    /** The bitmap, or a scaled copy of it that a view can draw (crash in the library, 10.2.51). */
    static Bitmap drawable(final Bitmap bitmap) {
        final long bytes = bitmap.getAllocationByteCount();
        if (bytes <= MAX_DRAWABLE_BYTES) {
            return bitmap;
        }
        final double scale = Math.sqrt((double) MAX_DRAWABLE_BYTES / bytes) * 0.95;
        final int width = Math.max(1, (int) (bitmap.getWidth() * scale));
        final int height = Math.max(1, (int) (bitmap.getHeight() * scale));
        LOG.d("Bitmap-too-large", bitmap.getWidth(), bitmap.getHeight(), "->", width, height);
        // The original is not recycled: an extractor may still hold it
        return Bitmap.createScaledBitmap(bitmap, width, height, true);
    }

    /** The last page decoded is a whole page, and it outlives everything that shows it. */
    public static void clearCache() {
        last = null;
    }

    final static ModelLoader<String, Bitmap> modelLoader = new ModelLoader<String, Bitmap>() {
        @Nullable
        @Override
        public LoadData<Bitmap> buildLoadData(@NonNull final String s, int width, int height, @NonNull Options options) {

            final ObjectKey sourceKey = new ObjectKey(s);

            return new LoadData<>(sourceKey, new DataFetcher<Bitmap>() {
                volatile boolean isCanced = false;

                @Override
                public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super Bitmap> callback) {
                    // The text of a page is read once the page is handed over: Glide decodes it on
                    // this thread inside onDataReady and posts it to the screen, so the page shows
                    // while the text is still being read
                    final java.util.List<Runnable> later = new java.util.ArrayList<>();
                    ImageExtractor.TEXT_LATER.set(later);
                    try {
                        loadDataNow(callback);
                    } finally {
                        ImageExtractor.TEXT_LATER.remove();
                        if (!later.isEmpty()) {
                            readTextLater(later);
                        }
                    }
                }

                /** Under the page's own crash mark, as it was read while the page was drawn. */
                private void readTextLater(final java.util.List<Runnable> later) {
                    try {
                        ImageExtractor.getInstance(LibreraApp.context).drawGuarded(s, () -> {
                            for (Runnable task : later) {
                                try {
                                    task.run();
                                } catch (Exception e) {
                                    LOG.e(e);
                                }
                            }
                            return null;
                        });
                    } catch (Throwable e) {
                        LOG.e(e);
                    }
                }

                private void loadDataNow(@NonNull DataCallback<? super Bitmap> callback) {
                    try {

                        if (isCanced) {
                            return;
                        }
                        final Last before = last;
                        final int generation = PageImageState.get().pagesGeneration;
                        if (before != null && s.equals(before.path) && before.generation == generation
                                && !before.bitmap.isRecycled()) {
                            callback.onDataReady(before.bitmap);
                            return;
                        }
                        LOG.d("LibreraAppGlideModule loadData", s);
                        final InputStream stream = ImageExtractor.getInstance(LibreraApp.context).getStream(s, null);
                        if (stream instanceof InputStreamBitmap) {
                            Bitmap bitmap = ((InputStreamBitmap) stream).getBitmap();
                            if (bitmap == null) {
                                //Thread.sleep(250);
                                bitmap = ImageExtractor.getInstance(LibreraApp.context).proccessOtherPage(s);
                                if (bitmap == null) {
                                    LOG.d("Bitmap-test-1-cancel", bitmap, s);
                                    callback.onDataReady(ImageExtractor.messageFileBitmap("#error null", ""));
                                    stream.close();
                                    return;
                                }
                            }

                            if (isCanced) {
                                LOG.d("Bitmap-test-1-cancel", bitmap, s);
                                bitmap.recycle();
                                stream.close();
                                return;
                            }

                            bitmap = drawable(bitmap);
                            LOG.d("Bitmap-test-1", bitmap, bitmap.getWidth(), bitmap.getHeight(), bitmap.getConfig());
                            callback.onDataReady(bitmap);

                            last = new Last(s, bitmap, generation);
                        } else {
                            final Bitmap decoded = BitmapFactory.decodeStream(stream);
                            callback.onDataReady(decoded == null ? null : drawable(decoded));
                            stream.close();
                        }
                        LOG.d("LibreraAppGlideModule onDataReady", stream);

                    } catch (Exception e) {
                        callback.onDataReady(ImageExtractor.messageFileBitmap("#error", ""));

                        LOG.e(e);
                    }

                }

                @Override
                public void cleanup() {
                    isCanced = true;
                    LOG.d("LibreraAppGlideModule cleanup", s);


                }

                @Override
                public void cancel() {
                    isCanced = true;
                    LOG.d("LibreraAppGlideModule cancel", s);

                }

                @NonNull
                @Override
                public Class<Bitmap> getDataClass() {
                    return Bitmap.class;
                }

                @NonNull
                @Override
                public DataSource getDataSource() {
                    return DataSource.LOCAL;
                }
            });
        }

        /**
         * Everything but pictures off the network: those Glide fetches and decodes itself, at the
         * size they are shown at (see OkHttpUrlLoader).
         */
        @Override
        public boolean handles(@NonNull String s) {
            LOG.d("LibreraAppGlideModule handles", s);
            return !s.startsWith("http://") && !s.startsWith("https://");
        }
    };

    /**
     * Puts transparent pictures on white. It is the picture's alpha that decides, not the pooled
     * bitmap's: a pool may hand back an opaque bitmap, and it still has to be drawn on (PR 1704).
     */
    public static class WhiteBackgroundTransformation extends BitmapTransformation {
        private static final String ID = "white_bg_transform";
        private static final byte[] ID_BYTES = ID.getBytes(CHARSET);

        @Override
        protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap toTransform, int outWidth, int outHeight) {
            if (!toTransform.hasAlpha()) {
                return toTransform;
            }
            Bitmap result = pool.get(toTransform.getWidth(), toTransform.getHeight(), CURRENT_BITMAP_ARGB);
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(toTransform, 0f, 0f, new Paint(Paint.FILTER_BITMAP_FLAG));
            // Opaque now: drawn faster, and the disk cache stores it as JPEG, not PNG
            result.setHasAlpha(false);
            return result;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof WhiteBackgroundTransformation;
        }

        @Override
        public int hashCode() {
            return ID.hashCode();
        }

        @Override
        public void updateDiskCacheKey(@NonNull MessageDigest messageDigest) {
            messageDigest.update(ID_BYTES);
        }
    }

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        super.applyOptions(context, builder);
        builder.setDefaultRequestOptions(new RequestOptions()
                                                            .transform(new WhiteBackgroundTransformation())
                                                             .format(CURRENT_BITMAP));


//        int diskCacheSizeBytes = 1024 * 1024 * 1500; // 500 MB
//        File f =  new File(Environment.getExternalStoragePublicDirectory(
//                Environment.DIRECTORY_DOWNLOADS),"LibreraCache");
//        builder.setDiskCache(new DiskLruCacheFactory(f.getPath(), diskCacheSizeBytes));


        builder.setSourceExecutor(
                newSourceBuilder()

                        .setUncaughtThrowableStrategy(GlideExecutor.UncaughtThrowableStrategy.IGNORE)
                        // Two: a cover the cover process is slow on - see CoverProcess - leaves
                        // the other thread to the covers that need no engine (EPUB, FB2...)
                        .setThreadCount(2)
                        //.setThreadTimeoutMillis(2000)
                        .build());


    }

    @Override
    public void registerComponents(Context context, Glide glide, Registry registry) {
        //registry.append(Bitmap.class, new BitmapEncoder(glide.getArrayPool()));
        //registry.prepend(Bitmap.class, new BitmapEncoder(glide.getArrayPool()));
        // Pictures off the network are fetched with the catalogues' own client, in place of
        // Glide's plain HttpURLConnection, and decoded by Glide at the size they are shown at.
        registry.replace(GlideUrl.class, InputStream.class, new OkHttpUrlLoader.Factory());
        registry.prepend(String.class, Bitmap.class, new ModelLoaderFactory<String, Bitmap>() {
            @NonNull
            @Override
            public ModelLoader<String, Bitmap> build(@NonNull MultiModelLoaderFactory multiFactory) {
                return modelLoader;
            }


            @Override
            public void teardown() {

            }
        });

    }


}