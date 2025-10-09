package org.telegram.messenger;

import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Local store for verified usernames in 100GRAM.
 * Data is stored per-app in SharedPreferences and is not synced to server.
 */
public final class VerifiedUsersStore {
    private static final String PREFS = "verified_users_store";
    private static final String KEY_SET = "verified_usernames";
    private static final String KEY_URL = "verified_list_url";
    private static final String KEY_URL_ETAG = "verified_list_url_etag";
    private static final String KEY_URL_LAST = "verified_list_url_last";
    private static volatile Set<String> cache;
    private static volatile boolean assetsLoaded;

    private VerifiedUsersStore() {}

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, 0);
    }

    private static void ensureLoaded() {
        if (cache != null) return;
        synchronized (VerifiedUsersStore.class) {
            if (cache == null) {
                Set<String> set = prefs().getStringSet(KEY_SET, new HashSet<>());
                cache = new HashSet<>(set);
            }
        }
    }

    public static void loadFromAssetsIfNeeded() {
        if (assetsLoaded) return;
        synchronized (VerifiedUsersStore.class) {
            if (assetsLoaded) return;
            assetsLoaded = true;
            try {
                final String fileName = "verified.json";
                java.io.InputStream in = ApplicationLoader.applicationContext.getAssets().open(fileName);
                java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                String json = sb.toString();
                org.json.JSONObject obj = new org.json.JSONObject(json);
                org.json.JSONArray arr = obj.optJSONArray("verified");
                if (arr != null) {
                    ensureLoaded();
                    for (int i = 0; i < arr.length(); i++) {
                        String u = arr.optString(i, null);
                        if (u != null && !u.isEmpty()) {
                            cache.add(u.toLowerCase(Locale.US));
                        }
                    }
                    prefs().edit().putStringSet(KEY_SET, new HashSet<>(cache)).apply();
                }
            } catch (Throwable ignore) {
                // no asset provided — ignore
            }
        }
    }

    public static boolean isVerified(String username) {
        if (TextUtils.isEmpty(username)) return false;
        ensureLoaded();
        return cache.contains(username.toLowerCase(Locale.US));
    }

    public static void setVerified(String username, boolean verified) {
        if (TextUtils.isEmpty(username)) return;
        ensureLoaded();
        String key = username.toLowerCase(Locale.US);
        if (verified) {
            cache.add(key);
        } else {
            cache.remove(key);
        }
        prefs().edit().putStringSet(KEY_SET, new HashSet<>(cache)).apply();
    }

    public static void setRemoteUrl(String url) {
        if (TextUtils.isEmpty(url)) return;
        prefs().edit().putString(KEY_URL, url).apply();
    }

    public static void fetchFromRemoteIfNeeded() {
        String url = prefs().getString(KEY_URL, null);
        if (TextUtils.isEmpty(url)) return;
        long last = prefs().getLong(KEY_URL_LAST, 0);
        // refresh at most once per 6 hours
        if (System.currentTimeMillis() - last < 6L * 60L * 60L * 1000L) return;
        AndroidUtilities.runOnUIThread(() -> new Thread(() -> {
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                String etag = prefs().getString(KEY_URL_ETAG, null);
                if (etag != null) conn.setRequestProperty("If-None-Match", etag);
                conn.connect();
                int code = conn.getResponseCode();
                if (code == 304) {
                    prefs().edit().putLong(KEY_URL_LAST, System.currentTimeMillis()).apply();
                    conn.disconnect();
                    return;
                }
                if (code / 100 == 2) {
                    java.io.InputStream in = conn.getInputStream();
                    java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in));
                    StringBuilder sb = new StringBuilder();
                    String line; while ((line = reader.readLine()) != null) sb.append(line);
                    reader.close();
                    String json = sb.toString();
                    org.json.JSONObject obj = new org.json.JSONObject(json);
                    org.json.JSONArray arr = obj.optJSONArray("verified");
                    if (arr != null) {
                        ensureLoaded();
                        HashSet<String> fresh = new HashSet<>();
                        for (int i = 0; i < arr.length(); i++) {
                            String u = arr.optString(i, null);
                            if (u != null && !u.isEmpty()) fresh.add(u.toLowerCase(Locale.US));
                        }
                        cache.clear();
                        cache.addAll(fresh);
                        prefs().edit().putStringSet(KEY_SET, new HashSet<>(cache)).apply();
                    }
                    String newEtag = conn.getHeaderField("ETag");
                    if (newEtag != null) prefs().edit().putString(KEY_URL_ETAG, newEtag).apply();
                    prefs().edit().putLong(KEY_URL_LAST, System.currentTimeMillis()).apply();
                }
                conn.disconnect();
            } catch (Throwable ignore) {}
        }).start());
    }
}


