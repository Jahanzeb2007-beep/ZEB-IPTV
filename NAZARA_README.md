# Zeb IPTV — live TV + free movies player (built on mpv-android)

## 1.10 — Settings, Updates, About, Terms, light debug build
- New menu item **Settings, updates and about** -> one screen with **Updates**, **About us**, **Terms of use** (and the old Player settings). English / Hindi / Urdu.
- **Updates**: the app reads the newest GitHub Release of its own repo. Newer than the installed version -> a banner slides in
  at the top (at most every 12 h; tap it to open the Updates screen). The screen also has *Check for updates*, *Download update*
  and an on/off switch. Download opens in the browser (no extra permission). Needs a **Public** repo.
  **How to publish an update:** build, sign, then Releases > Draft a new release > tag like `v1.11` > attach the signed APK(s) > Publish.
  File names that contain `arm64-v8a`, `armeabi-v7a` or `universal` are picked to match the phone.
- **Debug build is now light**: R8 shrinking + resource shrinking are on for debug too (same features, smaller APK).
  Release stays the one you sign and upload to the stores / GitHub Releases.
- README rewritten for the stores (Samsung, Huawei, F-Droid, APKPure ...). Put real screenshots into `docs/screenshots/`.

## HOW TO BUILD (step by step)
1. GitHub: create a new repo, set it to **Public** (needed so the phone can read the daily playlists / EPG).
2. In the repo click **Add file > Create new file**, name it `.github/workflows/build.yml`, paste the content of `build.yml`
   (sent separately) and commit. Do the same for `unzip.yml`, `curate.yml` and `epg.yml`.
3. **Add file > Upload files**: upload `Zeb-IPTV-source-v1_9.zip` into the repo ROOT (do not unzip it) and commit.
   `auto-unzip` (Actions tab) unzips it, deletes the zip and starts `build` by itself.
4. When `build` is green (first time 40-90 min, later builds are much faster): open the run > Artifacts >
   download `Zeb-IPTV-arm64-v8a-RELEASE` (if it says "not compatible" take the armeabi-v7a one) and install it.
5. Actions > `curate-playlists` > Run workflow, then `epg-daily` > Run workflow (once; afterwards they run by themselves).
6. A newer version later: just upload the new zip the same way (step 3).
All APKs are signed with the key `zeb-release.jks` in this zip, so a new version installs over the old one.

## 1.9 — Speed + size
- Release build (R8 shrunk, only English / Hindi / Urdu resources): smaller APK, faster start than the old debug build.
- Channel rows no longer create new drawables while scrolling (less garbage collection on a 3 GB phone).
- Lists that come from the server-checked `playlists/` folder open instantly (no 2-minute re-test on the phone).
  Menu > "Show all / re-check" still tests links on the phone when you want.

## 1.8 — Kids, movie channels, shorts, dramas, daily EPG
- **New tabs: "Kids & Cartoons" and "Movie Channels"** (worldwide, Pakistan / India / USA first). `tools/curate.py` builds
  `playlists/kids.m3u` and `playlists/movies.m3u` twice a day from the iptv-org API + category playlists and keeps ONLY the
  streams that answer. Until the first run the app reads the iptv-org category playlists directly and its own on-phone
  checker hides dead links.
- **Free Movies: new chips** — Short Films, Short Dramas, TV Series & Dramas, Kids Cartoons, HD Movies. Everything comes from
  the Internet Archive; Short Dramas / web series only show items with a Creative Commons licence. HD: when a film has the
  Archive's own "h.264 HD" copy, that one is played first.
- **Daily EPG**: `epg.yml` (every day 21:30 UTC) builds `epg_pk`, `epg_in`, `epg_world` (more sources added: EPGTalk
  Free-TV / UK / US guides). The Kids, Movie and World tabs read all of them.
- **No more manual links**: the APK now learns the GitHub repo it was built in (`BuildConfig.REPO`) and reads
  `playlists/` (branch main) and `epg-data` from it by itself. The repo MUST be **Public** for the phone to read those
  raw files (a Private repo answers 404 and the app falls back to the public sources).
- Not added on purpose: modern paid short-drama apps (ReelShort / DramaBox style) and Stalker / login portals; they are licensed
  or need a login. The Internet Archive upload (S3) docs you sent are for uploading; this app only plays, so they were used as a
  reference for the search / download URLs.


## New in 1.5
- **Android 10 and newer only** (minSdk 29). Made for Android phones AND Android TV (remote / d-pad focus highlight on
  channel rows and posters). Reference phone: vivo Y15s (Android 12, 3 GB RAM). Weak-phone mode stays automatic
  (4 GB or less): fewer parallel checks, small buffers.
