package com.foobnix.words;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.foobnix.android.utils.Dips;

import java.util.List;

public class WordsActivity extends Activity {

    private ArrayAdapter<UnknownWords.Entry> adapter;
    private TextView empty;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final int pad = Dips.dpToPx(12);

        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, 0);
        root.setFitsSystemWindows(true);

        final LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        final Button key = new Button(this);
        key.setText("Ключ DeepL");
        key.setOnClickListener(v -> WordsMenu.askKey(this, null));
        final Button share = new Button(this);
        share.setText("Поделиться");
        share.setOnClickListener(v -> {
            final Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, UnknownWords.get().exportText());
            startActivity(Intent.createChooser(intent, "Мои слова"));
        });
        actions.addView(key, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actions.addView(share, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actions);

        empty = new TextView(this);
        empty.setText("Пока пусто. Выделите слово в книге и нажмите «Отметить» или «Перевести».");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(pad, pad * 2, pad, pad);
        root.addView(empty);

        final ListView list = new ListView(this);
        adapter = new ArrayAdapter<UnknownWords.Entry>(this, android.R.layout.simple_list_item_1) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                final TextView view = (TextView) super.getView(position, convertView, parent);
                view.setText(format(getItem(position)));
                view.setPadding(pad / 2, pad / 2, pad / 2, pad / 2);
                return view;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            final UnknownWords.Entry entry = adapter.getItem(position);
            new AlertDialog.Builder(this)
                    .setMessage("Удалить «" + entry.text + "» из списка?")
                    .setPositiveButton("Удалить", (d, w) -> {
                        UnknownWords.get().remove(entry.text);
                        reload();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        setTitle("Мои слова");
    }

    @Override protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        final List<UnknownWords.Entry> entries = UnknownWords.get().list();
        adapter.clear();
        adapter.addAll(entries);
        empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static CharSequence format(final UnknownWords.Entry e) {
        final SpannableStringBuilder s = new SpannableStringBuilder();
        s.append(e.text);
        s.setSpan(new StyleSpan(Typeface.BOLD), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!e.translation.isEmpty()) {
            s.append(" — ").append(e.translation);
        }
        if (!e.sentence.isEmpty()) {
            final int start = s.length();
            s.append("\n").append(e.sentence);
            s.setSpan(new StyleSpan(Typeface.ITALIC), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }
}
