# Zeb IPTV – Developer Hand-over Guide (v1.7)

Goal: take this source from "zip file" to a **signed APK released to real users**.
Audience: any Android / GitHub Actions developer. The owner is not a developer, so every step is spelled out.

---------------------------------------------------------------------

## 0. What this project is

- Android app (Kotlin + Java, based on **mpv-android**, native libmpv built by `buildscripts/`).
- applicationId `app.zeb.iptv`, minSdk 29, targetSdk 36, versionCode 54 / versionName `zeb-iptv-1.7` (`app/build.gradle`).
- Live TV (M3U / Xtream), TV guide (EPG), free public-domain movies, record, cast, multi-view,
  parental control, backup/restore, English / Hindi / Urdu UI. Full feature list: `DEVELOPER.md`.
- GitHub workflows (`.github/workflows/`):
  - `build.yml`  – builds **debug** APKs (arm64-v8a and armeabi-v7a) on every push.
  - `curate.yml` – every 12 h checks public playlist channels (`tools/curate.py`) and commits results to `playlists/`.
  - `epg.yml`    – every day at 21:30 UTC (02:30 Pakistan) merges many Pakistan + India EPG sources
                   (`tools/build_epg.py`) and force-pushes the result to the branch **`epg-data`**.

## 1. Honest status (read first)

1. **The full app has never been built with Gradle.** Versions 1.5 to 1.7 were written without an Android build
   environment. Expect compile errors on the first build. Fixing them is task #1.
   Exception: `SpeedTest.kt` and `StreamProxy.kt` (new in 1.7) were compiled with kotlinc against small Android stubs,
   and `StreamProxy.kt` was run against a local test server (redirects, 403 fix, Range, 1 MB cache, HLS rewriting all passed).
   `SpeedTest.kt` was only compiled, not run (no access to fast.com from the build sandbox).
   The changes in `LiveActivity.kt`, `Epg.kt`, `Enhance.kt`, `MoviesActivity.kt` were checked by reading only.
2. **The EPG source URLs in `tools/build_epg.py` were written from memory and are unverified.**
   Some will be dead. The script skips dead ones and prints a report (see section 3).
3. **Release signing is NOT set up.** CI only produces *debug* APKs, which are not suitable for distribution.
4. `Sources.EPG_BASE` (in `app/src/main/java/is/xyz/mpv/live/Sources.kt`) is **empty** and
   `Sources.CURATED_BASE` may be empty too. Until they are filled, the app does not use the owner's daily guide.

## 2. One-time GitHub setup

1. Create a GitHub repository (**Public** – the app downloads files from `raw.githubusercontent.com`; a private repo would not work).
2. Upload the whole zip content, **including the hidden `.github` folder**.
3. Repo > Settings > Actions > General > Workflow permissions = **Read and write permissions**
   (needed so `epg.yml` can push to `epg-data`).
4. Fill in these two values (Kotlin, `Sources.kt`) with the real user/repo name:
   ```
   EPG_BASE     = "https://raw.githubusercontent.com/<USER>/<REPO>/epg-data"
   CURATED_BASE = "https://raw.githubusercontent.com/<USER>/<REPO>/main/playlists"
   ```
   (check the exact existing format of `CURATED_BASE` in the file before editing).

## 2b. Channel lists (curate.yml) – how channels keep coming

`tools/curate.py` runs every 12 h and builds `playlists/pk.m3u`, `in.m3u`, `us.m3u` from FOUR places, so one
source dying does not stop the flow: (1) iptv-org **API** (channels/streams/feeds/logos/blocklist: correct tvg-id,
logo, category, referrer/user-agent), (2) iptv-org country playlists, (3) community mirrors (my-curated-iptv, Free-TV),
(4) its own previous result. Rules: alive = keep; worked before and failed fewer than 6 runs = keep (3-day grace);
iptv-org label `Geo-blocked` = keep untested (the GitHub server is in the USA, a Pakistan-only stream would always
look dead); new and dead = skip; nsfw / closed / blocklisted channels are dropped. If every source is down the old file stays.
`playlists/status.json` shows which source worked. The app already falls back: own list > iptv-org > mirror > last offline copy.

