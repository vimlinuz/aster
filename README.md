# Aster

Aster is a planned native Android media downloader: a clean Android interface
for the workflow of an existing Linux shell wrapper around `yt-dlp`. The name
*Aster* replaces the working name *Pull* used in the original project brief;
paths, archive names and UI labels below are adapted accordingly.

Aster is intended to be minimal, open source, local-only, and free of
advertisements, analytics, tracking, and account requirements.

---

## Document status: intended design, not verified implementation

This README is a **draft specification and roadmap**. It reflects the project
brief and the agreed development order, not a finished application.

| Category | Status in this commit |
| --- | --- |
| `LICENSE` (MIT, Copyright (c) 2026 vimlinuz) | **Verified** — present in the repository |
| Repository contents | **Verified** — `LICENSE` and this README only; no app sources, Gradle project, Nix flake, tests, or APK |
| Every feature, flag, screen, path, and workflow described below | **Intended** — designed, not implemented, built, or tested |
| Specific dependency versions, Nixpkgs revision, Android min/target SDK, supported ABIs, final build commands and APK output paths | **To be decided and verified by the implementation owner** |

Nothing in this document should be read as a claim that a build, unit test,
lint check, or on-device download has succeeded. Verification results will be
recorded here only after the implementation owner runs them.

---

## Overview

Aster will wrap `yt-dlp` and FFmpeg behind a small Kotlin/Jetpack Compose
application so that media available to a user on their own devices can be
downloaded, converted, and saved through Android's scoped storage APIs.

Technology direction (intended):

- Kotlin, Jetpack Compose, Material 3
- Gradle Kotlin DSL
- `yt-dlp` via `youtubedl-android` or another actively maintained,
  Android-compatible integration — **integration choice and upstream
  documentation to be verified before implementation**
- FFmpeg for audio extraction, conversion, and video remuxing
- Room for persistent download history, DataStore for preferences
- Kotlin Coroutines and Flow, ViewModels with StateFlow for UI state
- Foreground service for background downloads
- Nix flake for a reproducible terminal-based development environment

Dependencies should be current, stable, mutually compatible, and kept to a
minimum. Avoid unnecessary abstraction and overengineering.

---

## Intended features

### Download modes

**Music (default)**

Select the best available audio stream, extract and convert it to MP3 using
the highest-quality variable-bitrate encoding, embed the thumbnail as cover
art, and embed available metadata.

Equivalent `yt-dlp` flags:

```text
-f "bestaudio/best"
-x
--audio-format mp3
--audio-quality 0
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
--sleep-requests 1
--sleep-interval 5
--max-sleep-interval 15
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
--embed-thumbnail
--embed-metadata
--convert-thumbnails jpg
```

The chosen Android integration's argument API must be used instead of
constructing shell commands from user input.

### Playlist support

- Detect playlists automatically and offer the whole playlist or an individual
  item, including display of title, thumbnail, and item count when available.
- Allow selecting individual playlist entries.
- Show current item and overall playlist progress.
- Process items sequentially by default; skip completed items; continue past
  unavailable items and report failures.
- Support retrying failed items independently and resuming interrupted
  playlists without restarting from the beginning.

### Download archives and resume

- Maintain separate, persistent archives for audio and video (intended names
  `.aster-mp3.archive` and `.aster-video.archive`, adapted from the brief's
  `.pull-mp3.archive` and `.pull-video.archive`).
- Identify media by extractor name and media ID so audio and video histories
  are independent and the same media can be downloaded in both formats.
- Prevent duplicates within the same mode and destination.
- Record completion only after successful processing and storage.
- Preserve partial downloads across app restarts and resume where supported.
- Provide an explicit "download again" option; never overwrite existing user
  files.
- Download and post-process in app-specific temporary storage; publish
  completed files only after successful post-processing.

### Android storage integration

- Use scoped storage APIs; default locations `Music/Aster/` and `Movies/Aster/`.
- Allow custom directories via the Storage Access Framework (SAF).
- Make completed files visible to other media applications using MediaStore
  where appropriate.
- Avoid unnecessary storage permissions, handle insufficient storage
  gracefully, and clean up obsolete temporary files without deleting resumable
  files.

### Background downloads

- Foreground service with a persistent progress notification that survives
  app minimization.
- Pause, resume, and cancellation where supported by the underlying engine.
- Persist the download queue across app restarts and handle network
  interruptions; respect Android background execution restrictions.
- Provide retry and cancellation notification actions.
- Report accurate states: queued, metadata extraction, waiting, downloading,
  merging, post-processing, paused, completed, failed, and cancelled.

### Share integration

Register as a share target for text URLs so that sharing a supported URL from
another app opens Aster with the URL populated, metadata displayed, Music or
Video selectable, and download starting only after user confirmation. Direct
clipboard paste will also be supported.

---

## User interface direction

The agreed approach is **a minimal UI first**, then a polished version later.

**Phase 1 — minimal UI (first):** a small, functional single-screen experience
with URL input, paste action, Music/Video choice (Music default), start
download, and visible download status. No decorative abstractions or
non-functional buttons.

**Phase 2 — full UI (later):** three primary screens following Material 3
guidelines, with light/dark themes following the system by default, Material
You dynamic colors, optional AMOLED black mode, subtle animations,
edge-to-edge layout, accessible controls, consistent typography and spacing.

