# AGENTS.md

## Project

nfvid is a deliberately simple video player app for **Android TV**.

- **Target platform: Android 14 (API 34) only.** `minSdk = targetSdk = 34`.
  Do not add compatibility code, version checks or fallbacks for older
  Android releases; use API 34 platform APIs directly.
- Package / application id: `io.github.mads256h.nfvid`.
- Kotlin, Jetpack Compose with `androidx.tv:tv-material` for the UI (D-pad /
  remote navigation, leanback launcher). See "Engineering principles".

## Required features

1. **Hardware decoding** — use the device's hardware (MediaCodec) decoders.
   Only when there is no hardware decoder for a format, fall back to FFmpeg
   software decoding, and always report that as a warning.
2. **Audio passthrough** — bitstream compressed audio (AC-3, E-AC-3 incl.
   Atmos/JOC, DTS, DTS-HD, TrueHD) to the AVR/TV over HDMI instead of decoding
   to PCM, when the output device supports it.
3. **Display refresh rate matching** — switch the display mode to match the
   content frame rate (e.g. 23.976/24, 25, 50, 59.94/60 fps) during playback
   (`Surface.setFrameRate` / display mode switching) and restore afterwards.
4. **HDR** — HDR10, HDR10+, HLG and **Dolby Vision**; pass HDR metadata
   through to the display and let the display switch into the right HDR mode.
5. **HTTP streaming** — play media directly over plain `http://` (and https)
   URLs, with seeking via range requests. Cleartext HTTP must be permitted.
6. **HTTP directory browsing** — browse auto-generated HTTP directory
   listings (nginx/Apache/lighttpd-style index pages), navigate into
   subdirectories and play video files from them.
7. **Traceability / diagnostics** — problems during playback must never go
   unnoticed. Detect and log (logcat, with clear tags) anything that degrades
   playback, including:
   - dropped/skipped frames and A/V sync problems,
   - decoder errors, decoder fallbacks, unsupported formats or a failed HDR /
     Dolby Vision / passthrough setup (e.g. audio decoded to PCM instead of
     bitstreamed),
   - refresh-rate switch failures or a mode that doesn't match the content,
   - network problems: HTTP errors, download throughput below the stream's
     bitrate, rebuffering/stalls, retries.

   **Issues must also be shown in the UI**: a non-intrusive on-screen
   indicator/notification while playing when an issue occurs, plus a
   viewable details/stats overlay (decoder in use, codec/HDR format, audio
   output mode, display mode, dropped frames, buffer level, throughput).

Keep the app simple: a directory/URL browser and a player. Movie / series
folders (Radarr / Sonarr naming, `{tmdb=…}` tags) are shown as a poster
library from the `.nfo` files and artwork next to the videos. The home
screen combines the libraries of all sources into one "Movies" and one
"Series" grid; its "Files" tab lists the sources as plain file lists, and
movie / series pages keep "Browse files". The "Search" tab searches
Sonarr (series) and Radarr (movies) and adds what is picked: always with
the quality profile named "Any" (set up on the server as the best quality),
monitored and searched for right away. "Downloads" shows their download
queues, read only. Playback resumes where it was left, and
watched videos are marked (per video URL, kept on the device). No library
database, accounts, or other extra features unless asked.

## Engineering principles

- **Jetpack Compose** is the UI toolkit for the whole app (with
  `androidx.tv:tv-material` for TV components). No XML layouts or View-based
  UI, except where a platform/library component requires a View (e.g. the
  video `SurfaceView`), wrapped via `AndroidView`.
- **Prefer existing libraries** over writing our own, but only when they are
  high quality: actively maintained, widely used, well tested, and
  performant. If no library meets that bar, implement it ourselves. Justify
  new dependencies, and keep the dependency set small.
- **Playback uses AndroidX Media3 (ExoPlayer).** It provides MediaCodec
  hardware decoding, audio passthrough, HDR / Dolby Vision, HTTP streaming
  (`DefaultHttpDataSource` with range requests) and frame-rate hints, and its
  `AnalyticsListener` reports dropped frames, decoder events, audio
  underruns, bandwidth and load errors for the diagnostics requirements. Use
  only the Media3 modules actually needed (e.g. `media3-exoplayer`,
  `media3-ui-compose`). Software decoding comes from FFmpeg through
  [nextlib](https://github.com/anilbeesetti/nextlib) (Media3's own FFmpeg
  extension decodes audio only), built from source: see "FFmpeg (nextlib)".
- **Performance is a primary focus.** Keep the playback path lean (avoid
  unnecessary copies, allocations and main-thread work), keep the UI
  responsive on low-end TV hardware, avoid needless recompositions, and keep
  startup and time-to-first-frame fast.

