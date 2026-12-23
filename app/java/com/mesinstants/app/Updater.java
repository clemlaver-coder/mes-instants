package com.mesinstants.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

/**
 * Mises à jour depuis les versions GitHub du dépôt mes-instants.
 * La version publiée est cherchée sur plusieurs adresses (API GitHub, page
 * des versions, flux Atom, fichier version.json) pour résister aux blocages.
 */
class Updater {

    interface Listener {
        void onEvent(String type, JSONObject data);
    }

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final String REPO = "clemlaver-coder/mes-instants";
    private static final String RELEASE_API =
            "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String APK_URL_PREFIX =
            "https://github.com/" + REPO + "/releases/download/";
    private static final String RAW_APK_BASE =
            "https://raw.githubusercontent.com/" + REPO + "/main/";
    private static final String RELEASES_LATEST =
            "https://github.com/" + REPO + "/releases/latest";
    private static final String RELEASES_ATOM =
            "https://github.com/" + REPO + "/releases.atom";
    private static final String VERSION_RAW =
            "https://raw.githubusercontent.com/" + REPO + "/main/version.json";

    private final Context ctx;
    private final Listener listener;
    private volatile boolean downloading = false;
    private volatile int lastCode = 0;

    Updater(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
    }

    String currentVersion() {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    private File updateApkFile() {
        return new File(new File(ctx.getCacheDir(), "update"), "MesInstants-update.apk");
    }

    void check() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                doCheck();
            }
        }, "mi-update-check");
        t.start();
    }

    void download(final String version, final String url) {
        if (downloading) return;
        final String ver = cleanVersion(version);
        final List<String> candidates = new ArrayList<>();
        if (url != null && url.startsWith(APK_URL_PREFIX) && url.endsWith(".apk")) {
            candidates.add(url);
        }
        if (!ver.isEmpty()) {
            String release = APK_URL_PREFIX + "v" + ver + "/MesInstants-" + ver + ".apk";
            if (!candidates.contains(release)) candidates.add(release);
            String raw = RAW_APK_BASE + "MesInstants-" + ver + ".apk";
            if (!candidates.contains(raw)) candidates.add(raw);
        }
        if (candidates.isEmpty()) {
            emitError("Lien de mise à jour invalide.");
            return;
        }
        downloading = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    boolean ok = false;
                    for (int i = 0; i < candidates.size() && !ok; i++) {
                        ok = doDownload(candidates.get(i));
                    }
                    if (ok) {
                        emitReady(version);
                    } else {
                        emitError("Téléchargement de la mise à jour impossible. Touchez « Ouvrir dans le navigateur ».");
                    }
                } catch (Exception e) {
                    emitError("Téléchargement de la mise à jour impossible. Touchez « Ouvrir dans le navigateur ».");
                } finally {
                    downloading = false;
                }
            }
        }, "mi-update-download");
        t.start();
    }

    // Ouvre la page de téléchargement dans le navigateur du téléphone (secours).
    boolean openInBrowser(String url) {
        String target = RELEASES_LATEST;
        if (url != null && url.startsWith(APK_URL_PREFIX) && url.endsWith(".apk")) {
            target = url;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(target));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            emitError("Aucun navigateur disponible sur ce téléphone.");
            return false;
        }
    }

    String install() {
        final File apk = updateApkFile();
        if (!apk.exists() || apk.length() < 10000 || !isValidApk(apk)) return "missing";
        final boolean needPermission =
                Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls();
        final Context app = ctx;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (needPermission) {
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + app.getPackageName()));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        app.startActivity(i);
                        return;
                    }
                    ApkProvider.setApkFile(apk);
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(ApkProvider.CONTENT_URI, ApkProvider.MIME);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    app.startActivity(i);
                } catch (Exception e) {
                    emitError(needPermission
                            ? "Réglage d'installation introuvable sur ce téléphone."
                            : "Aucun installateur disponible sur ce téléphone.");
                }
            }
        });
        return needPermission ? "permission" : "ok";
    }

    // ------------------------------------------------------------------
    // Vérification de la dernière version
    // ------------------------------------------------------------------

    private static class ReleaseInfo {
        String tag = "";
        String url = "";
        String notes = "";
        long size = 0;
    }

    private static class HttpText {
        final int code;
        final String body;

        HttpText(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static String cleanVersion(String v) {
        if (v == null) return "";
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        return v;
    }

    private static boolean isNewer(String latest, String current) {
        String[] a = cleanVersion(latest).split("[^0-9]+");
        String[] b = cleanVersion(current).split("[^0-9]+");
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = 0, y = 0;
            try {
                if (i < a.length && !a[i].isEmpty()) x = Integer.parseInt(a[i]);
            } catch (Exception ignored) {
            }
            try {
                if (i < b.length && !b[i].isEmpty()) y = Integer.parseInt(b[i]);
            } catch (Exception ignored) {
            }
            if (x != y) return x > y;
        }
        return false;
    }

    private ReleaseInfo fromTag(String rawTag, String notes) {
        String ver = cleanVersion(rawTag);
        if (ver.isEmpty()) return null;
        ReleaseInfo info = new ReleaseInfo();
        info.tag = ver;
        info.url = APK_URL_PREFIX + "v" + ver + "/MesInstants-" + ver + ".apk";
        info.notes = notes == null ? "" : notes;
        return info;
    }

    private void doCheck() {
        String current = currentVersion();
        lastCode = 0;
        ReleaseInfo rel = fetchFromApi();
        if (rel == null) rel = fetchFromRedirect();
        if (rel == null) rel = fetchFromAtom();
        if (rel == null) rel = fetchFromRaw();
        if (rel == null) {
            int code = lastCode;
            if (code == 403 || code == 429) {
                emitError("GitHub limite les demandes pour le moment (code " + code + "). Réessayez dans quelques minutes.");
            } else if (code > 0 && code != 200) {
                emitError("Impossible de joindre GitHub (code " + code + "). Vérifiez votre connexion.");
            } else {
                emitError("Impossible de joindre GitHub. Vérifiez votre connexion.");
            }
            return;
        }
        try {
            if (!isNewer(rel.tag, current)) {
                JSONObject o = new JSONObject();
                o.put("current", current);
                emit("update-none", o);
                return;
            }
            JSONObject o = new JSONObject();
            o.put("available", true);
            o.put("version", rel.tag);
            o.put("current", current);
            o.put("url", rel.url);
            o.put("size", rel.size);
            String notes = rel.notes == null ? "" : rel.notes;
            o.put("notes", notes.length() > 400 ? notes.substring(0, 400) : notes);
            emit("update", o);
        } catch (Exception e) {
            emitError("Impossible de vérifier la mise à jour.");
        }
    }

    private ReleaseInfo fetchFromApi() {
        HttpText r = httpGet(RELEASE_API, "application/vnd.github+json");
        lastCode = r.code;
        if (r.code != 200 || r.body == null) return null;
        try {
            JSONObject o = new JSONObject(r.body);
            ReleaseInfo info = new ReleaseInfo();
            info.tag = cleanVersion(o.optString("tag_name", ""));
            info.notes = o.optString("body", "");
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    if (name.endsWith(".apk")) {
                        info.url = a.optString("browser_download_url", "");
                        info.size = a.optLong("size", 0);
                        break;
                    }
                }
            }
            if (info.tag.isEmpty() || info.url.isEmpty()) return null;
            return info;
        } catch (Exception e) {
            return null;
        }
    }

    private ReleaseInfo fetchFromRedirect() {
        String url = RELEASES_LATEST;
        for (int i = 0; i < 4; i++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(12000);
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", UA);
                int code = conn.getResponseCode();
                lastCode = code;
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    if (loc.startsWith("/")) loc = "https://github.com" + loc;
                    int idx = loc.indexOf("/releases/tag/");
                    if (idx >= 0) {
                        String tag = loc.substring(idx + "/releases/tag/".length());
                        int cut = tag.indexOf('?');
                        if (cut >= 0) tag = tag.substring(0, cut);
                        cut = tag.indexOf('#');
                        if (cut >= 0) tag = tag.substring(0, cut);
                        return fromTag(tag, "");
                    }
                    url = loc;
                    continue;
                }
                if (code == 200) {
                    int idx = url.indexOf("/releases/tag/");
                    if (idx >= 0) return fromTag(url.substring(idx + "/releases/tag/".length()), "");
                }
                return null;
            } catch (Exception e) {
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private ReleaseInfo fetchFromAtom() {
        HttpText r = httpGet(RELEASES_ATOM, "application/atom+xml,application/xml,text/xml,*/*");
        lastCode = r.code;
        if (r.code != 200 || r.body == null) return null;
        return fromTag(tagFromText(r.body), "");
    }

    // Extrait le premier tag d'un lien .../releases/tag/vX.Y dans un texte.
    private static String tagFromText(String text) {
        String mark = "/releases/tag/";
        int i = text.indexOf(mark);
        if (i < 0) return null;
        int start = i + mark.length();
        int end = start;
        while (end < text.length() && end - start < 24) {
            char c = text.charAt(end);
            if (c == '"' || c == '<' || c == '>' || c == '?' || c == '#' || c <= ' ') break;
            end++;
        }
        return end > start ? text.substring(start, end) : null;
    }

    private ReleaseInfo fetchFromRaw() {
        HttpText r = httpGet(VERSION_RAW, "application/json");
        lastCode = r.code;
        if (r.code != 200 || r.body == null) return null;
        try {
            JSONObject o = new JSONObject(r.body);
            return fromTag(o.optString("version", ""), o.optString("notes", ""));
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Téléchargement de l'APK
    // ------------------------------------------------------------------

    private boolean doDownload(String urlStr) {
        HttpURLConnection conn = null;
        File dst = updateApkFile();
        File dir = dst.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        FileOutputStream fos = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/vnd.android.package-archive,*/*");
            int code = conn.getResponseCode();
            if (code != 200) return false;
            long total = conn.getContentLength();
            InputStream in = conn.getInputStream();
            fos = new FileOutputStream(tmp);
            byte[] buf = new byte[8192];
            int n;
            long written = 0;
            long lastEmit = 0;
            while ((n = in.read(buf)) != -1) {
                fos.write(buf, 0, n);
                written += n;
                if (written - lastEmit >= 16384 || (total > 0 && written >= total)) {
                    lastEmit = written;
                    emitProgress(written, total);
                }
            }
            fos.flush();
            fos.close();
            fos = null;
            in.close();
            if (written < 10000) {
                tmp.delete();
                return false;
            }
            if (total > 0 && written != total) {
                tmp.delete();
                return false;
            }
            if (!isValidApk(tmp)) {
                tmp.delete();
                return false;
            }
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) return false;
            emitProgress(written, total > 0 ? total : written);
            return true;
        } catch (Exception e) {
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {
            }
            tmp.delete();
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // Vérifie que le fichier est bien un APK complet (archive ZIP avec manifeste et code).
    private static boolean isValidApk(File f) {
        FileInputStream in = null;
        ZipFile z = null;
        try {
            byte[] head = new byte[4];
            in = new FileInputStream(f);
            int n = in.read(head);
            if (n < 4 || head[0] != 'P' || head[1] != 'K' || head[2] != 3 || head[3] != 4) return false;
            z = new ZipFile(f);
            return z.getEntry("AndroidManifest.xml") != null 
                    && z.getEntry("classes.dex") != null
                    && z.getEntry("META-INF/MANIFEST.MF") != null;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (z != null) z.close(); } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------------
    // Requêtes et événements
    // ------------------------------------------------------------------

    private HttpText httpGet(String urlStr, String accept) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", accept);
            conn.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.6");
            int code = conn.getResponseCode();
            if (code != 200) return new HttpText(code, null);
            InputStream in = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) != -1) sb.append(buf, 0, n);
            br.close();
            return new HttpText(code, sb.toString());
        } catch (Exception e) {
            return new HttpText(-1, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void emitProgress(long done, long total) {
        try {
            JSONObject o = new JSONObject();
            o.put("done", done);
            o.put("total", total);
            emit("update-progress", o);
        } catch (Exception ignored) {
        }
    }

    private void emitReady(String version) {
        try {
            JSONObject o = new JSONObject();
            o.put("version", version);
            emit("update-ready", o);
        } catch (Exception ignored) {
        }
    }

    private void emitError(String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("message", message);
            emit("update-error", o);
        } catch (Exception ignored) {
        }
    }

    private void emit(String type, JSONObject data) {
        if (listener != null) listener.onEvent(type, data);
    }
}