- **Home:** Pull/Aster title, URL input, paste, media thumbnail preview,
  title, creator, duration, Music/Video segmented selector, active download
  progress, playlist selection where applicable.
- **Downloads:** active, queued, completed, and failed downloads with progress
  percentage, speed, estimated time remaining, pause/resume/cancel/retry,
  open and share file, remove history entry (kept separate from deleting the
  actual file, which requires confirmation).
- **Settings:** default download mode, audio and video directories, theme,
  AMOLED mode, Wi-Fi-only downloads, notification preferences, rate-limiting
  settings, archive management, yt-dlp version, FFmpeg version, app version,
  and about/open-source licenses.

---

## Intended architecture

```text
app/
  data/
    database/       # Room: history, queue, playlist state
    preferences/    # DataStore
    repository/
  download/
    DownloadManager
    DownloadService
    DownloadQueue
    DownloadArchive
    YtDlpEngine
    DownloadOptions
  ui/
    home/
    downloads/
    settings/
    components/
    theme/
  model/
  util/
```

ViewModels and StateFlow hold UI state. The download engine stays independent
of the UI so it can be tested and replaced without rewriting screens.

Explicit download states: `Queued`, `Extracting`, `Waiting`, `Downloading`,
`Processing`, `Paused`, `Completed`, `Failed`, `Cancelled`.

---

## Development environment (Nix first)

The Nix flake is the **first deliverable** after this document: it provides the
required toolchain and dependencies reproducibly from the terminal, without
machine-specific paths and without requiring Android Studio.

Intended contents: `flake.nix`, `flake.lock`, `.envrc` for direnv, `.gitignore`,
and the Gradle wrapper. The shell should provide a compatible JDK, Android
SDK, build tools, platform tools, ADB, and required native build dependencies.
Exact package sets, versions, and SDK components are for the implementation
owner to verify against current Nixpkgs and upstream requirements.

Target workflow (commands to be verified by the implementation owner):

```sh
nix develop
./gradlew assembleDebug
./gradlew test
./gradlew lint
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Android Studio compatibility should also be maintained; no configuration
should hardcode machine-specific paths.

---

## Supported Android versions and architectures

**To be determined by the implementation owner.** The minimum and target SDK
levels and supported CPU architectures depend on the chosen `yt-dlp` Android
integration and FFmpeg native binaries; verify their requirements and document
the confirmed values here once a debug APK is produced.

---

## Security and privacy

Intended safeguards:

- Validate submitted URLs and reject unsupported schemes.
- Use the integration's argument API to prevent shell command injection.
- Sanitize filenames and prevent directory traversal.
- Avoid exposing sensitive URLs in logs.
- Request only necessary Android permissions.
- Keep download history and preferences on-device; no remote backend.
- Support only content the user has permission to download; no DRM
  circumvention.

---

## Testing plan

Meaningful tests are intended for: audio and video argument generation, shared
download options, URL validation, filename sanitization, archive duplicate
detection, separate audio/video histories, queue persistence, interrupted
download recovery, playlist continuation, retry behavior, existing-file
protection, and storage failures. Integration tests should use local fixtures
and openly licensed media. **No tests exist yet.**

---

## Known limitations

- **Current state:** no application, Nix flake, tests, or APK have been built
  in this repository yet; all functionality above is planned.
- **Anticipated constraints to confirm during implementation:** Android
  background execution limits and OEM restrictions may affect long-running or
  paused downloads; some videos cannot be remuxed to MP4 without re-encoding
  and must be reported explicitly; playlist and resume behavior depends on
  the chosen `yt-dlp` integration; protected/DRM content is out of scope.
- Screenshots, final build instructions, and a verified list of limitations
  will be added once the implementation exists.

---

## Screenshots

None yet. To be added once the minimal UI is running.

---

## Dependency updating

Once dependencies are introduced, record the update process here: check
upstream releases and documentation for the `yt-dlp` Android integration,
FFmpeg, Compose, Gradle, Android SDK/platform tools, and Nixpkgs; refresh
`flake.lock`; run `./gradlew test` and `./gradlew lint`; verify a debug APK on
a device; and update license notices when upstream licenses or bundled
binaries change.

---

## Third-party licenses

Aster itself is MIT licensed (see `LICENSE`). Third-party notices are **not yet
compiled** because no dependencies are vendored or declared. Before any
release, the implementation owner must verify the exact licenses and
distribution obligations of the selected `yt-dlp` Android integration, bundled
`yt-dlp` and FFmpeg binaries (which vary by build/configuration), and AndroidX
/ Compose / Kotlin libraries, and include the required notices here or in a
dedicated notices file.

---

## Implementation order

1. Inspect repository and development environment (verified: MIT `LICENSE`
   only, no code).
2. Research current upstream Android integrations for `yt-dlp` and FFmpeg;
   verify compatibility and licensing.
3. Establish the Nix flake and reproducible dependency shell.
4. Scaffold the Android application and implement the download engine with
   centralized configuration.
5. Implement storage, archives, queue persistence, and foreground service.
6. Implement the minimal UI and share target for a working end-to-end path.
7. Build, test, fix issues, and produce a working debug APK.
8. Expand to the full three-screen Material 3 UI and remaining features.
9. Record verified build/test results, supported versions/ABIs, screenshots,
   known limitations, and third-party license notices in this README.

---

## License

MIT — see [LICENSE](LICENSE). Copyright (c) 2026 vimlinuz.
