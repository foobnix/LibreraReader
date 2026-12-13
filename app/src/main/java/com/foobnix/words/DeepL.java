package com.foobnix.words;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.foobnix.android.utils.LOG;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class DeepL {

    public interface Callback {
        void onResult(String translation, String error);
    }

    private static final String PREFS = "unknown_words";
    private static final String KEY = "deepl_key";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static OkHttpClient client;

    public static String getKey(final Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").trim();
    }

    public static void setKey(final Context c, final String key) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, key == null ? "" : key.trim()).apply();
    }

    private static synchronized OkHttpClient client() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .build();
        }
        return client;
    }

    public static void translate(final Context c, final String text, final String context, final Callback callback) {
        final String key = getKey(c);
        final Handler main = new Handler(Looper.getMainLooper());
        if (key.isEmpty()) {
            callback.onResult(null, "Нет ключа DeepL");
            return;
        }
        new Thread("@T DeepL") {
            @Override public void run() {
                String result = null;
                String error = null;
                try {
                    final String host = key.endsWith(":fx") ? "https://api-free.deepl.com" : "https://api.deepl.com";
                    final JSONObject body = new JSONObject();
                    body.put("text", new JSONArray().put(text));
                    body.put("source_lang", "EN");
                    body.put("target_lang", "RU");
                    if (context != null && !context.trim().isEmpty() && !context.trim().equals(text.trim())) {
                        body.put("context", context.trim());
                    }
                    final Request request = new Request.Builder()
                            .url(host + "/v2/translate")
                            .header("Authorization", "DeepL-Auth-Key " + key)
                            .post(RequestBody.create(JSON, body.toString()))
                            .build();
                    try (Response response = client().newCall(request).execute()) {
                        final String raw = response.body() != null ? response.body().string() : "";
                        if (response.isSuccessful()) {
                            final JSONArray translations = new JSONObject(raw).getJSONArray("translations");
                            result = translations.getJSONObject(0).optString("text");
                        } else if (response.code() == 403) {
                            error = "DeepL: неверный ключ (403)";
                        } else if (response.code() == 456) {
                            error = "DeepL: исчерпан лимит символов (456)";
                        } else {
                            error = "DeepL: ошибка " + response.code();
                        }
                    }
                } catch (Throwable e) {
                    LOG.e(e);
                    error = "Нет связи с DeepL";
                }
                final String r = result;
                final String err = error;
                main.post(() -> callback.onResult(r, err));
            }
        }.start();
    }
}
