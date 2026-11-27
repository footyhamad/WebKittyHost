package com.arabpixel.webkittyhost;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private TextView statusText;
    private TextView statusDetail;
    private View statusDot;
    private TextView urlText;
    private TextView portChip;
    private TextView urlHint;
    private TextView copyButton;
    private TextView installedText;
    private TextView whatsNewText;
    private TextView logText;
    private Button hostButton;
    private TextView checkButton;
    private TextView localButton;

    private static final int REQ_ZIP = 1;
    private static final int REQ_TREE = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean busy;

    private final Runnable logTick = new Runnable() {
        @Override
        public void run() {
            String dump = Logs.dump();
            logText.setText(dump.isEmpty() ? "Nothing yet \u2014 start hosting or check for updates." : dump);
            ui.postDelayed(this, 800);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.status_text);
        statusDetail = findViewById(R.id.status_detail);
        statusDot = findViewById(R.id.status_dot);
        urlText = findViewById(R.id.url_text);
        portChip = findViewById(R.id.port_chip);
        urlHint = findViewById(R.id.url_hint);
        copyButton = findViewById(R.id.copy_button);
        installedText = findViewById(R.id.installed_text);
        whatsNewText = findViewById(R.id.whats_new_text);
        logText = findViewById(R.id.log_text);
        localButton = findViewById(R.id.local_button);
        hostButton = findViewById(R.id.host_button);
        checkButton = findViewById(R.id.check_button);

        logText.setMovementMethod(new ScrollingMovementMethod());

        hostButton.setOnClickListener(v -> toggleHosting());
        checkButton.setOnClickListener(v -> checkForUpdates());
        localButton.setOnClickListener(v -> chooseLocalBuild());
        copyButton.setOnClickListener(v -> copyAddress());
        urlText.setOnClickListener(v -> copyAddress());

        askNotificationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshState();
        ui.post(logTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(logTick);
    }

    // ------------------------------------------------------------- hosting

    private void toggleHosting() {
        if (busy) {
            return;
        }
        if (HostService.isRunning()) {
            stopService(new Intent(this, HostService.class));
            Logs.add("Stopping hosting");
            ui.postDelayed(this::refreshState, 250);
            return;
        }
        if (!Updater.isInstalled(this)) {
            downloadThenHost();
            return;
        }
        startHosting();
    }

    private void downloadThenHost() {
        setBusy(true, "Downloading WebKitty source…");
        io.execute(() -> {
            try {
                List<Updater.Commit> commits = Updater.fetchCommits();
                if (commits.isEmpty()) {
                    throw new IllegalStateException("GitHub returned no commits");
                }
                Updater.install(this, commits.get(0));
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    startHosting();
                });
            } catch (Exception e) {
                ui.post(() -> fail("Download failed", e));
            }
        });
    }

    private void startHosting() {
        Intent intent = new Intent(this, HostService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        Logs.add("Starting host…");
        ui.postDelayed(this::refreshState, 600);
    }

    private void copyAddress() {
        if (!HostService.isRunning()) {
            return;
        }
        String address = HostService.shortAddress();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("WebKitty address", address));
        Toast.makeText(this, "Copied " + address, Toast.LENGTH_SHORT).show();
    }

    // --------------------------------------------------------- local builds

    private void chooseLocalBuild() {
        if (busy) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Load a local build")
                .setItems(new String[]{"From a .zip file", "From a folder"}, (dialog, which) -> {
                    if (which == 0) {
                        pickZip();
                    } else {
                        pickFolder();
                    }
                })
                .show();
    }

    private void pickZip() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/x-zip-compressed", "application/octet-stream"});
        startActivityForResult(intent, REQ_ZIP);
    }

    private void pickFolder() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        boolean wasHosting = HostService.isRunning();
        setBusy(true, "Loading local build…");
        io.execute(() -> {
            try {
                int files = requestCode == REQ_ZIP
                        ? Updater.importZip(this, uri)
                        : Updater.importTree(this, uri);
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    whatsNewText.setText("Loaded a local build \u2014 " + files + " files.");
                    Toast.makeText(this, "Local build loaded", Toast.LENGTH_SHORT).show();
                    if (wasHosting) {
                        stopService(new Intent(this, HostService.class));
                        ui.postDelayed(this::startHosting, 400);
                    }
                });
            } catch (Exception e) {
                ui.post(() -> fail("Import failed", e));
            }
        });
    }

    // -------------------------------------------------------------- updates

    private void checkForUpdates() {
        if (busy) {
            return;
        }
        setBusy(true, "Checking GitHub for new commits…");
        Logs.add("Checking " + Updater.REPO + " for updates");
        io.execute(() -> {
            try {
                List<Updater.Commit> commits = Updater.fetchCommits();
                List<Updater.Commit> pending = Updater.pending(this, commits);
                ui.post(() -> {
                    setBusy(false, null);
                    showUpdateDialog(pending, commits);
                });
            } catch (Exception e) {
                ui.post(() -> fail("Update check failed", e));
            }
        });
    }

    private void showUpdateDialog(List<Updater.Commit> pending, List<Updater.Commit> all) {
        if (all.isEmpty()) {
            whatsNewText.setText("GitHub returned no commits.");
            return;
        }
        if (pending.isEmpty()) {
            whatsNewText.setText("Up to date \u2014 " + all.get(0).shortSha + " is the latest commit.");
            Logs.add("Already up to date at " + all.get(0).shortSha);
            new AlertDialog.Builder(this)
                    .setTitle("You're up to date")
                    .setMessage("Latest commit: " + all.get(0).shortSha + "\n" + all.get(0).describe())
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        boolean tracked = !Updater.installedSha(this).isEmpty();
        StringBuilder message = new StringBuilder();
        message.append(tracked ? "New commits since your copy:\n\n" : "Commits on GitHub:\n\n");
        int shown = Math.min(pending.size(), 12);
        for (int i = 0; i < shown; i++) {
            message.append("\u2022 ").append(pending.get(i).describe()).append("\n\n");
        }
        if (pending.size() > shown) {
            message.append("…and ").append(pending.size() - shown).append(" more.\n");
        }
        whatsNewText.setText(message.toString().trim());
        Logs.add(pending.size() + " new commit(s) available, latest " + pending.get(0).shortSha);

        new AlertDialog.Builder(this)
                .setTitle(pending.size() == 1 ? "1 new commit" : pending.size() + " new commits")
                .setMessage(message.toString().trim())
                .setPositiveButton("Download update", (dialog, which) -> downloadUpdate(pending.get(0)))
                .setNegativeButton("Later", null)
                .show();
    }

    private void downloadUpdate(Updater.Commit target) {
        boolean wasHosting = HostService.isRunning();
        setBusy(true, "Downloading " + target.shortSha + "…");
        io.execute(() -> {
            try {
                Updater.install(this, target);
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    whatsNewText.setText("Updated to " + target.shortSha + " \u2014 " + target.describe());
                    Toast.makeText(this, "Updated to " + target.shortSha, Toast.LENGTH_SHORT).show();
                    if (wasHosting) {
                        stopService(new Intent(this, HostService.class));
                        ui.postDelayed(this::startHosting, 400);
                    }
                });
            } catch (Exception e) {
                ui.post(() -> fail("Update failed", e));
            }
        });
    }

    // --------------------------------------------------------------- state

    private void refreshState() {
        boolean running = HostService.isRunning();
        boolean installed = Updater.isInstalled(this);
        Resources res = getResources();

        if (running) {
            statusText.setText("Hosting");
            statusDot.setBackgroundResource(R.drawable.dot_live);
            int port = HostService.port();
            statusDetail.setText("port " + port);
            urlText.setText(WebKittyServer.lanIp());
            if (port == 80) {
                portChip.setVisibility(View.GONE);
            } else {
                portChip.setText(":" + port);
                portChip.setVisibility(View.VISIBLE);
            }
            urlHint.setText("Type that into the PS4 browser. Phone and PS4 on the same Wi-Fi.");
            setCopyEnabled(true);
            hostButton.setText("Stop hosting");
            hostButton.setBackgroundResource(R.drawable.bg_danger);
            hostButton.setTextColor(res.getColor(R.color.danger, getTheme()));
        } else {
            statusText.setText(installed ? "Ready" : "Not set up");
            statusDot.setBackgroundResource(R.drawable.dot_idle);
            statusDetail.setText(installed ? "server stopped" : "nothing downloaded");
            urlText.setText("\u2014");
            portChip.setVisibility(View.GONE);
            urlHint.setText(installed
                    ? "Start hosting to get the address your PS4 should open."
                    : "Download the source once, then host it any time.");
            setCopyEnabled(false);
            hostButton.setText(installed ? "Start hosting" : "Download & host");
            hostButton.setBackgroundResource(R.drawable.bg_primary);
            hostButton.setTextColor(res.getColor(R.color.on_accent, getTheme()));
        }
        installedText.setText(Updater.installedSummary(this));
    }

    private void setCopyEnabled(boolean enabled) {
        copyButton.setEnabled(enabled);
        copyButton.setAlpha(enabled ? 1f : 0.45f);
    }

    private void setBusy(boolean value, String status) {
        busy = value;
        hostButton.setEnabled(!value);
        checkButton.setEnabled(!value);
        localButton.setEnabled(!value);
        copyButton.setEnabled(!value && HostService.isRunning());
        if (status != null) {
            statusText.setText(status);
            statusDot.setBackgroundResource(R.drawable.dot_idle);
            statusDetail.setText("");
        }
    }

    private void fail(String title, Exception e) {
        setBusy(false, null);
        refreshState();
        String detail = e.getMessage() == null ? e.toString() : e.getMessage();
        Logs.add(title + ": " + detail);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(detail)
                .setPositiveButton("OK", null)
                .show();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }
}
