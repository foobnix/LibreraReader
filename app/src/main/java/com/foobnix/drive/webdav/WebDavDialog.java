package com.foobnix.drive.webdav;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.drive.GFile;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.R;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sign-in for sync: Google Drive or a Nextcloud / WebDAV server.
 *
 * For WebDAV the user types the server, and either a user name and password, or - on Nextcloud -
 * nothing else: the browser then opens Nextcloud's own sign-in page and the app waits for the app
 * password it hands out (Login Flow v2).
 */
public class WebDavDialog {

    private static final String TAG = "WebDavDialog";
    /** Product names, the same in every language. */
    public static final String GOOGLE_DRIVE = "Google Drive";
    public static final String NEXTCLOUD_WEBDAV = "Nextcloud / WebDAV";

    private static final long POLL_MS = 2000;

    /** The sign-in: Google Drive or WebDAV. Builds without Google Play services only have WebDAV. */
    public static void chooseAndSignIn(final Activity a) {
        if (a == null) {
            return;
        }
        if (AppsConfig.IS_FDROID) {
            show(a);
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle(R.string.sign_in)
                .setItems(new String[]{GOOGLE_DRIVE, NEXTCLOUD_WEBDAV}, (dialog, which) -> {
                    if (which == 0) {
                        GFile.init(a);
                    } else {
                        show(a);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public static void show(final Activity a) {
        final LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(Dips.DP_20, Dips.DP_10, Dips.DP_20, 0);

        final EditText server = new EditText(a);
        server.setHint(a.getString(R.string.server) + " (https://…)");
        server.setSingleLine();
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        l.addView(server);

        final EditText user = new EditText(a);
        user.setHint(R.string.user_name);
        user.setSingleLine();
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        l.addView(user);

        final EditText password = new EditText(a);
        password.setHint(R.string.password);
        password.setSingleLine();
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        l.addView(password);

        final TextView hint = new TextView(a);
        hint.setText(R.string.webdav_password_hint);
        hint.setPadding(0, Dips.DP_10, 0, 0);
        l.addView(hint);

        final AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle(NEXTCLOUD_WEBDAV)
                .setView(l)
                .setPositiveButton(R.string.sign_in, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            final Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setOnClickListener(v -> {
                final String url = server.getText().toString().trim();
                if (TxtUtils.isEmpty(url)) {
                    server.requestFocus();
                    return;
                }
                dialog.dismiss();
                signIn(a, url, user.getText().toString().trim(), password.getText().toString());
            });
        });
        dialog.show();
    }

    private static void signIn(final Activity a, final String url, final String user, final String password) {
        final Handler main = new Handler(Looper.getMainLooper());
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final ProgressDialog progress = new ProgressDialog(a);
        progress.setMessage(a.getString(R.string.please_wait));
        progress.setCancelable(true);
        progress.setOnCancelListener(d -> cancelled.set(true));
        progress.show();

        new Thread(() -> {
            WebDavAccount account = null;
            String error = null;
            try {
                if (TxtUtils.isEmpty(password)) {
                    final String base = NextcloudLogin.findNextcloud(url);
                    if (base == null) {
                        throw new java.io.IOException(a.getString(R.string.msg_password_required));
                    }
                    final NextcloudLogin.Flow flow = NextcloudLogin.startFlow(base);
                    main.post(() -> openBrowser(a, flow.loginUrl));
                    final long end = System.currentTimeMillis() + NextcloudLogin.LOGIN_TIMEOUT_MS;
                    while (account == null && !cancelled.get() && System.currentTimeMillis() < end) {
                        Thread.sleep(POLL_MS);
                        account = NextcloudLogin.pollFlow(flow);
                    }
                } else {
                    account = NextcloudLogin.connect(url, user, password);
                }
            } catch (Exception e) {
                WebDavLog.e(e);
                error = e.getMessage();
            }
            final WebDavAccount done = account;
            final String message = error;
            main.post(() -> {
                try {
                    progress.dismiss();
                } catch (Exception ignored) {
                }
                if (cancelled.get() || a.isFinishing()) {
                    return;
                }
                if (done == null) {
                    Toast.makeText(a, a.getString(R.string.fail) + (message == null ? "" : ": " + message), Toast.LENGTH_LONG).show();
                    return;
                }
                // One sync account at a time: both would mirror the same folder
                GFile.logout(a);
                done.save(a);
                GFile.afterSignIn(a);
            });
        }, "@T WebDAV sign-in").start();
    }

    private static void openBrowser(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            WebDavLog.e(e);
            Toast.makeText(a, url, Toast.LENGTH_LONG).show();
        }
    }

    /** Signs out of whichever account the sync uses. */
    public static void signOut(Activity a) {
        if (WebDavAccount.isActive(a)) {
            WebDavAccount.clear(a);
        }
        GFile.logout(a);
    }
}
