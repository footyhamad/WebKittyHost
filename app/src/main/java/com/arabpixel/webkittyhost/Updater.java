package com.arabpixel.webkittyhost;

import android.content.Context;
import android.content.SharedPreferences;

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
    private static final String API = "https://api.github.com/repos/" + REPO + "/commits?per_page=50";
    private static final String ZIP_BASE = "https://codeload.github.com/" + REPO + "/zip/";
    private static final String PREFS = "webkitty";
    private static final String USER_AGENT = "WebKittyHost-Android";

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

    public static String installedSha(Context ctx) {
        return prefs(ctx).getString("sha", "");
    }

    public static String installedSummary(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (!isInstalled(ctx)) {
            return "Not downloaded yet";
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

        File staging = new File(ctx.getCacheDir(), "webkitty-stage");
        deleteRecursive(staging);
        unzip(zip, staging);
        if (!new File(staging, "index.html").isFile()) {
            deleteRecursive(staging);
            throw new IOException("Archive did not contain index.html");
        }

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
        zip.delete();

        prefs(ctx).edit()
                .putString("sha", commit.sha)
                .putString("sha_short", commit.shortSha)
                .putString("date", commit.date)
                .putString("message", commit.message)
                .apply();
        Logs.add("Source updated to " + commit.shortSha);
    }

    // ----------------------------------------------------------------- HTTP

    public static String httpText(String url) throws IOException {
        HttpURLConnection conn = open(url);
        try {
            int code = conn.getResponseCode();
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

    private static void unzip(File zip, File dest) throws IOException {
        String destPath = dest.getCanonicalPath();
        dest.mkdirs();
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zin.getNextEntry()) != null) {
                String name = entry.getName();
                // Archive root is "WebKitty-<ref>/", drop it.
                int slash = name.indexOf('/');
                if (slash < 0) {
                    continue;
                }
                String relative = name.substring(slash + 1);
                if (relative.isEmpty()) {
                    continue;
                }
                File out = new File(dest, relative);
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
            }
        }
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
            return iso == null ? "" : iso;
        }
        // "2026-11-25T13:46:07Z" -> "2026-11-25 13:46"
        return iso.substring(0, 10) + " " + iso.substring(11, 16);
    }
}
