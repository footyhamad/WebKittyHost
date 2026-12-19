# WebKitty Host

Android app that mirrors [ArabPixel/WebKitty](https://github.com/ArabPixel/WebKitty) on your phone and serves it to a PS4 over your local Wi-Fi — one button to start hosting, one button to pull down newly committed source.

## What it does

- **One-tap hosting** — downloads the latest WebKitty snapshot the first time, then serves it from a foreground service (survives screen-off) on a local HTTP server.
- **Shows the address to type** on the PS4, e.g. `192.168.1.15:8080`, with a copy button.
- **No port number when possible** — the server tries port 80 first, so on a rooted/privileged device the address is just `192.168.1.15`. Otherwise it falls back to 8080/8081/8082/8085 and the port is shown in a small chip.
- **Check for updates** — reads the GitHub commit feed, lists what's new since your installed snapshot, and downloads that exact commit's source archive when you accept.
- **Check for app update** — the APP card shows the installed app version. The button reads the latest GitHub release of this repository and, if it is newer, offers to open the APK download in the browser.
- **Load a local build** — import your own copy of the site, either a `.zip` or a whole folder picked with the system picker. The build must have `index.html` at its top level (or inside a single wrapper folder). Local builds are hosted the same way and are shown as "Local build", not tracked against GitHub.
- **Custom payloads and HENs** — add your own `.bin` or `.elf` payload (give it a name, author, description and tab) or a custom `.bin` HEN. The app serves them with the site, so the payload shows as a card in the payloads list. The HEN flavor list (initial screen and exploit screen) gets a **Custom** option next to GoldHEN, PS4HEN and nexHEN; pick it to open a small picker of the custom payloads and custom HENs added from the phone, and pick one to use as the jailbreak payload. Tap the list in the app to remove one. Custom files are kept separate from the site source, so they survive GitHub updates and local builds, and the app adds them back into the new version each time the site is updated. The app also updates the PS4 cache manifest when the custom list changes, so the PS4 picks up the new entry on reload / update cache. Reload the page on the PS4 after adding a file from the phone.

## Build

No Android Studio or Gradle required. Requires the Android SDK (build-tools 35.0.0 + platform android-35) and a JDK 17.

```bash
bash build.sh
```

The script compiles resources with `aapt2`, compiles sources with `javac --release 11`, dexes with `d8`, aligns and signs with `apksigner`, and writes:

```
dist/WebKittyHost.apk
```

Signing uses the checked-in debug keystore `keystore/webkittyhost-debug.keystore`, so local builds and GitHub Actions release APKs share one key: a newer APK installs over an older one and keeps your custom files and snapshot. Override the SDK location with `ANDROID_HOME` and the JDK with `JDK_HOME`.

Gradle files (`settings.gradle`, `build.gradle`) are included if you prefer opening the project in Android Studio.

## Install

Copy `dist/WebKittyHost.apk` to the phone and open it (allow installing unknown apps), or:

```bash
adb install -r dist/WebKittyHost.apk
```

## Use

1. Put the phone and the PS4 on the same Wi-Fi network.
2. Tap **Download & host** the first time.
3. Type the shown address into the PS4 browser.

The first tap downloads the WebKitty source snapshot; after that the app hosts offline. Tap **Check for updates** to see new commits and download them.

## Credits

- **Null** — the Android app in this repository.
- [WebKitty](https://github.com/ArabPixel/WebKitty) — the exploit page itself, by ArabPixel.

## Notes

- Requires Android 7.0 (API 24) or newer.
- The update check talks to the public GitHub API without a token, so it is rate limited to 60 requests per hour per IP — plenty for manual checks.
- WebKitty itself is the work of ArabPixel; this repository only contains the Android wrapper.
- Importing a local build replaces the downloaded snapshot; there is no in-app way to switch back other than using **Check for updates** to download a GitHub commit again.