## 3. Get the daily EPG working

1. Actions tab > **epg-daily** > *Run workflow*. After this first manual run GitHub runs it by itself every day (cron `30 21 * * *`).
2. Open the run log, look at the "Build guides" step. Each source prints `OK` or `FAIL`.
   Also check that branch `epg-data` now contains `epg_pk.xml.gz`, `epg_in.xml.gz`, `report.txt`.
3. For every `FAIL`, search for a working replacement and edit `PK_SOURCES` / `IN_SOURCES` in `tools/build_epg.py`.
   The script also reads iptv-org `api/guides.json` and adds every guide source iptv-org lists for `.pk` / `.in` channels by itself.
   Good places to look: epgshare01.online, iptv-org/epg (guides), open-epg.com, GitHub "pakistan epg xmltv".
   A source with several countries can be used with a suffix filter (`".pk"`) so only Pakistani channel ids are kept.
4. Known weak point: Pakistan has far fewer free guide channels than India (PK1 had only ~9). More sources = better.
5. GitHub disables scheduled workflows in a repo with **no activity for 60 days**. If the guide stops updating,
   open Actions and re-enable it (or add a tiny scheduled commit to `main`).
6. In the app, a playlist channel gets a guide if its `tvg-id` matches OR its name matches
   (HD/SD/brackets ignored, see `Epg.kt`). If a channel still has no guide, compare the channel name in the
   playlist with `<display-name>` in `epg_pk.xml.gz`.

## 4. First build and fixing errors

1. Push to `main`; `build.yml` starts (about 20-40 min the first time because native libs are built; cached afterwards).
2. If red: open the failed step, copy the error lines, fix, repeat. Typical expected issues: missing imports,
   type mismatches, resource names, ProGuard. Keep fixes small.
