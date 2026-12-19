package com.arabpixel.webkittyhost;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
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
    private TextView customPayloadButton;
    private TextView customHenButton;
    private TextView customText;
    private TextView appVersionText;
    private TextView appUpdateButton;

    private static final int REQ_ZIP = 1;
    private static final int REQ_TREE = 2;
    private static final int REQ_CUSTOM_PAYLOAD = 3;
    private static final int REQ_CUSTOM_HEN = 4;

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
        customPayloadButton = findViewById(R.id.custom_payload_button);
        customHenButton = findViewById(R.id.custom_hen_button);
        customText = findViewById(R.id.custom_text);
        appVersionText = findViewById(R.id.app_version_text);
        appUpdateButton = findViewById(R.id.app_update_button);
        hostButton = findViewById(R.id.host_button);
        checkButton = findViewById(R.id.check_button);

        logText.setMovementMethod(new ScrollingMovementMethod());

        hostButton.setOnClickListener(v -> toggleHosting());
        checkButton.setOnClickListener(v -> checkForUpdates());
        localButton.setOnClickListener(v -> chooseLocalBuild());
        customPayloadButton.setOnClickListener(v -> pickCustomFile(REQ_CUSTOM_PAYLOAD));
        customHenButton.setOnClickListener(v -> pickCustomFile(REQ_CUSTOM_HEN));
        customText.setOnClickListener(v -> manageCustoms());
        appUpdateButton.setOnClickListener(v -> checkAppUpdate());
        copyButton.setOnClickListener(v -> copyAddress());
        urlText.setOnClickListener(v -> copyAddress());

        appVersionText.setText("Version v" + currentVersion());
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
        if (requestCode == REQ_CUSTOM_PAYLOAD || requestCode == REQ_CUSTOM_HEN) {
            handleCustomPick(requestCode, uri);
            return;
        }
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
                    String kept = Customs.keptNote(this);
                    whatsNewText.setText("Loaded a local build \u2014 " + files + " files."
                            + (kept.isEmpty() ? "" : "\n" + kept + " in the build."));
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

    // ------------------------------------------------------ custom payloads

    private void pickCustomFile(int requestCode) {
        if (busy) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, requestCode);
    }

    private String displayName(Uri uri) {
        String name = null;
        Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
        if (cursor != null) {
            try {
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0);
                }
            } finally {
                cursor.close();
            }
        }
        if (name == null || name.isEmpty()) {
            name = uri.getLastPathSegment();
        }
        return name == null ? "" : name;
    }

    private void handleCustomPick(int requestCode, Uri uri) {
        String displayName = displayName(uri);
        String ext = Customs.extensionOf(displayName);
        boolean hen = requestCode == REQ_CUSTOM_HEN;
        if (hen && !"bin".equals(ext)) {
            new AlertDialog.Builder(this)
                    .setTitle("Unsupported file")
                    .setMessage("Pick a .bin file for a HEN.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        if (!hen && !"bin".equals(ext) && !"elf".equals(ext)) {
            new AlertDialog.Builder(this)
                    .setTitle("Unsupported file")
                    .setMessage("Pick a .bin or .elf file for a payload.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        if (hen) {
            promptCustomHen(uri, displayName);
        } else {
            promptCustomPayload(uri, displayName);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private EditText addField(LinearLayout box, String hint, String value) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setSingleLine(true);
        box.addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return edit;
    }

    private void promptCustomPayload(Uri uri, String displayName) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(12), pad, 0);
        final EditText nameField = addField(box, "Name shown on the PS4", Customs.baseName(displayName));
        final EditText authorField = addField(box, "Author", "Custom");
        final EditText descField = addField(box, "Description", "Custom payload");
        TextView categoryHint = new TextView(this);
        categoryHint.setText("Payloads tab:");
        categoryHint.setPadding(0, dp(10), 0, dp(4));
        box.addView(categoryHint);
        final Spinner categorySpinner = new Spinner(this);
        final String[] categories = Customs.categories();
        String[] labels = new String[categories.length];
        for (int i = 0; i < categories.length; i++) {
            labels[i] = Customs.categoryLabel(categories[i]);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        categorySpinner.setAdapter(adapter);
        box.addView(categorySpinner);

        ScrollView scroller = new ScrollView(this);
        scroller.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Add custom payload")
                .setView(scroller)
                .setPositiveButton("Add", (dialog, which) -> {
                    String category = categories[Math.max(0, categorySpinner.getSelectedItemPosition())];
                    addCustomPayload(uri, displayName, nameField.getText().toString(),
                            authorField.getText().toString(), descField.getText().toString(), category);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptCustomHen(Uri uri, String displayName) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(12), pad, 0);
        final EditText nameField = addField(box, "Name shown on the PS4", Customs.baseName(displayName));
        new AlertDialog.Builder(this)
                .setTitle("Add custom HEN")
                .setMessage("Shows under Custom in the HEN flavor list on the PS4.")
                .setView(box)
                .setPositiveButton("Add", (dialog, which) ->
                        addCustomHen(uri, displayName, nameField.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void addCustomPayload(Uri uri, String displayName, String name, String author,
                                  String description, String category) {
        setBusy(true, "Adding custom payload\u2026");
        io.execute(() -> {
            try {
                Customs.addPayload(this, uri, displayName, name, author, description, category, "");
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    Toast.makeText(this, "Added. Reload the PS4 page to see it.", Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                ui.post(() -> fail("Could not add payload", e));
            }
        });
    }

    private void addCustomHen(Uri uri, String displayName, String name) {
        setBusy(true, "Adding custom HEN\u2026");
        io.execute(() -> {
            try {
                Customs.addHen(this, uri, displayName, name);
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    Toast.makeText(this, "Added. Reload the PS4 page to see it.", Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                ui.post(() -> fail("Could not add HEN", e));
            }
        });
    }

    private void manageCustoms() {
        if (busy) {
            return;
        }
        Customs.Data data = Customs.load(Customs.dir(this));
        if (data.isEmpty()) {
            Toast.makeText(this, "Tap an add button to add a custom file", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> labels = new ArrayList<>();
        final List<String> kinds = new ArrayList<>();
        final List<String> ids = new ArrayList<>();
        for (Customs.Payload p : data.payloads) {
            labels.add("Payload: " + p.name + " (" + Customs.categoryLabel(p.category) + ")");
            kinds.add("p");
            ids.add(p.id);
        }
        for (Customs.Hen h : data.hens) {
            labels.add("HEN: " + h.name);
            kinds.add("h");
            ids.add(h.id);
        }
        new AlertDialog.Builder(this)
                .setTitle("Tap one to remove it")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    final String kind = kinds.get(which);
                    final String id = ids.get(which);
                    final String label = labels.get(which);
                    new AlertDialog.Builder(this)
                            .setTitle("Remove custom file?")
                            .setMessage(label)
                            .setPositiveButton("Remove", (d, w) -> removeCustom("h".equals(kind), id))
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void removeCustom(boolean hen, String id) {
        setBusy(true, "Removing\u2026");
        io.execute(() -> {
            try {
                Customs.remove(this, hen, id);
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    Toast.makeText(this, "Removed", Toast.LENGTH_SHORT).show();
                    if (!Customs.load(Customs.dir(this)).isEmpty()) {
                        manageCustoms();
                    }
                });
            } catch (Exception e) {
                ui.post(() -> fail("Could not remove", e));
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

    private String currentVersion() {
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return name == null || name.isEmpty() ? "?" : name;
        } catch (Exception e) {
            return "?";
        }
    }

    private void checkAppUpdate() {
        if (busy) {
            return;
        }
        final String current = currentVersion();
        setBusy(true, "Checking GitHub for app updates\u2026");
        Logs.add("Checking " + Updater.APP_REPO + " for app updates");
        io.execute(() -> {
            try {
                Updater.AppRelease release = Updater.fetchLatestRelease();
                ui.post(() -> {
                    setBusy(false, null);
                    refreshState();
                    showAppUpdateDialog(release, current);
                });
            } catch (Exception e) {
                ui.post(() -> fail("App update check failed", e));
            }
        });
    }

    private void showAppUpdateDialog(Updater.AppRelease release, String current) {
        if (!Updater.isNewer(release.version, current)) {
            Logs.add("App is up to date at v" + current);
            new AlertDialog.Builder(this)
                    .setTitle("App is up to date")
                    .setMessage("You have v" + current + ". Latest release is " + release.tag + ".")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String link = !release.apkUrl.isEmpty() ? release.apkUrl : release.pageUrl;
        StringBuilder message = new StringBuilder();
        message.append("You have v").append(current).append(". Latest is ").append(release.tag).append(".");
        if (!release.notes.isEmpty()) {
            String notes = release.notes.length() > 500
                    ? release.notes.substring(0, 500) + "\u2026"
                    : release.notes;
            message.append("\n\n").append(notes);
        }
        Logs.add("App update available: " + release.tag);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("App update available")
                .setMessage(message.toString())
                .setNegativeButton("Later", null);
        if (!link.isEmpty()) {
            builder.setPositiveButton("Open download", (dialog, which) -> openUrl(link));
        } else {
            builder.setPositiveButton("OK", null);
        }
        builder.show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            fail("Could not open the link", e);
        }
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
                    String kept = Customs.keptNote(this);
                    whatsNewText.setText("Updated to " + target.shortSha + " \u2014 " + target.describe()
                            + (kept.isEmpty() ? "" : "\n" + kept + " in the new version."));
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
        customText.setText(Customs.summary(this));
    }

    private void setCopyEnabled(boolean enabled) {
        copyButton.setEnabled(enabled);
        copyButton.setAlpha(enabled ? 1f : 0.45f);
    }

    private void setBusy(boolean value, String status) {
        busy = value;
        hostButton.setEnabled(!value);
        checkButton.setEnabled(!value);
        appUpdateButton.setEnabled(!value);
        localButton.setEnabled(!value);
        customPayloadButton.setEnabled(!value);
        customHenButton.setEnabled(!value);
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
