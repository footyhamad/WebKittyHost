package com.arabpixel.webkittyhost;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Talks to GitHub: reads the commit feed, downloads source snapshots and swaps them into place. */
public final class Updater {

    public static final String REPO = "ArabPixel/WebKitty";
    public static final String APP_REPO = "footyhamad/WebKittyHost";
    private static final String API = "https://api.github.com/repos/" + REPO + "/commits?per_page=50";
    private static final String APP_RELEASE_API = "https://api.github.com/repos/" + APP_REPO + "/releases/latest";
    private static final String ZIP_BASE = "https://codeload.github.com/" + REPO + "/zip/";
    private static final String PREFS = "webkitty";
    private static final String USER_AGENT = "WebKittyHost-Android";
    private static final String STAGING = "webkitty-stage";

    private Updater() {
    }

    public static final class Commit {
        public final String sha;
        public final String shortSha;
        public final String message;
        public final String date;

        Commit(String sha, String message, String date) {
            this.sha = sha;
            this.shortSha = sha.length() > 7 ? sha.substring(0, 7) : sha;
            this.message = message;
            this.date = date;
        }

        /** e.g. "2026-11-25 13:46 — keep test mode on…" */
        public String describe() {
            return date + "  \u2022  " + message.replace("\n", " ");
        }
    }

    // ---------------------------------------------------------------- GitHub

