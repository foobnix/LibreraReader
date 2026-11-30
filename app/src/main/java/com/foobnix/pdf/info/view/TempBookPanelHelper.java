package com.foobnix.pdf.info.view;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TempBook;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.wrapper.DocumentController;

import java.io.File;

/**
 * The notice under the reader's top buttons for a book another app handed over: it is read from
 * a copy that goes when it is closed, and Save keeps it in the download folder and the Library.
 */
public class TempBookPanelHelper {

    public static void init(View parent, final DocumentController dc) {
        final View panel = parent.findViewById(R.id.showTempBookPanel);
        if (panel == null) {
            return;
        }
        final String path = dc.getCurrentBook() == null ? null : dc.getCurrentBook().getPath();
        panel.setVisibility(TxtUtils.visibleIf(TempBook.isUnsaved(path)));
        if (!TempBook.isUnsaved(path)) {
            return;
        }

        final TextView save = parent.findViewById(R.id.tempBookSave);
        TintUtil.setRingColor(save, save.getCurrentTextColor());
        save.setOnClickListener(v -> {
            save.setEnabled(false);
            final Activity a = dc.getActivity();
            AppsConfig.executorService.execute(() -> {
                File to = null;
                try {
                    to = TempBook.save(path);
                } catch (Exception e) {
                    LOG.e(e);
                }
                final File saved = to;
                if (a == null || a.isFinishing()) {
                    return;
                }
                a.runOnUiThread(() -> {
                    if (saved == null) {
                        save.setEnabled(true);
                        Toast.makeText(a, R.string.msg_unexpected_error, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    panel.setVisibility(View.GONE);
                    Toast.makeText(a, a.getString(R.string.book_saved_to, TxtUtils.smallPathFormat(saved.getPath())), Toast.LENGTH_LONG).show();
                });
            });
        });
    }
}
