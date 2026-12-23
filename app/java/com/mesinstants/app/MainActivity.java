package com.mesinstants.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Html;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String BASE = "https://www.myinstants.com";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final int MAX_PAGES = 40;

    private static final Pattern SOUND_PATTERN = Pattern.compile(
            "small-button-background\"\\s+style=\"background-color:\\s*(#[0-9A-Fa-f]{3,8})[^\"]*\"[^>]*>\\s*</div>\\s*<button[^>]*?onclick=\"play\\('([^']+)',\\s*'[^']*',\\s*'([^']+)'\\)\"[\\s\\S]{0,900}?class=\"instant-link[^\"]*\">([^<]+)</a>");

    private static class Sound {
        final String slug;
        final String title;
        final String mp3;
        final String color;
        boolean cached = false;

        Sound(String slug, String title, String mp3, String color) {
            this.slug = slug;
            this.title = title;
            this.mp3 = mp3;
            this.color = color;
        }
    }

    private WebView web;
    private MediaPlayer player;
    private String playingSlug = null;
    private File soundsDir;
    private final ExecutorService pool = Executors.newFixedThreadPool(6);
    private volatile boolean syncing = false;
    private volatile boolean cancelRequested = false;
    private Updater updater;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        soundsDir = new File(getFilesDir(), "sounds");
        if (!soundsDir.exists()) soundsDir.mkdirs();

        updater = new Updater(this, new Updater.Listener() {
            @Override
            public void onEvent(String type, JSONObject data) {
                emit(type, data);
            }
        });

        web = new WebView(this);
        web.setBackgroundColor(0xFF0B0E14);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        web.loadUrl("file:///android_asset/www/index.html");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) {
            stopPlayback(true);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelRequested = true;
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        pool.shutdownNow();
        if (web != null) {
            web.destroy();
            web = null;
        }
    }

    // ------------------------------------------------------------------
    // JavaScript bridge
    // ------------------------------------------------------------------

    private class Bridge {

        @JavascriptInterface
        public boolean isOnline() {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm == null) return false;
                Network n = cm.getActiveNetwork();
                if (n == null) return false;
                NetworkCapabilities c = cm.getNetworkCapabilities(n);
                return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void sync(String mode, String query, int count) {
            if (syncing) return;
            syncing = true;
            cancelRequested = false;
            final String fMode = mode == null ? "trending" : mode;
            final String fQuery = query == null ? "" : query;
            final int asked = count <= 0 ? 100 : count;
            final int fLimit = Math.max(1, Math.min(1000, asked));
            final int fPages = Math.max(1, Math.min(MAX_PAGES, (fLimit + 29) / 30 + 1));
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        doSync(fMode, fQuery, fPages, fLimit);
                    } catch (Exception e) {
                        emitError("Erreur de synchronisation : " + e.getMessage());
                    } finally {
                        syncing = false;
                    }
                }
            }, "mi-sync");
            t.start();
        }

        @JavascriptInterface
        public void cancelSync() {
            cancelRequested = true;
        }

        @JavascriptInterface
        public String play(String slug) {
            if (slug == null) return "missing";
            File f = fileFor(slug);
            if (!f.exists() || f.length() == 0) return "missing";
            playingSlug = slug;
            final String fSlug = slug;
            final File fFile = f;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    playFile(fSlug, fFile);
                }
            });
            return "ok";
        }

        @JavascriptInterface
        public void stop() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (player != null) stopPlayback(true);
                }
            });
        }

        @JavascriptInterface
        public boolean deleteSound(String slug) {
            if (slug == null) return false;
            if (slug.equals(playingSlug)) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (player != null) stopPlayback(true);
                    }
                });
            }
            File f = fileFor(slug);
            return !f.exists() || f.delete();
        }

        @JavascriptInterface
        public long cacheSize() {
            long total = 0;
            File[] files = soundsDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile()) total += f.length();
                }
            }
            return total;
        }

        @JavascriptInterface
        public void toast(final String msg) {
            if (msg == null) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String appVersion() {
            return updater.currentVersion();
        }

        @JavascriptInterface
        public void checkUpdate() {
            updater.check();
        }

        @JavascriptInterface
        public void downloadUpdate(final String version, final String url) {
            updater.download(version, url);
        }

        @JavascriptInterface
        public String installUpdate() {
            return updater.install();
        }

        @JavascriptInterface
        public boolean openUpdateBrowser(String url) {
            return updater.openInBrowser(url);
        }
    }

    // ------------------------------------------------------------------
    // Playback
    // ------------------------------------------------------------------

    private void playFile(final String slug, File file) {
        try {
            if (player != null) {
                try { player.stop(); } catch (Exception ignored) {}
                try { player.release(); } catch (Exception ignored) {}
                player = null;
            }
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    if (player == m) {
                        player = null;
                        playingSlug = null;
                    }
                    try { m.release(); } catch (Exception ignored) {}
                    emitStopped();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    if (player == m) {
                        player = null;
                        playingSlug = null;
                    }
                    try { m.release(); } catch (Exception ignored) {}
                    emitStopped();
                    return true;
                }
            });
            player = mp;
            mp.start();
            emitPlaying(slug);
        } catch (Exception e) {
            playingSlug = null;
            if (player != null) {
                try { player.release(); } catch (Exception ignored) {}
                player = null;
            }
            emitStopped();
        }
    }

    private void stopPlayback(boolean notifyJs) {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        playingSlug = null;
        if (notifyJs) emitStopped();
    }

    // ------------------------------------------------------------------
    // Sync with myinstants.com
    // ------------------------------------------------------------------

    private void doSync(String mode, String query, int pages, int limit) {
        List<String> urls = new ArrayList<>();
        if ("search".equals(mode)) {
            String q;
            try {
                q = URLEncoder.encode(query.trim(), "UTF-8");
            } catch (Exception e) {
                q = query.trim();
            }
            for (int p = 1; p <= pages; p++) {
                urls.add(BASE + "/fr/search/?name=" + q + "&page=" + p);
            }
        } else {
            for (int p = 1; p <= pages; p++) {
                urls.add(BASE + "/fr/index/fr/" + (p > 1 ? "?page=" + p : ""));
            }
        }

        LinkedHashMap<String, Sound> found = new LinkedHashMap<>();
        int fetchedPages = 0;
        for (int i = 0; i < urls.size(); i++) {
            if (cancelRequested) break;
            progress("fetch", i, urls.size(), i + 1, urls.size());
            String html = fetchText(urls.get(i));
            if (html == null) {
                if (i == 0) {
                    emitError("Impossible de joindre le serveur MyInstants. Vérifiez votre connexion.");
                    return;
                }
                continue;
            }
            fetchedPages++;
            int before = found.size();
            parseSounds(html, found);
            if (i > 0 && found.size() == before) break;
            if (found.size() >= limit) break;
        }

        if (cancelRequested) {
            emitDone(new ArrayList<Sound>(), 0, 0, true);
            return;
        }
        if (found.isEmpty()) {
            if ("search".equals(mode)) {
                emitError("Aucun son trouvé pour « " + query.trim() + " ». Essayez un autre mot-clé.");
            } else {
                emitError("Aucun son trouvé sur la page MyInstants.");
            }
            return;
        }

        List<Sound> selected = new ArrayList<>(found.values());
        if (selected.size() > limit) selected = new ArrayList<>(selected.subList(0, limit));
        final List<Sound> list = selected;
        final int total = list.size();
        int already = 0;
        final List<Sound> toDownload = new ArrayList<>();
        for (Sound s : list) {
            File f = fileFor(s.slug);
            if (f.exists() && f.length() > 0) {
                s.cached = true;
                already++;
            } else {
                toDownload.add(s);
            }
        }
        final AtomicInteger done = new AtomicInteger(already);
        final AtomicInteger cached = new AtomicInteger(already);
        final AtomicInteger failed = new AtomicInteger(0);
        progress("download", done.get(), total, pages, pages);

        if (!toDownload.isEmpty()) {
            final CountDownLatch latch = new CountDownLatch(toDownload.size());
            for (final Sound s : toDownload) {
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (!cancelRequested) {
                                boolean ok = downloadFile(BASE + encodePath(s.mp3), fileFor(s.slug));
                                s.cached = ok;
                                if (ok) cached.incrementAndGet();
                                else failed.incrementAndGet();
                            }
                        } catch (Exception e) {
                            failed.incrementAndGet();
                        } finally {
                            int d = done.incrementAndGet();
                            progress("download", d, total, pages, pages);
                            latch.countDown();
                        }
                    }
                });
            }
            try {
                latch.await();
            } catch (InterruptedException ignored) {
            }
        }

        int okCount = 0;
        List<Sound> result = new ArrayList<>();
        for (Sound s : list) {
            if (s.cached) {
                result.add(s);
                okCount++;
            }
        }
        emitDone(result, total, total - okCount, cancelRequested || cancelRequested);
    }

    private void parseSounds(String html, Map<String, Sound> out) {
        Matcher m = SOUND_PATTERN.matcher(html);
        while (m.find()) {
            String color = m.group(1).trim();
            String mp3 = m.group(2).trim();
            String slug = m.group(3).trim();
            String rawTitle = m.group(4);
            if (!mp3.startsWith("/media/sounds/")) continue;
            String title;
            try {
                title = Html.fromHtml(rawTitle, Html.FROM_HTML_MODE_LEGACY).toString().trim();
            } catch (Exception e) {
                title = rawTitle.trim();
            }
            slug = slug.replaceAll("[^a-zA-Z0-9_-]", "-");
            if (slug.isEmpty()) {
                String base = mp3.substring(mp3.lastIndexOf('/') + 1);
                int dot = base.lastIndexOf('.');
                if (dot > 0) base = base.substring(0, dot);
                slug = base.replaceAll("[^a-zA-Z0-9_-]", "-");
            }
            if (slug.isEmpty()) continue;
            if (title.isEmpty()) title = slug;
            if (!out.containsKey(slug)) {
                out.put(slug, new Sound(slug, title, mp3, color));
            }
        }
    }

    private static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (char c : path.toCharArray()) {
            if (c == ' ') sb.append("%20");
            else if (c == '\'') sb.append("%27");
            else sb.append(c);
        }
        return sb.toString();
    }

    private File fileFor(String slug) {
        return new File(soundsDir, slug.replaceAll("[^a-zA-Z0-9._-]", "_") + ".mp3");
    }

    private String fetchText(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            conn.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.6");
            int code = conn.getResponseCode();
            if (code != 200) return null;
            InputStream in = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) != -1) sb.append(buf, 0, n);
            br.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean downloadFile(String urlStr, File dest) {
        HttpURLConnection conn = null;
        File tmp = new File(dest.getAbsolutePath() + ".tmp");
        FileOutputStream fos = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code != 200) return false;
            String ct = conn.getContentType();
            if (ct != null && ct.startsWith("text/")) return false;
            InputStream in = conn.getInputStream();
            fos = new FileOutputStream(tmp);
            byte[] buf = new byte[8192];
            int n;
            int written = 0;
            while ((n = in.read(buf)) != -1) {
                fos.write(buf, 0, n);
                written += n;
                if (cancelRequested) break;
            }
            fos.flush();
            fos.close();
            fos = null;
            in.close();
            if (cancelRequested || written < 500) {
                tmp.delete();
                return false;
            }
            if (dest.exists()) dest.delete();
            return tmp.renameTo(dest);
        } catch (Exception e) {
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
            tmp.delete();
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ------------------------------------------------------------------
    // Events to the WebView
    // ------------------------------------------------------------------

    private void progress(String phase, int done, int total, int page, int pages) {
        try {
            JSONObject o = new JSONObject();
            o.put("phase", phase);
            o.put("done", done);
            o.put("total", total);
            o.put("page", page);
            o.put("pages", pages);
            emit("progress", o);
        } catch (Exception ignored) {
        }
    }

    private void emitDone(List<Sound> sounds, int total, int failed, boolean cancelled) {
        try {
            JSONArray arr = new JSONArray();
            for (Sound s : sounds) {
                JSONObject o = new JSONObject();
                o.put("slug", s.slug);
                o.put("title", s.title);
                o.put("mp3", s.mp3);
                o.put("color", s.color);
                arr.put(o);
            }
            JSONObject d = new JSONObject();
            d.put("sounds", arr);
            d.put("total", total);
            d.put("cached", sounds.size());
            d.put("failed", failed);
            d.put("cancelled", cancelled);
            emit("done", d);
        } catch (Exception ignored) {
        }
    }

    private void emitError(String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("message", message);
            emit("error", o);
        } catch (Exception ignored) {
        }
    }

    private void emitPlaying(String slug) {
        try {
            JSONObject o = new JSONObject();
            o.put("slug", slug);
            emit("playing", o);
        } catch (Exception ignored) {
        }
    }

    private void emitStopped() {
        emit("stopped", new JSONObject());
    }

    private void emit(String type, JSONObject data) {
        if (web == null) return;
        final String js = "window.onNativeEvent&&window.onNativeEvent(" + JSONObject.quote(type) + "," + data.toString() + ");";
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web != null) {
                    try {
                        web.evaluateJavascript(js, null);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }
}