    public static List<Commit> fetchCommits() throws Exception {
        String body = httpText(API);
        JSONArray array = new JSONArray(body);
        List<Commit> commits = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            String sha = item.getString("sha");
            JSONObject commit = item.getJSONObject("commit");
            String rawDate = commit.getJSONObject("author").optString("date",
                    commit.getJSONObject("committer").optString("date", ""));
            String message = commit.getString("message").trim();
            commits.add(new Commit(sha, message, formatDate(rawDate)));
        }
        return commits;
    }

    /** Latest published release of the app itself (this repository). */
    public static final class AppRelease {
        public final String tag;
        public final String version;
        public final String notes;
        public final String apkUrl;
        public final String pageUrl;

        AppRelease(String tag, String notes, String apkUrl, String pageUrl) {
            this.tag = tag;
            this.version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.pageUrl = pageUrl;
        }
    }

    public static AppRelease fetchLatestRelease() throws Exception {
        String body = httpText(APP_RELEASE_API);
        JSONObject release = new JSONObject(body);
        String tag = release.optString("tag_name", "").trim();
        String notes = release.optString("body", "").trim();
        String pageUrl = release.optString("html_url", "").trim();
        String apkUrl = "";
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.optString("name", "");
                if (name.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url", "").trim();
                    if (name.equalsIgnoreCase("WebKittyHost.apk")) {
                        break;
                    }
                }
            }
        }
        if (tag.isEmpty()) {
            throw new IOException("Latest release on GitHub has no version tag");
        }
        return new AppRelease(tag, notes, apkUrl, pageUrl);
    }

    /** True when version {@code latest} is higher than {@code current}, e.g. "v1.4" over "1.3". */
    public static boolean isNewer(String latest, String current) {
        int[] a = versionParts(latest);
        int[] b = versionParts(current);
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }

    private static int[] versionParts(String version) {
        String text = version == null ? "" : version.trim();
        if (text.startsWith("v") || text.startsWith("V")) {
            text = text.substring(1);
        }
        String[] pieces = text.split("\\.");
        int[] parts = new int[pieces.length];
        for (int i = 0; i < pieces.length; i++) {
            String digits = pieces[i];
            int end = 0;
            while (end < digits.length() && Character.isDigit(digits.charAt(end))) {
                end++;
            }
            try {
                parts[i] = end == 0 ? 0 : Integer.parseInt(digits.substring(0, end));
            } catch (NumberFormatException e) {
                parts[i] = 0;
            }
        }
        return parts;
    }

    /** Commits newer than the installed snapshot, newest first. */
    public static List<Commit> pending(Context ctx, List<Commit> commits) {
        String installed = installedSha(ctx);
        if (installed.isEmpty()) {
            return commits;
        }
        for (int i = 0; i < commits.size(); i++) {
            if (commits.get(i).sha.equals(installed)) {
                return commits.subList(0, i);
            }
        }
        // Installed commit fell out of the 50-entry window: show the newest batch.
        return commits.subList(0, Math.min(5, commits.size()));
    }

    // -------------------------------------------------------------- snapshot

    public static File webRoot(Context ctx) {
        return new File(ctx.getFilesDir(), "webkitty");
    }

    public static boolean isInstalled(Context ctx) {
        return new File(webRoot(ctx), "index.html").isFile();
    }

    /** True when the active copy came from a local zip/folder instead of GitHub. */
    public static boolean isLocal(Context ctx) {
        return "local".equals(prefs(ctx).getString("source", ""));
    }

    public static String installedSha(Context ctx) {
        return prefs(ctx).getString("sha", "");
    }

    public static String installedSummary(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (!isInstalled(ctx)) {
            return "Not downloaded yet";
        }
        if (isLocal(ctx)) {
            return "Local build (" + p.getString("date", "?") + ")\nNot tracked against GitHub";
        }
        String sha = p.getString("sha_short", "?");
        String date = p.getString("date", "?");
        String message = p.getString("message", "?");
        return "Installed " + sha + " (" + date + ")\n" + message;
    }

    /** Downloads the source archive for {@code commit} and makes it the active snapshot. */
    public static void install(Context ctx, Commit commit) throws Exception {
        Logs.add("Downloading source for " + commit.sha.substring(0, 7) + "…");
        File zip = new File(ctx.getCacheDir(), "webkitty-snapshot.zip");
        long bytes = httpDownload(ZIP_BASE + commit.sha, zip);
        Logs.add("Downloaded " + (bytes / 1024 / 1024) + " MB, unpacking…");

        File staging = new File(ctx.getCacheDir(), STAGING);
        deleteRecursive(staging);
        try (InputStream in = new BufferedInputStream(new FileInputStream(zip))) {
            unzip(in, staging, true);
        }
        if (!new File(staging, "index.html").isFile()) {
            deleteRecursive(staging);
            throw new IOException("Archive did not contain index.html");
        }
        swapIntoPlace(ctx, staging);
        zip.delete();

        prefs(ctx).edit()
                .putString("sha", commit.sha)
                .putString("sha_short", commit.shortSha)
                .putString("date", commit.date)
                .putString("message", commit.message)
                .putString("source", "github")
                .apply();
        Logs.add("Source updated to " + commit.shortSha);
        // Custom payloads and HENs live in filesDir/custom, outside the web snapshot, so the
        // swap above cannot remove them. The server injects them into the new source on the fly.
        String kept = Customs.keptNote(ctx);
        if (!kept.isEmpty()) {
            Logs.add(kept + " in " + commit.shortSha);
        }
    }

    // ----------------------------------------------------------- local builds

    /** Imports a .zip the user picked. Returns the number of files in the new snapshot. */
    public static int importZip(Context ctx, Uri uri) throws Exception {
        File staging = new File(ctx.getCacheDir(), STAGING);
        deleteRecursive(staging);
        staging.mkdirs();
        int files;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Could not open the selected file");
            }
            files = unzip(in, staging, false);
        }
        return finishLocalImport(ctx, staging, files);
    }

    /** Imports a folder the user picked with the system folder picker. */
    public static int importTree(Context ctx, Uri treeUri) throws Exception {
        String rootId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri rootChildren = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId);

        Uri sourceChildren = rootChildren;
        if (!hasIndexHtml(ctx, rootChildren)) {
            String onlyDir = singleSubdirectory(ctx, rootChildren);
            if (onlyDir != null) {
                Uri nested = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, onlyDir);
                if (hasIndexHtml(ctx, nested)) {
                    sourceChildren = nested;
                }
            }
        }

        File staging = new File(ctx.getCacheDir(), STAGING);
        deleteRecursive(staging);
        staging.mkdirs();
        int files = copyChildren(ctx, treeUri, sourceChildren, staging);
        return finishLocalImport(ctx, staging, files);
    }

    private static int finishLocalImport(Context ctx, File staging, int files) throws Exception {
        promoteSingleChild(staging);
        if (!new File(staging, "index.html").isFile()) {
            deleteRecursive(staging);
            throw new IOException("That build has no index.html at its top level");
        }
        swapIntoPlace(ctx, staging);
        prefs(ctx).edit()
                .putString("sha", "")
                .putString("sha_short", "local")
                .putString("date", formatDate(null))
                .putString("message", "Local build imported")
                .putString("source", "local")
                .apply();
        Logs.add("Loaded a local build (" + files + " files)");
        String kept = Customs.keptNote(ctx);
        if (!kept.isEmpty()) {
            Logs.add(kept + " in the local build");
        }
        return files;
    }

    /** If the archive/folder wrapped everything in one directory, lift its contents up. */
    private static void promoteSingleChild(File dir) {
        if (new File(dir, "index.html").isFile()) {
            return;
        }
        File only = null;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    if (only != null) {
                        return; // more than one directory: ambiguous, leave it alone
                    }
                    only = child;
                }
            }
        }
        if (only == null || !new File(only, "index.html").isFile()) {
            return;
        }
        File[] inner = only.listFiles();
        if (inner != null) {
            for (File file : inner) {
                file.renameTo(new File(dir, file.getName()));
            }
        }
        deleteRecursive(only);
    }

    private static boolean hasIndexHtml(Context ctx, Uri childrenUri) {
        Cursor cursor = ctx.getContentResolver().query(childrenUri,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
        if (cursor == null) {
            return false;
        }
        try {
            while (cursor.moveToNext()) {
                if ("index.html".equalsIgnoreCase(cursor.getString(0))) {
                    return true;
                }
            }
        } finally {
            cursor.close();
        }
        return false;
    }

    private static String singleSubdirectory(Context ctx, Uri childrenUri) {
        Cursor cursor = ctx.getContentResolver().query(childrenUri, new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE},
                null, null, null);
        if (cursor == null) {
            return null;
        }
        String dirId = null;
        int dirCount = 0;
        try {
            while (cursor.moveToNext()) {
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(1))) {
                    dirId = cursor.getString(0);
                    dirCount++;
                }
            }
        } finally {
            cursor.close();
        }
        return dirCount == 1 ? dirId : null;
    }

    private static int copyChildren(Context ctx, Uri treeUri, Uri childrenUri, File dest) throws IOException {
        Cursor cursor = ctx.getContentResolver().query(childrenUri, new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE},
                null, null, null);
        if (cursor == null) {
            return 0;
        }
        int files = 0;
        try {
            while (cursor.moveToNext()) {
                String docId = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (name == null || name.isEmpty()) {
                    continue;
                }
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    File dir = new File(dest, name);
                    dir.mkdirs();
                    files += copyChildren(ctx, treeUri,
                            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId), dir);
                } else {
                    Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    File out = new File(dest, name);
                    File parent = out.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    try (InputStream in = ctx.getContentResolver().openInputStream(fileUri);
                         OutputStream fos = new FileOutputStream(out)) {
                        if (in == null) {
                            throw new IOException("Could not read " + name);
                        }
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            fos.write(buffer, 0, read);
                        }
                    }
                    files++;
                }
            }
        } finally {
            cursor.close();
        }
        return files;
    }

    private static void swapIntoPlace(Context ctx, File staging) throws IOException {
        File root = webRoot(ctx);
        File previous = new File(ctx.getFilesDir(), "webkitty-previous");
        deleteRecursive(previous);
        if (root.exists() && !root.renameTo(previous)) {
            deleteRecursive(root);
        }
        if (!staging.renameTo(root)) {
            // Different volume or locked entry: fall back to deleting the old copy first.
            deleteRecursive(root);
            if (!staging.renameTo(root)) {
                throw new IOException("Could not move the new source into place");
            }
        }
        deleteRecursive(previous);
    }

    // ----------------------------------------------------------------- HTTP

    public static String httpText(String url) throws IOException {
        HttpURLConnection conn = open(url);
        try {
            int code = conn.getResponseCode();
            if (code == 403 || code == 429) {
                throw new IOException("GitHub refused the request (HTTP " + code
                        + "). The rate limit may be reached \u2014 try again later.");
            }
            if (code == 404) {
                throw new IOException("Nothing found on GitHub (HTTP 404).");
            }
            if (code != 200) {
                throw new IOException("GitHub returned HTTP " + code);
            }
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static long httpDownload(String url, File dest) throws IOException {
        HttpURLConnection conn = open(url);
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("Download failed with HTTP " + code);
            }
            long total = 0;
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                    total += read;
                }
            }
            return total;
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (InputStream stream = in) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) > 0) {
                sb.append(new String(buffer, 0, read, "UTF-8"));
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- files

    /**
     * Extracts an archive into {@code dest}. GitHub's codeload archives wrap everything in one
     * top-level folder, which {@code stripTopFolder} removes; user-picked zips keep their layout.
     */
    private static int unzip(InputStream raw, File dest, boolean stripTopFolder) throws IOException {
        String destPath = dest.getCanonicalPath();
        dest.mkdirs();
        int files = 0;
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(raw))) {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zin.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (stripTopFolder) {
                    // Archive root is "WebKitty-<ref>/", drop it.
                    int slash = name.indexOf('/');
                    if (slash < 0) {
                        continue;
                    }
                    name = name.substring(slash + 1);
                }
                if (name.isEmpty() || name.startsWith("/") || name.contains("../")) {
                    continue;
                }
                File out = new File(dest, name);
                if (!out.getCanonicalPath().startsWith(destPath)) {
                    continue; // zip-slip guard
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                try (OutputStream fos = new FileOutputStream(out)) {
                    int read;
                    while ((read = zin.read(buffer)) > 0) {
                        fos.write(buffer, 0, read);
                    }
                }
                files++;
            }
        }
        return files;
    }

    public static void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        file.delete();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String formatDate(String iso) {
        if (iso == null || iso.length() < 16) {
            return iso == null ? today() : iso;
        }
        // "2026-11-25T13:46:07Z" -> "2026-11-25 13:46"
        return iso.substring(0, 10) + " " + iso.substring(11, 16);
    }

    private static String today() {
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                java.util.Locale.US);
        return format.format(new java.util.Date());
    }
}
