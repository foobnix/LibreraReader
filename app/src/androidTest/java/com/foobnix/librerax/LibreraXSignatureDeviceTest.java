package com.foobnix.librerax;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.pm.PackageManager;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.Apps;

import org.junit.Assume;
import org.junit.Test;

/**
 * Issue 1744: without LibreraX on the phone another app can take its package name, and the export
 * went to it. The books go only to an app signed as LibreraX is.
 */
public class LibreraXSignatureDeviceTest {

    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test
    public void anAppSignedByOthersIsNotLibreraX() {
        for (String other : new String[]{"android", "com.android.settings", "com.android.shell"}) {
            assertEquals(other, PackageManager.SIGNATURE_NO_MATCH,
                    c.getPackageManager().checkSignatures(c.getPackageName(), other));
            assertFalse(other, LibreraX.isGenuine(c, other));
        }
        assertFalse("not installed", LibreraX.isGenuine(c, "com.librerax.no.such.app"));
    }

    @Test
    public void aBuildSignedAsThisAppIsLibreraX() {
        assertTrue(LibreraX.isGenuine(c, c.getPackageName()));
    }

    /** Needs a release of LibreraX, from GitHub or from Google Play, on the device. */
    @Test
    public void theReleasedLibreraXIsTaken() {
        Assume.assumeTrue("LibreraX is not installed", Apps.isPackageInstalled(LibreraX.PACKAGE, c));
        Assume.assumeTrue("LibreraX has this app's signature", c.getPackageManager()
                .checkSignatures(c.getPackageName(), LibreraX.PACKAGE) != PackageManager.SIGNATURE_MATCH);
        assertTrue(LibreraX.isInstalled(c));
    }
}