- **TV guide**: channels are now matched to the guide by tvg-id **and by channel name** (HD/SD, brackets, dots ignored),
  and channels without any tvg-id get a guide too. Built-in guides for Pakistan and India (epgshare01 PK1 / IN4);
  the "PK + IN checked" tab reads both. Order of guide links: this playlist's own link, your general link, the
  playlist header, then the built-in one.
- **Long-press a channel**: favourite / TV guide of that channel (yesterday, today, tomorrow) / Cast to TV.
  In the guide: tap a past programme = catch-up (Xtream providers with a TV archive; the provider's server time zone
  is read automatically), tap the running one = play, tap a future one = reminder (notification 2 min before).
- **Xtream series**: every Xtream login now has Live, Movies and Series tabs; a series opens its episode list.
- **Record** (player menu): saves what is playing into `Android/data/app.zeb.iptv/files/Movies/Zeb-IPTV-recordings/*.mkv`
  (mpv `stream-record`). Press Record again to stop.
- **Cast** (player menu and long-press): Chromecast / Google TV through Google's default receiver. Needs Google Play
  services. Only internet (http/https) streams. The TV fetches the stream itself, so providers that tie a stream to
  your phone's IP will not work.
- **Multi-view** (menu): two channels at once (Android's own decoder, because libmpv can run only once per app).
  Sound from the tile whose speaker button is pressed. Plays what Android can play (HLS, MP4, most MPEG-TS).
- **Several playlists, each with its own guide link** (field in "Add playlist"; long-press a playlist tab > TV guide).
- **Parental control / Kids mode** (menu): PIN (stored as salted SHA-256), hides channels whose name or category
  looks adult (built-in words + your own words), and asks the PIN before adding/removing playlists, settings,
  movies, DNS, backup. The PIN lives only on the phone: clearing app data removes it.
- **DNS helper**: copies the host name of a Private DNS provider (Google, Cloudflare, Cloudflare Family, Quad9,
  AdGuard, AdGuard Family) and opens Settings. Android's own Private DNS then covers the whole phone, video player
  included. Nothing is routed through this app (the third-party "smart DNS" VPN app was NOT added on purpose).
- **Backup / Restore** (menu): one JSON file with favourites, playlists, Xtream logins and guide links. The logins
  are in plain text: keep the file private. Imported local M3U files are not included.
- **Languages**: English, Hindi (हिन्दी), Urdu (اردو) for all Zeb IPTV screens. The original mpv player screens
  stay in their existing languages.
- EPG: `tools/build_epg.py` + `.github/workflows/epg.yml` merge many Pakistan + India guides daily (see EPG_BASE in Sources.kt).
- Not built: full time-line guide grid (use the per-channel guide instead), Stalker portals, Samsung Smart View
  casting, offline downloads, DVR scheduling in advance.
- This version was checked for syntax only; it could not be compiled where it was written. If the GitHub build
  shows red errors, send the error lines.

## 1.7 — Speed test, proxy, cache, guide search
- **Speed test** (menu): fast.com download speed + ping, with advice for SD / HD / Full HD / 4K.
- **Play via proxy** (long-press a channel): for streams that answer "403 Forbidden" to the player. Follows redirects,
  sends a browser User-Agent and Referer, keeps seeking working, rewrites HLS playlists.
- **Menu > Proxy, cache and network**: use the proxy for all channels, use it for movies (movies are kept in a
  500 MB disk cache so a watched movie replays without internet), **Network boost** (bigger buffer), clear cache.
- **Search the TV guide** (menu): find a programme by name in the next 48 hours; tap to play, remind or catch up.
- Not possible in an app: the root-only UltraNetSpeed Magisk module (kernel tweaks). "Network boost" is the app-level version.

## 1.6 — TMDB removed
- The "Latest Movies by country" screen and every TMDB key / notice were removed for good. No API key is needed
  anywhere in the app. Free Movies (Internet Archive collections + Wikimedia Commons) stays.

## New in 1.3
- **Free Movies now has 17 categories** (Comedy, Drama, Romance, Action & Adventure, Crime, Mystery, Thriller,
  Horror, Sci-Fi, Western, War, Musical, Film Noir, Animation, Documentary, Silent Film). Source stays the
  Internet Archive public-domain library, so everything in it is legal to watch. Some categories may have
  fewer films than others.
- Whole project is in this one zip (app, build scripts, GitHub workflows, curator tool, docs).
- NoFlix was reviewed and NOT added: it plays current movies and TV through an unlicensed third-party streaming
  site inside a WebView, which this app does not do.

## New in 1.2 — Premium look (native, made for 3 GB phones)
- **New dark "cinema" theme** for the Live TV and Movies screens: near-black background, wine-red header glow,
  rounded cards, pill chips, gold favourites star / "Now:" TV-guide text. Colours follow the zinc dark palette of
  shadcn/ui and the neutral dark feel of Open WebUI, rebuilt as plain Android XML.
- **Channel cards**: rounded logo tile, bold name, group or "Now playing" line, press ripple.
- **Free Movies is now a Netflix-style poster grid** (2:3 posters, 3 columns on phones, more on wide screens).
  Posters load through the same tiny cache as channel logos.
- **Search bar with icon**, pill category chips, thin progress line.
- **Light on RAM on purpose**: no WebView, no animation library, no blur. Only vector icons, shape drawables and
  RecyclerView recycling. The mpv player screen, settings and all 1.1 features are unchanged.
- Version is now `nazara-1.2` (versionCode 50).

## New in 1.1 (ideas taken from IPTVnator and ynoTV, rebuilt light for Android)
- **Xtream Codes login** (menu > "Add Xtream Codes login"): server + username + password, or paste the full
  `get.php?username=..&password=..` link. You get two tabs: **Live** and **Movies**, with channel logos and the
  TV guide from the provider (`xmltv.php`). The JSON is read as a stream (low RAM). Movies are capped at 4000 items.
  Xtream channels are NOT tested one by one (providers often limit parallel connections).
- **Categories** (filter icon): filter any list by group-title / provider category.
- **Recent** tab: the last 30 channels you watched.
- **Import M3U file** (menu): pick a .m3u/.m3u8 from the phone, it becomes its own tab.
- **Weak-phone mode** (automatic when RAM is about 4 GB or less, e.g. vivo Y15s 3 GB): 6 parallel link checks
  instead of 16, 10 s read-ahead, 32 MB cache, 4 decoder threads, and a warning when choosing Balanced/Quality.
- **Bug fixes**: saved copies / working-lists of custom playlists are now tied to the playlist link (before, removing
  one playlist could show another playlist's saved copy); cloud backup of saved logins is switched off.
- Not ported (desktop-only or too heavy for 3 GB phones): multiview 2x2, DVR recording, Stremio/Nuvio/Jellyfin,
  Stalker portals, series browsing for Xtream.


## Features
- **Live TV home screen** (`app/src/main/java/is/xyz/mpv/live/`)
  - Tabs: Favourites, Pakistan, India, USA, World, Free TV, "PK + IN checked", plus your own M3U links
  - Fallbacks per tab: iptv-org -> Free-TV / my-curated-iptv -> last saved offline copy
  - Only working channels are shown (each link tested on the phone, saved for 6 hours)
  - **Channel logos** (from the playlist's tvg-logo, cached on disk, coloured letter as fallback)
  - **EPG / TV guide**: shows "Now: ... until HH:MM" under channels that have a guide.
    Guide links come from (1) the link you set in menu > "TV guide (EPG) link", (2) the playlist header
    (`x-tvg-url`), (3) a built-in public guide for USA. Public guides for Pakistan/India are rare;
    if you have an XMLTV link (.xml or .xml.gz), paste it in that menu and it works for every tab.
  - Search, favourites (long-press a channel), add playlist link
- **Free Movies** (movie icon): public-domain films from the Internet Archive, with posters, search and
  categories. Legal, no API key. (Paid-service movie scrapers are NOT included.)
- **Enhance menu** (slider icon): Off / Light / Balanced / Quality
  - Light = brightness, contrast, saturation (default, cheap)
  - Balanced = Light + AMD FSR upscaler (`assets/shaders/FSR.glsl`, MIT, port by agyild; uses gpu-next)
  - Quality = Balanced + debanding
  - Smooth mode = lowest stream quality
- **Network tuning**: auto-reconnect, 15 s timeout, 20 s read-ahead
- **Daily server-side checker**: `tools/curate.py` + `.github/workflows/curate.yml` save only working
  channels to `playlists/`. Put your raw URL in `Sources.CURATED_BASE` to use them.
- Original mpv player, "Open file or URL" and player settings are still in the menu.

## Android versions
- minSdk is **29 (Android 10)** since 1.5. Android 5-9 are not supported any more.

## Build with GitHub Actions
1. Create a new GitHub repo (Private), upload ALL files from this zip (keep the `.github` folder).
2. Actions tab -> workflow **build** -> **Run workflow**. First build takes ~40-90 min.
3. Download the APK from **Artifacts**:
   - `Zeb-IPTV-arm64-v8a` for most phones
   - `Zeb-IPTV-armeabi-v7a` if the first says "not compatible" (some Android Go phones are 32-bit)
4. Optional: run **curate-playlists** once, then set `CURATED_BASE`.

If the build fails, copy the red error lines from the Actions log and send them to Claude.

## Notes
- App id is `app.zeb.iptv` (installs next to normal mpv-android).
- GPL: mpv-android is GPL, so if you share the APK, share the source code too.