## Code layout

Package `io.github.mads256h.nfvid`:

- `AppContainer` / `NfvidApplication` — app-wide singletons, including the
  single shared `OkHttpClient` (use it for streaming too, so connections are
  reused).
- `data/` — media sources (`MediaSource`, `parseSourceUrl`), persisted with
  DataStore by `SourceRepository`; player options (tunneled playback, prioritized
  audio / subtitle languages, what to do with DTS: `DtsOutput`) in
  `PlayerSettings`, in the same DataStore;
  language names come from `Languages` (ISO 639-1, device locale).
  `WatchHistory` (own DataStore file `watch_history`) keeps each video's
  resume position and watched mark by URL: watched from 90 % played, no
  position before 30 s (`WatchState.afterPlaying`).- `browse/` — HTTP directory listings: `DirectoryParser` (Jsoup; server
  agnostic, keeps only direct-child links), `DirectoryRepository` (fetch,
  in-memory cache, logging under tag `nfvid.Browse`).
- `library/` — movie / series folders: `LibraryFolder` (title, year and ids
  from folder names like "Fight Club (1999) {tmdb=550}"; a listing whose
  subfolders mostly carry such tags is a library), `NfoParser` (Kodi
  `<movie>` / `<tvshow>` / `<episodedetails>`, including all ratings, writers,
  cast and the stream details: video, every audio track, subtitle languages), `Artwork` (poster / fanart
  files), `MetadataSource` (`NfoMetadataSource`; another source such as TMDB
  can be added and is merged with `Metadata.fillFrom`) and
  `LibraryRepository` (cache, logs under tag `nfvid.Library`; each item and
  season is a Compose state, so screens reading `cached(...)` follow
  background updates in place, keeping focus and the open page).
  `LibraryStore` keeps the directory listings, items and seasons across
  restarts (`cacheDir/library.json`, kotlinx.serialization; raise its
  `VERSION` when the stored classes change incompatibly): read from
  `NfvidApplication.onCreate`, in use about 0.3 s after the process starts
  (before the first frame), saved 2 s after changes. A folder that is gone
  from the server (missing from a new listing of its parent, or HTTP 404)
  is dropped with everything cached in it (`DirectoryRepository.onRemoved`).
  `HomeLibrary` finds the library folders of all sources (a source that is
  a library, or libraries directly inside it) and splits them into movies
  and series (`HomeContent`). `HomeLibrary.sync` (on start and when coming
  back after 10 min) shows the cached content at once, then lists the
  sources and fetches every item again; season pages and grids under
  Files refresh what they show once per app start. Progress goes to
  `SyncStatus` (the `SyncIndicator` in the top-right corner). Images
  (posters, fanart, stills) stay in Coil's disk cache (512 MB) and are not
  fetched again.
  `Series.kt`: `Season` (season folders and their posters), `Episode` (episode
  nfo, thumbnail, SxxEyy fallback from the file name) and `SeasonDetails`
  (air dates, total runtime, format). The nfo files have no per-season text;
  season plots would need another source (e.g. TMDB).
  `LibraryEntry` groups movies of the same collection (two
  or more present) into one grid card; a grid that groups loads all items
  first. There is no collection artwork locally: the card uses the first
  movie's poster.
  `WatchProgress` counts watched videos of a season, series (without
  specials) or collection, and merges a movie's files; a series only lists
  its season folders for this once something in it has a state.
  Images load with Coil through the shared `OkHttpClient`.