3. When green, download the artifact `Zeb-IPTV-arm64-v8a (most phones)` and install it on a real phone.
4. **Test checklist** (phone, Android 10+; owner's reference phone: vivo Y15s, Android 12, 3 GB RAM):
   - [ ] App opens, Urdu / Hindi / English switch works
   - [ ] Add an M3U link and an Xtream login; channels play
   - [ ] TV guide shows now/next; long-press a channel > guide (yesterday/today/tomorrow)
   - [ ] Pakistan tab shows guide for many channels (needs `EPG_BASE` filled and `epg-daily` run once)
   - [ ] Record starts/stops, file appears in `Android/data/app.zeb.iptv/files/Movies/Zeb-IPTV-recordings/`
   - [ ] Cast, Multi-view, Favourites, Backup/Restore
   - [ ] Parental PIN + Kids mode
   - [ ] Free Movies screen (Internet Archive + Wikimedia Commons chips)
   - [ ] No crash after 30 minutes of playback on the weak phone

## 5. Release signing

**Current state:** `build.yml` builds debug + release APKs and the release AAB, signs all of them with an AUTOMATIC key and publishes a GitHub Release
(`v<versionName number>`). The first run creates the key and saves it ENCRYPTED on the branch `signing-key`; every later run re-uses it, so updates
always install over the old app. The only thing you set is ONE secret, `SIGNING_PASSWORD` (any long password). Keep that password; if you lose it,
delete the branch `signing-key` to start a new key (users then reinstall once). The older steps below (5.1 to 5.4) are kept for reference only.
Never keep a `.jks` file in the repository.


### 5.1 Create the upload/signing key (do this ONCE, on a trusted computer)

```
keytool -genkeypair -v -keystore zeb-release.jks -alias zeb \
        -keyalg RSA -keysize 4096 -validity 10000
```
- Choose strong passwords. **Back up `zeb-release.jks` and the passwords in at least two private places.**
- **If this key is lost, no update can ever be installed over the old app** (users must uninstall). Never commit the `.jks` to Git.

### 5.2 Store it as GitHub secrets

```
base64 -w0 zeb-release.jks      # copy output
```
Repo > Settings > Secrets and variables > Actions > New repository secret:

| Secret name           | Value                         |
|-----------------------|-------------------------------|
| `SIGNING_KEYSTORE_B64`| output of the base64 command  |
| `SIGNING_STORE_PASS`  | keystore password             |
| `SIGNING_KEY_ALIAS`   | `zeb`                         |
| `SIGNING_KEY_PASS`    | key password                  |

### 5.3 Gradle: let the release build use the key

In `app/build.gradle`, inside `android { ... }` add (before `buildTypes`):
```groovy
signingConfigs {
    release {
        def ks = System.getenv("KEYSTORE_FILE")
        if (ks) {
            storeFile file(ks)
            storePassword System.getenv("SIGNING_STORE_PASS")
            keyAlias System.getenv("SIGNING_KEY_ALIAS")
            keyPassword System.getenv("SIGNING_KEY_PASS")
        }
    }
}
```
and inside `buildTypes { release { ... } }` add `signingConfig signingConfigs.release`.

### 5.4 Release workflow (new file `.github/workflows/release.yml`)

Reuse the same steps as `build.yml` (checkout, java 17, `ci.sh export`, cache, packages, `ci.sh install`),
then build release instead of debug. Check `buildscripts/include/ci.sh` – the `build` function currently runs the
debug task; the release equivalent is `./gradlew assembleDefaultRelease` (native libs must already be in
`app/src/main/jniLibs/`, which `ci.sh install/build` prepares). Skeleton:

```yaml
name: release
on:
  push:
    tags: ['v*']          # create a tag like v1.6.0 to release
  workflow_dispatch:
permissions:
  contents: write
jobs:
  release:
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with: { java-version: '17', distribution: temurin }
      # ... same env/cache/packages/deps steps as build.yml ...
      - name: Restore keystore
        run: echo "${{ secrets.SIGNING_KEYSTORE_B64 }}" | base64 -d > $RUNNER_TEMP/zeb-release.jks
      - name: Build signed release
        env:
          KEYSTORE_FILE: ${{ runner.temp }}/zeb-release.jks
          SIGNING_STORE_PASS: ${{ secrets.SIGNING_STORE_PASS }}
          SIGNING_KEY_ALIAS: ${{ secrets.SIGNING_KEY_ALIAS }}
          SIGNING_KEY_PASS: ${{ secrets.SIGNING_KEY_PASS }}
        run: ./gradlew assembleDefaultRelease
      - name: Verify signature
        run: $ANDROID_HOME/build-tools/*/apksigner verify --print-certs app/build/outputs/apk/default/release/*.apk
      - uses: softprops/action-gh-release@v2
        with:
          files: app/build/outputs/apk/default/release/*.apk
```
Notes: `minifyEnabled true` is on for release – test the release APK well (ProGuard can break reflection;
fix in `app/proguard-rules.pro`). Keep split APKs: `arm64-v8a` for most phones, `armeabi-v7a` for old 32-bit,
`universal` for sharing in chat apps.

### 5.5 Versioning for every update
Before each release raise `versionCode` (must always increase) and `versionName` in `app/build.gradle`.
Note ABI splits add 1000/2000/8000 to the code, so keep the base number growing normally (54, 55, ...).

## 6. How to reach users

**Option A – direct APK (simplest, no review):** upload the signed APK to GitHub Releases (the workflow above does it),
share the link on a website / Telegram / WhatsApp channel. Users must allow "install unknown apps".
Give the SHA-256 of the APK so users can verify it. App updates are manual unless you add an update checker.

**Option B – Google Play (wider reach, strict review):**
- Google Play developer account (one-time fee) and identity verification. New personal accounts currently must run a
  closed test with a minimum number of testers for about 14 days before production – confirm the current rule in Play Console.
- Play wants an **AAB** (`./gradlew bundleDefaultRelease`); the `splits.abi` block disables itself for bundle tasks (already handled in `app/build.gradle`).
- Needs: privacy policy URL (there is a template in `docs/privacy.html` – publish it, e.g. GitHub Pages and fix the contact details),
  Data safety form, content rating, store listing (screenshots, icon, text; `fastlane/metadata` can be used as a base).
- **Content-policy risk:** an IPTV *player* is allowed when it ships no copyrighted channels. This app contains
  links to public community playlists (`Sources.kt`). Streams in those lists may be unlicensed, which can get the app
  rejected or removed. For a Play release, remove or disable the built-in channel lists and let users add their own
  playlists, or get a legal review. Treat this as the biggest release risk.

**Option C – other stores** (Amazon Appstore for Android TV, Aptoide, Huawei AppGallery): same signed APK; each has its own account and rules.

## 7. Legal / licence checklist

- mpv-android and libmpv are open source (GPL/LGPL family). Keep `LICENSE`, `docs/licenses.html`, and make the
  app's source available (the GitHub repo can serve this) when distributing.
- TMDB was removed completely (no TMDB code, key or notice remains).
- Do not bundle paid-TV or unlicensed streams. The owner is responsible for the playlists users add.
- Archive.org free-movies screen uses public-domain items only.

## 8. Not built yet (optional later work)

Full timeline guide grid, Stalker portal, Samsung Smart View casting, offline downloads, scheduled (advance) DVR recording,
an in-app update checker. Catch-up works only on Xtream providers that keep an archive.

## 9. Order of work (short version)

1. Create public repo, upload files, set Actions permissions to read/write.  
2. Run `epg-daily` once, read the log, fix dead sources, fill `EPG_BASE` / `CURATED_BASE`.  
3. Get `build.yml` green (fix compile errors), test the debug APK on a phone with the checklist.  
4. Make the keystore, add the 4 secrets, add signing to `build.gradle`, add `release.yml`.  
5. Tag `v1.6.0`, download the signed APK, install-test it, publish it (GitHub Releases or Play).  
6. For every update: bump `versionCode`, tag, release.

When something fails, copy the **exact error lines** from the Actions log – that is enough to diagnose it.


---------------------------------------------------------------------

## 9. What v1.7 added (from the 5 reference projects)

| Source project | What it gave | Where in the app |
| --- | --- | --- |
| `fast` (Go, fast.com) | Internet speed test (token, server list, ping, multi-connection download) + advice "good for SD / HD / Full HD / 4K" | `live/SpeedTest.kt`, menu "Speed test" |
| `node-video-proxy` | Proxy that makes the request itself (browser User-Agent, Referer, redirects) and forwards Content-Type / Content-Length / Content-Range so seeking works | `live/StreamProxy.kt`, channel long-press "Play via proxy", option "Play channels through the built-in proxy" |
| `video-proxy-server` (Rust) | Range support, HLS playlist rewriting, disk cache in blocks, cache size limit, cache key without signed-URL query, token + loopback protection. Re-written in Kotlin (the Rust library is a "prototype" and needs a cargo-ndk build) | `live/StreamProxy.kt`, option "Play movies through the proxy and keep them in the cache", "Clear cache" (limit 500 MB) |
| `iptvx` (C, Linux) | Programme search in the TV guide (next 48 h); tap a result to play / set a reminder / catch-up. Recording, EPG, audio/subtitle menu already existed in the app | `Epg.kt` `EpgStore.search`, menu "Search the TV guide" |
| `UltraNetSpeed-Alex` (Magisk module) | Cannot be used in a normal app: it writes kernel/system properties and needs root. App-level replacement: "Network boost" (bigger read-ahead buffer, longer timeout, reconnect) | `Enhance.kt` `KEY_BOOST`, menu "Proxy, cache and network" |

Not added: the iptvx "TV magazine" grid view (not done yet), the Rust/Harmony/P2P/BitTorrent parts of video-proxy-server.
