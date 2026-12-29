# Aster

Aster is a native Android downloader for media you have permission to save.
Paste an HTTP(S) link or share text to Aster, inspect the preview, choose
Music or Video, then confirm. No account, advertising, analytics or server
operated by Aster is involved. Previewing a link contacts the source and
may fetch artwork before you press Download.

## Install and build

Aster requires Android 10 (API 29) or newer with **64-bit ARM** support
and targets API 37. Each build produces one **arm64-v8a** APK with Python,
QuickJS and FFmpeg. To check compatibility, run
`adb shell getprop ro.product.cpu.abilist64` and look for `arm64-v8a`.

On x86_64 NixOS enable flakes and nix-command. Review the Android SDK terms
before using this flake, which accepts the SDK license in its Nixpkgs import.
The first run downloads the locked development environment, Gradle and Maven
dependencies. Use the repository root.
The build uses Python 3 (included in the Nix shell) to strip CPython test
and example extensions and the static QuickJS archive from the Android
wrapper. The QuickJS executable and Python runtime packages remain bundled.

```sh
nix develop
./gradlew assembleDebug
./gradlew test
./gradlew lint
python3 tests/media.py app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

For everyday testing on a phone, use the non-debuggable optimized build.
It enables R8 code and resource shrinking and uses the same local debug key
so you can update an existing development install without clearing its data.

```sh
./gradlew assembleOptimized
adb install -r app/build/outputs/apk/optimized/app-arm64-v8a-optimized.apk
```

Enable USB debugging and authorize your own device for the last step. Use
`adb -s SERIAL` with multiple devices. Alternatively, transfer the APK to
Android and allow installation from your chosen file manager. With direnv
and nix-direnv, review .envrc and run `direnv allow`.

The shell provides JDK 21, SDK platform 37.1, Build Tools 36.0.0, platform
tools including ADB, Python and host FFmpeg. It selects the Nix-compatible
aapt2 for Gradle. Native code comes prebuilt in AARs, so no local NDK build
is required. Android Studio can open the root Gradle project with the same
SDK and JDK. On NixOS launch it from the shell to inherit the environment.

## GitHub releases

[Android CI and release](.github/workflows/android.yml) checks pull requests
to `main` and pushes to `main`. It runs the version tests, Android unit
tests, lint, a minified release build and the local media smoke test.
Ordinary changes only run checks. Pull requests never receive signing secrets.

Before the first public release, review the distribution requirements below.
Use a dedicated Android release keystore, keep a secure backup outside Git,
and configure these GitHub Actions repository secrets under **Settings →
Secrets and variables → Actions**.

| Secret                      | Value                                  |
| --------------------------- | -------------------------------------- |
| `ANDROID_KEYSTORE_BASE64`   | Base64 encoding of the binary keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password                      |
| `ANDROID_KEY_ALIAS`         | Signing key alias                      |
| `ANDROID_KEY_PASSWORD`      | Private key password                   |

For example, from the repository root with an authenticated GitHub CLI,
use `base64 -w 0 /path/to/aster.jks | gh secret set ANDROID_KEYSTORE_BASE64`
on Linux. Use the same signing key for future updates. Local debug and
optimized APKs use a different key and cannot update a release installation.

To publish, change both literals in [app/build.gradle.kts](app/build.gradle.kts)
in the same push. For example, set `versionName = "0.3.1"` and increase
`versionCode` from 3 to 4. Use a fresh version name for each release.
After checks pass on `main`, a separate job verifies the package, ARM64
architecture and version, signs the APK and publishes `Aster-0.3.1-arm64-v8a.apk`
and its `.sha256` checksum under tag `v0.3.1`. A suffix such as `-rc.1` marks a
prerelease. If signing secrets are missing, configure them and rerun the
failed release job while the unsigned artifact is available (three days),
or rerun all jobs on the original push.

## Formatting

Run `nix fmt` from the repository root or `treefmt` in the development shell.
Use `nix flake check` to check formatting without modifying the working tree.
The formatters and exclusions are configured in [treefmt.nix](treefmt.nix).

## Using Aster

- **Home** accepts pasted or shared links and loads a preview automatically.
  Single YouTube videos use oEmbed for the title, creator and thumbnail.
  Duration is omitted on this path. Downloads still use yt-dlp for format selection.
  YouTube playlists use the compact YouTube Music share metadata so custom
  covers take priority over video thumbnails. If unavailable, Aster tries
  oEmbed and then yt-dlp. Home requests playlist metadata with no video list
  and displays a count only when the source supplies one.
- **Download all** queues the playlist immediately. Aster discovers videos in
  the foreground service and can start the first transfer during discovery.
  **Select videos** shows the first video immediately and adds batches of up
  to 20 as they arrive. Available items start selected. Once you change the
  selection or open download options, new arrivals stay unchecked. You can
  download the current selection before the rest of the list loads.
  The sliders there reveal search, invert selection and duplicate controls.
  Skip downloaded checks the archive for the final mode and destination.
- **The sliders beside Download** open the configuration sheet. Choose a mode, format, quality,
  folder and metadata options. **Advanced options** lets you embed cover art, title
  and artist, album and track details, description or chapters. You can also
  save available subtitles (VTT), a JPG thumbnail or a descriptive JSON file
  in your chosen folder or Downloads/Aster. All options are off by default. Set
  persistent defaults in **Settings → Download metadata**. The link preview
  is independent of these choices. Add to queue appends to a running queue or
  leaves an idle queue ready for Resume queue. Reopening Aster resumes pending work.
- **Downloads** groups new playlists into cards. Open a card to browse its
  videos and manage individual transfers. Pause, resume, retry or cancel a
  group from its card. Cancelling keeps completed files. The Completed
  filter and History show individual files.
- **Transfer details** show progress, speed and ETA when
  yt-dlp reports them. Downloads shows the combined speed of active transfers.
  Aster waits for an eligible connection when offline and retries transient
  connection failures after 2, 4 and 8 seconds. Pause stops the current
  download and keeps partial data when possible. Resume
  starts another request against that data. An unavailable item fails
  independently. Retry it without repeating the entire batch.
- **Convert** processes local files one at a time, independently of downloads.
  Choose Audio to convert sound or extract it from video, or Video to change
  containers, codecs, resolution or frame rate. Auto copies compatible streams.
  Aster uses the first video and audio tracks and omits subtitles.
  Keep space free for a temporary input copy and the converted file.
  Cancelling stops the remaining batch and keeps completed files. The last
  20 outputs are available to open or share on Convert. If Android stops
  the service, select unfinished files again.
- **History** lists completed files. Open the row menu to open, share,
  or delete a file, or to remove its history entry.
- **Settings** controls the default mode, per-mode folders, theme, AMOLED
  background, Wi-Fi policy, result notifications and transfer rate in KiB/s.
  Rate and destination changes apply to future transfers and newly queued
  items respectively. The foreground notification remains required while
  running. Android controls its visibility.
- **Settings → Appearance → App icon** changes the launcher icon independently
  of the app theme. Follow system uses the phone’s light or dark theme. You can
  also choose Light or Dark. Some launchers cache icons or apply their own colors,
  and switching icons may require adding the Home screen shortcut again.
- Default folders are `Music/Aster/` and `Movies/Aster/`. The system folder
  picker grants ongoing access to custom trees. Open or share a completed
  file through Android. Removing its history leaves the file and duplicate
  record intact. Confirming file deletion removes the file, row and its
  archive key. Clearing an archive leaves history and files untouched.
  Download again intentionally bypasses duplicate checks and creates a new file.

## Download configuration

Music defaults to Original audio. Select MP3, M4A or Opus to request a
specific output format and optional bitrate. Video also supports
MKV and optional resolution limits. Playlist subfolders and numbering apply
to the default storage folders. Duplicate checks use mode and destination,
so use Download again to save another format of an archived item.

**Music (default)**

Keep the audio stream without re-encoding, preferring M4A, then WebM,
MP3 or Opus. If the source only offers combined audio and video, select
an explicit audio format to extract the audio. Cover art and metadata
may still require FFmpeg.

```text
-f "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio[ext=mp3]/bestaudio[ext=opus]"
```

**Video**

Select the best available video and audio streams without an artificial
resolution cap, merge into MP4, and remux to MP4 without re-encoding whenever
possible so original quality is preserved. Incompatible codecs must be
reported clearly rather than silently reducing quality.

Equivalent `yt-dlp` flags:

```text
-f "bestvideo*+bestaudio/best"
--merge-output-format mp4
--remux-video mp4
```

### Shared download configuration

All shared options live in one centralized configuration used by both modes,
mirroring the existing desktop wrapper. Options must remain internally
configurable without duplicating them per download mode.

```text
--concurrent-fragments 4
--retries 10
--fragment-retries 10
--retry-sleep "http:exp=5:60"
--retry-sleep "fragment:exp=2:30"
--yes-playlist
--continue
--part
--no-overwrites
--no-abort-on-error
--abort-on-unavailable-fragments
```

## Architecture and data

Source is under `app/src/main/java/dev/aster`.

- MainActivity, Downloads and Settings are Material 3 Compose surfaces.
  AsterModel exposes StateFlow and writes local DataStore preferences.
  Downloads uses Room paging for the selected filter. The first load reads
  48 rows. Further pages contain 24 rows, with a prefetch distance of 10
  and a target window of 96 loaded rows. Scrolling back reloads evicted
  pages. Live progress is tracked by task ID between stage changes.
- Queue defines Room tasks and a separate archive keyed by extractor and
  media ID, mode and destination. Generic IDs can be ambiguous, so those
  keys include a URL digest. The archive replaces separate text files.
- DownloadService runs up to three yt-dlp workers. Two items can transfer
  while another prepares its streams or processes a completed download.
  At admission, a downstream estimate of 2 Mbps or less or severe thermal
  pressure limits the queue to one worker and one fragment. Up to 8 Mbps
  or moderate thermal pressure allows two workers and two fragments.
  Otherwise the queue can use three workers and four fragments per transfer.
  A zero bandwidth estimate means unknown. Running jobs keep their limits.
  File publication runs separately, one file at a time. The service checks for
  validated connectivity and applies Wi-Fi restrictions during transfers.
  Opening the app recovers interrupted rows while preserving paused rows.
  Notification actions can cancel or retry an item.
- A bundled yt-dlp plugin reserves two transfer slots and one postprocessing
  slot using process-owned file locks. A nonzero bandwidth limit reserves both
  transfer slots for one media download and uses a single fragment. Rate changes
  apply to newly started workers. Metadata requests are outside the bandwidth cap.
  HTTP 429 responses to yt-dlp queue requests trigger a shared cooldown starting
  at 15 seconds, doubling on repeated rejections up to 5 minutes. Longer
  Retry-After values take precedence. During the next minute, new requests
  start at most once a second. In-flight transfers can continue.
- A valid paste starts a private interpreter alongside the preview. A single
  item can prefetch stream information over an allowed network, without
  starting a download. The matching download reuses that interpreter even
  if extraction is in progress. Playlist previews never prefetch individual
  videos. Replacing the link releases unclaimed work. An unused interpreter
  expires after two minutes.
- Downloads reuse private Python interpreters for up to 32 jobs each.
  Every job gets a fresh yt-dlp session. Each interpreter caches up to four
  small video format lists for two minutes, excluding live streams. The app
  caches up to 24 previews for two minutes. Both caches are in memory.
  Compatible audio streams at automatic quality skip extraction. Matching
  single-stream videos skip remuxing. Metadata and necessary fixups still run.
- Engine uses the [Android wrapper](https://github.com/yausername/youtubedl-android)
  for initialization, discovery and fallback when the worker cannot start.
  Discovery uses a flat, lazy playlist.
  The first item is committed immediately, then batches of up to 20.
  Each transaction updates the playlist position alongside the new rows.
  Resume starts at the next position. If the source playlist changes order
  between runs, items may move across that boundary. Each chosen
  entry runs separately with `--no-playlist --playlist-items 1` after the
  shared options to avoid downloading a whole list for every row.
- Storage can write a matching single HTTP stream directly into a hidden
  pending file when all optional metadata is off and Android exposes a writable path to
  the same file. Other jobs use an app-private working directory. Interrupted
  direct transfers are copied back to private partial files for resume when
  possible. Only completed files are published. Default destinations use
  [MediaStore](https://developer.android.com/training/data-storage/shared/media)
  pending rows. Custom folders use new [SAF documents](https://developer.android.com/training/data-storage/shared/documents)
  with a random suffix. Output names are sanitized. Copy failures trigger
  best-effort cleanup. Completion and archive insertion share a Room
  transaction after publication.

Links, artwork URLs and history are local app data and can contain sensitive query strings.
Use trusted URLs. Aster does not log engine error output or request broad
storage access. It provides no DRM bypass or login flow.

## Limitations

- Site support depends on the embedded yt-dlp (2026.12.12).
  Site changes, authentication, regional restrictions and unavailable
  formats can prevent extraction. There is no automatic engine update.
  Check Settings for runtime versions. Some playlist entries have no
  usable link or stable identity. Nested playlists are not expanded.
- Percentage describes the current stream. A separate audio stream can
  restart at zero. Range resume depends on the server. Interrupted
  post-processing may need another transfer. Keep room for input streams,
  converted output and the published copy. A custom provider may expose
  a document while it is copied or may not index it in other media apps.
- Android can stop a [data sync foreground service](https://developer.android.com/develop/background-work/services/fgs/timeout).
  Reopen Aster to resume after process death. A forced stop between file
  publication and Room commit can leave an untracked file and cause another
  copy on retry. Removing files outside Aster does not clear archive records.
- Wi-Fi only governs queued transfers. Metadata and thumbnail requests
  can still use mobile data. Cancellation during native processing is
  best effort. No universal device, codec or site compatibility is implied.

## Maintenance and licensing

Review [yt-dlp options](https://github.com/yt-dlp/yt-dlp#usage-and-options)
and wrapper releases together. Pin library and ffmpeg at the same version
in app/build.gradle.kts. Verify the packaged Python, QuickJS, FFmpeg,
yt-dlp and ABI set when upgrading. The first build downloads the pinned
yt-dlp release from GitHub and verifies its SHA-256 before caching it
for offline builds. Update both values in `app/build.gradle.kts` together.
Aster replaces stale extracted copies on first engine use after an upgrade. Update
Gradle with the wrapper task, check [AGP compatibility](https://developer.android.com/build/releases/agp-9-4-0-release-notes),
and update Nixpkgs with `nix flake update nixpkgs`. Review flake.lock and
rerun the build and tests.

Original Aster code uses the [MIT license](LICENSE). Kotlin, AndroidX
and Coil use Apache 2.0. The wrapper is GPL-3.0. The bundled ARM64 FFmpeg
configuration enables GPL and version 3. See [FFmpeg licensing](https://ffmpeg.org/legal.html)
and [yt-dlp licensing](https://github.com/yt-dlp/yt-dlp#licensing) for
component and binary terms. Upstream yt-dlp source is primarily Unlicense.
Before distributing a combined APK, audit all bundled binaries and
dependencies including Python, QuickJS, codecs and libraries, retain
copyrights, notices and license texts, satisfy GPLv3 terms for the combined
work and provide complete corresponding source including build scripts and
modifications. This development build is not a distribution compliance bundle.

## Verification

The host suite covers argument generation, URL and filename handling,
progress, failed publication cleanup, Room recovery, playlist continuation,
retry and independent archives. The media smoke test uses a generated CC0
clip on loopback, the APK's yt-dlp and host FFmpeg. It checks MP3 output,
MP4 stream codecs and HTTP range resume from an 8 KiB partial file.
Android device behavior, real sites and artwork embedding remain unverified.
The host UI smoke test renders the main tabs, playlist and download sheet
with Robolectric at 360 × 800 dp. Physical device checks are still needed.