- `player/` — `createPlayer` (ExoPlayer: hardware MediaCodec video decoders,
  FFmpeg renderers after them as the fallback, OkHttp data source behind
  `BufferedDataSource`, keyframe seeking, a 250 ms DTS-HD passthrough
  buffer),
  `DolbyVisionBrightness` (the brightness slider for HDR video: changes the
  Dolby Vision metadata of each frame on its way into the decoder, with
  `DolbyVisionRpu` and the clip-proof `BrightnessCurve`; HDR10 / HDR10+ HEVC
  is played as Dolby Vision 8.1 with made metadata while brightened),
  `DolbyVisionProfile7` (a setting, on by default: where no decoder lists
  profile 7, the extractors report profile 7 as `dvhe.08.LL` so Media3 picks
  the profile 8 decoder and can tunnel; `DolbyVisionBrightness` then drops
  the enhancement layer, NAL type 63, and `DolbyVisionRpu.toProfile81`
  converts the RPU like `dovi_tool -m 2`, byte for byte) and
  `PlaybackDiagnostics` (AnalyticsListener: logs under tag `nfvid.Player`,
  holds the state for the stats panel and records `PlaybackIssue`s).
  `TransferMonitor` measures download speed and file size from the HTTP
  transfers and logs each request (`SpeedMeter`: leaves out the bursts read
  from memory while the buffer is full); `FrameRateMonitor` measures the frame rate from frame
  timestamps (Matroska files usually don't declare one).
  `DrainDetector` decides when downloads are too slow: the buffer shrank
  over 30 s of uninterrupted loading (comparing speed with the bitrate
  warned constantly on WiFi, whose speed comes in bursts).
  `MatroskaZlib` wraps the extractors factory: Media3's Matroska extractor
  only supports header stripping and refused whole files with a
  zlib-compressed track ("ContentCompAlgo 0 not supported"; mkvmerge
  compresses PGS subtitles so), and passed tracks with an empty
  ContentCompression (zlib, the default) on still compressed. Its subclass
  inflates those tracks' samples (`InflatingTrackOutput`).
  `SurroundEncoding` (the DTS setting): wraps the audio sink
  (`SurroundEncodingAudioSink`); unless DTS is passed through it tells the
  player DTS is unsupported, so it is decoded, and in Dolby Digital mode
  every decoded surround stream (> 2 channels) is encoded to AC-3 5.1
  640 kbit/s with FFmpeg (`FfmpegAc3Encoder`, added by our nextlib patch)
  and passed through.
- `arr/` — Sonarr / Radarr (API v3): `ArrClient` (one server; the API key
  comes from the server's `initialize.json`, so only the URL is set up, in
  Settings), `ArrRepository` (the addresses in the settings DataStore,
  search, add, queue; logs under tag `nfvid.Arr`, each download problem
  once), `Downloads.kt` (`SearchResult`, and `Download`: queue records
  grouped by download, as Sonarr lists a season pack once per episode).
  JSON via kotlinx.serialization; tests parse trimmed real responses
  (`app/src/test/resources/arr`).
- `ui/` — Compose screens and Navigation 3 back stack (`NfvidApp`);
  `HomeScreen` is the start screen (tabs Movies / Series / Search /
  Downloads / Files, drawn once over the tab's contents so they keep focus,
  with a focus restorer so entering them lands on the current tab;
  `SearchTab`, `DownloadsTab`, `SourcesList` is the Files tab);
  `ArrServerScreen` sets a Sonarr / Radarr address;
  `SyncIndicator` shows the library update (not over the player);
  `PlayerScreen` renders through a `SurfaceView` (needed for HDR / Dolby
  Vision) via Media3 `ContentFrame`; `PlayerDiagnosticsUi` has the issue
  alert (errors stay on screen) and the stats panel (Down / Info / Menu).
  `TrackPanel` (Up) picks the audio / subtitle track for the current video
  (overriding the language preferences) and has the brightness slider (kept
  per video URL in `PlayerSettings`; orange where the scene's highlights
  lose detail); `Subtitles` draws cues with
  Media3's `SubtitleView`. `SettingsScreen` edits the language lists and
  tunneling. `LibraryScreen` has the poster grid (`LibraryGrid`, used by
  `BrowseScreen` for library folders unless browsing raw files, and for
  a collection's movies) and the movie page (`MovieScreen`); `SeriesScreen` has the series page (season
  row) and the season page (`SeasonScreen`: episode list and episode
  details). `WatchUi` draws the watched eye and progress bar over posters and
  stills and has the long-press menu (mark watched / unwatched, clear the
  resume position); `PlayerScreen` resumes unless started with `fromStart`
  and saves progress every 10 s, on pause and on leaving.
  `InfoScreen` (the menu's "Info") shows everything known about a movie,
  series, season, episode or collection: the sections come from
  `InfoSections` (plain functions, unit tested); file size and date from a
  HEAD request (`DirectoryRepository.fileInfo`).

Gotchas:

- Don't call `MutableList.removeFirst()/removeLast()`: with JDK 21 they
  compile to `java.util.List` methods that only exist on API 35+. Use
  `removeAt(...)`.
- Restore D-pad focus when returning to a list (see `rememberListFocus`).
- Request initial focus with `InitialFocus`, not a bare `requestFocus()`:
  requests made before the window has focus (cold start) are dropped,
  leaving nothing focused.
- `adb exec-out screencap` during playback captured the video on the test TV
  while controls were shown, but was black with nothing drawn over the video
  (likely a hardware overlay): check playback with the logs, not screenshots.

## Test device

Philips Google TV (TA5), Android 14, MediaTek MT9972, wired Ethernet
(100 Mbit/s: about 90 Mbit/s of download, less than the peaks of some 4K
remuxes, which then stall), reachable with `adb` on the LAN. Hardware decoders: H.264, HEVC, Dolby
Vision (several decoders; profile 8.6 verified), AV1, VP9, MPEG-2, MPEG-4.
**No VC-1 decoder** (neither hardware nor platform software), so VC-1
Blu-ray remuxes play through the FFmpeg fallback. That only became fast
enough for real time through the work in [PERFORMANCE.md](PERFORMANCE.md)
(with measurements and tools): FFmpeg's VC-1 decoder is single threaded
and the CPU is a 4-core Cortex-A73 running 32-bit (armeabi-v7a) userspace.
Test VC-1 changes with Planet Earth S01E01, also at 22:13–22:17 (only P
frames, the hardest part found), with a release build.
Passthrough of AC-3, E-AC-3, DTS-HD and TrueHD works.

Audio goes to a JBL Bar 500 on HDMI eARC, which can't play DTS, although
the TV's audio HAL lists DTS / DTS-HD for eARC (so Media3 passes it
through): hence the DTS setting. Measured with DTS-HD MA 5.1: decoding
(~6 % of a core) plus AC-3 encoding (~20-25 %) keeps tunneled playback.
Decoded multichannel PCM stays 5.1 only when tunneled (a direct output);
otherwise Android's mixer makes it 16-bit stereo. Float PCM output froze
tunneled video (the audio clock stalls), so the app outputs 16-bit.

Startup: a Matroska file's Cues (at the end of the file) are read before
playback starts; a remux with many tracks has megabytes of them (Fight
Club: 9.8 MB). Read in the extractor's small reads straight from OkHttp
that took 21 s; `BufferedDataSource` brings it to about 2 s.

The display has a single mode (3840x2160 @ 60 Hz), although the panel itself
runs at 144 Hz (`vendor.mtk.panel.vfreq`): Android cannot switch its refresh
rate, and `Surface.setFrameRate` hints change nothing, so 23.976 fps
content gets 3:2 pulldown (judder, also when tunneled). Only the TV's own
motion settings or an external player with 24 Hz HDMI output can avoid it.
The MediaTek H.264 / HEVC / Dolby Vision decoders support tunneled playback, which hands frames to the TV's own video pipeline
(an experiment to let the TV handle film cadence): it is a user setting,
toggled live with OK in the stats panel, and works with Dolby Vision and
TrueHD passthrough. Switching it rebuffers (about 1 s off, 6 s on). While
tunneled, the app cannot see dropped frames. Tunneled video follows the
audio clock: it freezes when the audio track ends before the video, so the
diagnostics detect a frozen picture and switch that video back to normal
playback. With Media3's default DTS-HD passthrough buffer (1 s) the audio
underran for 3-4 s after each tunneled start and seek, long enough for that
detector to turn tunneling off; `createPlayer` uses 250 ms (no underruns,
tunneled or not).

The TV's audio HAL needs each AudioTrack flushed before it is released.
Media3 1.12 skips that (`Flags.FLAG_SKIP_AUDIO_TRACK_FLUSH_BEFORE_RELEASE`,
on by default because 1.12 turns on all flags it doesn't list), so
`createPlayer` turns the flag off. Without it, seeking in Planet Earth
(FFmpeg VC-1 with DTS re-encoded to AC-3) froze playback within a few
seeks: HAL writes time out ("utils_out_write_data: ... timeout"), Media3
logs "Spurious audio timestamp", and the HAL stayed broken for every
video until the TV restarted. Inception (hardware video) didn't trigger it.

Brightness of HDR video can only be changed through Dolby Vision metadata:
what the GPU draws is limited to 1080p (`ro.surface_flinger.max_graphics_width`).
Scaling the RPU's color matrix visibly worked on the TV; the app changes the
luma curve instead, as that cannot clip. Screenshots do not show the effect.
Don't rely on the peaks films state (level 1, MaxCLL): some are far too high
or too low, and many are missing. Check RPU changes with `dovi_tool info`.
Not covered: HLG, and HDR10 in AV1 / VP9.

The Dolby Vision decoders list profiles 4, 5, 8, 9 and 10, not 7: without
the conversion Media3 rates profile 7 Blu-ray remuxes as beyond the decoders,
plays them on the profile 5 decoder and never tunnels them. Converted, a
FEL remux plays tunneled without drops in a release build; the debug build
is too slow for the per-frame work (half the frames dropped, decoder
flushes), so measure playback with a release build.

## Development environment

All development runs inside the Nix flake dev shell (`flake.nix`), which
provides the Android SDK, JDK 21, Gradle, ktlint and Android Studio:

```sh
nix develop --command ./gradlew assembleDebug
```

- Never rely on host-installed SDK/JDK; add new tooling to the flake.
- Keep `ktlint --relative 'app/src/**/*.kt' '*.kts' 'app/*.kts'` clean
  (`ktlint -F` fixes most). Its settings are in `.editorconfig`: Kotlin's
  coding conventions (`intellij_idea`), 140 columns, Composable functions
  named like classes.
- `compileSdk` / `buildToolsVersion` in `app/build.gradle.kts` must stay in
  sync with `platformVersion` / `buildToolsVersion` in `flake.nix`, and the
  TV API level with `tvPlatformVersion`.
- The flake includes an Android TV (API 34, x86) emulator image for testing;
  passthrough, HDR/Dolby Vision and refresh-rate switching need real
  hardware to verify.
- Release builds are shrunk by R8 (full mode, `proguard-android-optimize`)
  with resource shrinking. The keep rules of RecyclerView and Coil are
  ignored (`optimization.keepRules.ignoreFrom`): they only keep View code
  the app doesn't use. Check what keep rules cost in
  `app/build/outputs/mapping/release/configanalyzer.html`.
- Install a release build together with its baseline profile, or the TV
  runs it uncompiled until its idle maintenance compiles it (cold start
  ~1.1 s instead of ~0.34 s): `adb install-multiple --no-incremental -r
  <signed>.apk app/build/outputs/apk/release/baselineProfiles/0/*.dm`
  (the .dm's name must match the APK's; incremental installs skip
  compilation). The profile comes from the libraries (Compose etc.) and
  `app/src/main/baseline-prof.txt` (all of the app's code and
  kotlinx.serialization, which reads the library cache at startup).
- Two dev shells: `default` (everything, incl. emulator and Android Studio)
  and `ci` (just what building and testing needs). Keep both working.

## FFmpeg (nextlib)

The FFmpeg decoders come from the `third_party/nextlib` git submodule
(pinned to a release tag matching our Media3 version), included as a
composite build (`settings.gradle.kts`) in place of the
`nextlib-media3ext` Maven artifact. `third_party/patch-nextlib.sh` prepares
it (run after `git submodule update --init` and after an AGP bump; the build
fails with a message when needed):

- applies `third_party/patches/nextlib.patch`: adds the AC-3 encoder
  (`ffac3enc.cpp`, `FfmpegAc3Encoder`; regenerate the patch with
  `git -C third_party/nextlib diff HEAD -- . ':(exclude)gradle/libs.versions.toml'`,
  after `git add -N` for new files), DTS Express decoding, the VC-1 decoder and
  the VC-1 speed-ups (timestamps, two decoder instances in
  `split_decoder.h`, a decoder lead of up to 40 frames, waiting for a lead
  after starts and seeks, skipping the P frames' loop filter while the lead
  is short and B frames when late), YV12 rendering to the surface (no
  swscale RGBA conversion for SDR 4:2:0), builds only the ARM ABIs
  (so no FFmpeg on the x86 emulator), uses the JDK from the flake, applies
  the FFmpeg source patches in `third_party/patches/ffmpeg` and skips the
  native build when its output is up to date (setup.sh and those patches
  are hashed). See [PERFORMANCE.md](PERFORMANCE.md);
- sets nextlib's AGP version to ours (a build may contain only one).

The first build compiles FFmpeg, dav1d, libass etc. (several minutes); the
output is in `third_party/nextlib/ffmpeg/output` and cached in CI. The NDK,
CMake, SDK platform and build-tools versions nextlib needs are the `nextlib`
set in `flake.nix`: keep them in sync with nextlib's
`gradle/libs.versions.toml` when updating the submodule (then refresh the
patch). nextlib is GPL-3.0, like nfvid.

## CI

`.github/workflows/ci.yml` runs on pushes to `master` and on pull requests:
checks out submodules, runs `third_party/patch-nextlib.sh`, then
`nix develop .#ci --command ./gradlew testDebugUnitTest assembleDebug
assembleRelease`, then uploads the debug and release APKs as artifacts
(the release APK is unsigned for now). The Nix store, Gradle caches and the
FFmpeg build output are cached between runs.

Dependabot (`.github/dependabot.yml`) opens weekly update PRs for Gradle
dependencies, the `flake.lock` inputs, the nextlib submodule and the GitHub
Actions used. After a nixpkgs or AGP bump, check that the SDK versions still
match (see above); after a nextlib bump, see "FFmpeg (nextlib)".
