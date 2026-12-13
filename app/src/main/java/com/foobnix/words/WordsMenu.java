package com.foobnix.words;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.foobnix.android.utils.Dips;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.view.DragingPopup;
import com.foobnix.pdf.info.wrapper.DocumentController;

public class WordsMenu {

    public static void show(final FrameLayout anchor, final DocumentController controller) {
        final String selected = AppState.get().selectedText == null ? "" : AppState.get().selectedText.trim();
        if (selected.isEmpty()) {
            return;
        }
        final String sentence = safeSentence(controller);
        final String book = safeTitle(controller);
        final Context c = anchor.getContext();

        new DragingPopup(c.getString(R.string.text), anchor, 300, 260) {
            @Override public View getContentView(LayoutInflater inflater) {
                final int pad = Dips.dpToPx(10);

                final LinearLayout root = new LinearLayout(c);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setPadding(pad, pad / 2, pad, pad / 2);

                final TextView text = new TextView(c);
                text.setText(selected);
                text.setTextSize(17);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setMaxLines(4);
                text.setTextIsSelectable(true);
                root.addView(text);

                final TextView translation = new TextView(c);
                translation.setTextSize(16);
                translation.setPadding(0, pad / 2, 0, pad / 2);
                translation.setTextIsSelectable(true);
                translation.setVisibility(View.GONE);
                final ScrollView scroll = new ScrollView(c);
                scroll.addView(translation);
                root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

                final LinearLayout buttons = new LinearLayout(c);
                buttons.setOrientation(LinearLayout.HORIZONTAL);
                buttons.setGravity(Gravity.CENTER_VERTICAL);
                root.addView(buttons, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                final boolean marked = UnknownWords.get().contains(selected);
                final TextView mark = button(c, marked ? "Снять пометку" : "Отметить");
                final TextView translate = button(c, "Перевести");
                final TextView copy = button(c, "Копировать");
                buttons.addView(mark, weight());
                buttons.addView(translate, weight());
                buttons.addView(copy, weight());

                mark.setOnClickListener(v -> {
                    if (UnknownWords.get().contains(selected)) {
                        UnknownWords.get().remove(selected);
                        Toast.makeText(c, "Пометка снята", Toast.LENGTH_SHORT).show();
                    } else {
                        UnknownWords.get().add(selected, sentence, null, book);
                    }
                    closeDialog();
                    refresh(controller);
                });

                translate.setOnClickListener(v -> runTranslate(c, controller, selected, sentence, book, translation));

                copy.setOnClickListener(v -> {
                    final ClipboardManager clipboard = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("text", selected));
                    Toast.makeText(c, c.getString(R.string.copied_text), Toast.LENGTH_SHORT).show();
                    closeDialog();
                    controller.clearSelectedText();
                });
                return root;
            }
        }.show("words", true).setOnCloseListener(() -> {
            AppState.get().selectedText = null;
            controller.clearSelectedText();
        });
    }

    private static void runTranslate(final Context c, final DocumentController controller, final String selected,
                                     final String sentence, final String book, final TextView out) {
        if (DeepL.getKey(c).isEmpty()) {
            askKey(c, () -> runTranslate(c, controller, selected, sentence, book, out));
            return;
        }
        out.setVisibility(View.VISIBLE);
        out.setText("Перевожу…");
        final boolean single = UnknownWords.isWord(selected);
        DeepL.translate(c, selected, single ? sentence : null, (result, error) -> {
            if (result == null) {
                out.setText(error);
                return;
            }
            out.setText(result);
            if (single) {
                UnknownWords.get().add(selected, sentence, result, book);
                refresh(controller);
            }
        });
    }

    public static void askKey(final Context c, final Runnable then) {
        final EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setHint("xxxxxxxx-xxxx-…:fx");
        input.setText(DeepL.getKey(c));
        new AlertDialog.Builder(c)
                .setTitle("Ключ DeepL API")
                .setMessage("Ключ из личного кабинета DeepL (Account → API Keys). Хранится только на этом телефоне.")
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    DeepL.setKey(c, input.getText().toString());
                    if (then != null && !DeepL.getKey(c).isEmpty()) {
                        then.run();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void refresh(final DocumentController controller) {
        try {
            controller.redrawPage();
        } catch (Throwable ignored) {
        }
    }

    private static String safeSentence(final DocumentController controller) {
        try {
            final String s = controller.getSelectionSentence();
            return s == null ? "" : s;
        } catch (Throwable e) {
            return "";
        }
    }

    private static String safeTitle(final DocumentController controller) {
        try {
            final String s = controller.getTitle();
            return s == null ? "" : s;
        } catch (Throwable e) {
            return "";
        }
    }

    private static TextView button(final Context c, final String label) {
        final TextView b = new TextView(c, null, 0, R.style.textLink);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(15);
        b.setMinHeight(Dips.dpToPx(44));
        b.setBackgroundResource(android.R.drawable.list_selector_background);
        return b;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }
}
