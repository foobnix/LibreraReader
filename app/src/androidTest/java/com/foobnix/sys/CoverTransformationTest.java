package com.foobnix.sys;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import android.graphics.Bitmap;
import android.graphics.Color;

import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPoolAdapter;

import org.junit.Test;

/** PR 1704: covers came back blank white when the pool handed back an opaque bitmap. */
public class CoverTransformationTest {

    private static Bitmap transform(BitmapPoolAdapter pool, Bitmap cover) {
        return new LibreraAppGlideModule.WhiteBackgroundTransformation().transform(pool, cover, 2, 2);
    }

    @Test
    public void transparentCoverIsDrawnOnOpaquePooledBitmap() {
        Bitmap cover = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        cover.setPixel(0, 0, Color.RED);
        Bitmap pooled = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        pooled.eraseColor(Color.BLUE);
        pooled.setHasAlpha(false);
        BitmapPoolAdapter pool = new BitmapPoolAdapter() {
            @Override
            public Bitmap get(int width, int height, Bitmap.Config config) {
                return pooled;
            }
        };
        try {
            Bitmap result = transform(pool, cover);
            assertSame(pooled, result);
            assertEquals(Color.RED, result.getPixel(0, 0));
            assertEquals(Color.WHITE, result.getPixel(1, 1));
        } finally {
            cover.recycle();
            pooled.recycle();
        }
    }

    @Test
    public void transparentCoverCompositesOntoWhiteAndIsOpaque() {
        Bitmap cover = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        cover.setPixel(0, 0, Color.RED);
        Bitmap result = transform(new BitmapPoolAdapter(), cover);
        try {
            assertEquals(Color.RED, result.getPixel(0, 0));
            assertEquals(Color.WHITE, result.getPixel(1, 1));
            assertFalse(result.hasAlpha());
        } finally {
            result.recycle();
            cover.recycle();
        }
    }

    @Test
    public void opaqueCoverIsReturnedAsIs() {
        Bitmap cover = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        cover.eraseColor(Color.RED);
        cover.setHasAlpha(false);
        try {
            assertSame(cover, transform(new BitmapPoolAdapter(), cover));
        } finally {
            cover.recycle();
        }
    }
}
