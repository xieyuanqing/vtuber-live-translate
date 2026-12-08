<div align="center">

# LiveTranslate

**Real-time translation for Android**
Microphone interpretation · In-app audio capture · System overlay subtitles

[![Android Debug Build](https://github.com/xieyuanqing/vtuber-live-translate/actions/workflows/android-debug.yml/badge.svg?branch=main)](https://github.com/xieyuanqing/vtuber-live-translate/actions/workflows/android-debug.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)
![Version](https://img.shields.io/badge/version-2.8.1-0058BC)

[简体中文](README.zh-CN.md) · [Download APK](https://github.com/xieyuanqing/vtuber-live-translate/releases/latest) · [Docs](docs/README.md)

</div>

---

Translate live speech from the microphone, or capture the audio a video or stream is playing on your phone, and read the result inside the app or in a system overlay.

The goal is **low-latency comprehension support**, not broadcast-quality subtitling. It runs fully local by default: bring your own API key, no backend, no account, no subscription.

> Builds are distributed as GitHub Releases (debug-signed), not through app stores. In-app update checking is included.

## Screens

| Live | Video | Subtitles & Overlay | Settings |
|:---:|:---:|:---:|:---:|
| <img src="docs/images/en-live.png" width="200" alt="Live interpretation"> | <img src="docs/images/en-video.png" width="200" alt="Video capture"> | <img src="docs/images/en-subtitle.png" width="200" alt="Subtitle and overlay settings"> | <img src="docs/images/en-settings.png" width="200" alt="Settings"> |

## Features

| | |
|---|---|
| **Live interpretation** | Meetings, lectures, interviews, travel conversations |
| **Video subtitles** | Captures in-app playback audio via MediaProjection + AudioPlaybackCapture |
| **Mode isolation** | Live and Video keep separate language directions, scenes and session context |
| **Unified scene library** | A scene is a name + a prompt, and it is the only long-lived configuration; create, edit, use, set as default or restore templates per mode |
| **Background analysis AI** | Optional. YouTube / Bilibili / Twitch use dedicated metadata endpoints; other public pages go through Jina Reader. Results land in a preview first and are only applied once you confirm |
| **Real-time subtitles** | In-app subtitle stream plus a draggable, pausable overlay that can collapse to the screen edge |
| **Structured history** | Sessions store language, scene, duration, source and translation, with search, filtering and Markdown copy |
| **Local secure storage** | API keys are encrypted with the Android Keystore; history stays in the app's private directory |
| **Bilingual UI** | Follow system / Simplified Chinese / English; untouched built-in scenes localise along with the interface |

### Configuration boundaries

UI language, translation direction and scenes are three independent things, and tests lock that boundary:

- The **scene library** is the only long-lived configuration: reusable scene names and prompts. Untouched built-in scenes localise their name and description with the interface; **anything you edited is kept verbatim in every language**.
- The UI language affects the prompt sent to the model in **exactly one place**: the body of a built-in scene description. Translation direction, input mode, scene name and the prompt preamble are always fixed Chinese and never follow the interface language.
- **Language direction** belongs to no scene entry. It is stored per mode and adjustable at any time; switching scenes never changes it.
- **Session context** lives only on the Live or Video home screen and is never written into the scene library.
- Starting a session **freezes** the full prompt and scene name. Permission callbacks, reconnects and the foreground service never re-read configuration you are still editing.

## How it works

```text
Microphone AudioRecord ───────────┐
                                  ├─→ PCM16 / 16 kHz / mono / 100 ms
App audio AudioPlaybackCapture ───┘
                                      ↓
                         Gemini / Qwen Live Translate
                                      ↓
                              SubtitleStabilizer
                         ┌────────────┼────────────┐
                         ↓            ↓            ↓
                   In-app stream   Overlay    Structured history
```

The real-time pipeline runs inside the `CaptureService` foreground service:

- `PcmProcessor` — resampling and chunking
- `GeminiLiveClient` / `QwenLiveClient` — WebSocket, audio queue, proactive rotation and reconnection
- `SubtitleStabilizer` — streaming segmentation, deduplication and confirmed lines
- `StatusBus` — read-only session state snapshot for the UI
- `SubtitleOverlay` / `TranscriptLogger` — overlay rendering and local history

Background analysis AI is a separate path and never touches the real-time audio connection.


### Gemini 4 Live first & Qwen 3.8 option (2.8.0)

New installations default to **Gemini 4 Live** (`models/gemini-4-live-translate` with `responseModalities: ["AUDIO"]`, reading streaming `outputTranscription` and ignoring generated audio), while **Qwen 3.8 LiveTranslate** (`qwen3.8-livetranslate-flash-realtime`) is available as the second option. Existing service selections are preserved. Choose **Settings → Speech Translation Service** to switch services, configure credentials/endpoints, and test the handshake. Gemini and Qwen keep independent Android Keystore-encrypted credentials, and both Live and Video modes share the selected service.

Gemini uses your home source/target languages, scene prompt, and session background. Qwen detects the source language automatically, uses your selected target (Simplified Chinese maps to `zh`; Traditional Chinese is rejected before capture starts), and only sends explicit `source = translation` pairs (up to 12) in `corpus.phrases` — free-form scene prompts, session background and the Gemini echo option are not sent to Qwen. Qwen rotates every 120 seconds with a finish event and up to 3 seconds tail wait; reconnections retain a bounded audio queue.

The OpenCode Zen free analysis integration, fixed endpoint, model catalog and dedicated headers have been removed. Background analysis keeps Gemini and Custom. An old selection of the removed service opens the Gemini configuration; check your own credentials before requesting analysis.

Session material accepts explicit `source = translation` pairs, up to 12. AI analysis previews background and pairs before confirmation; applying appends to the session input without overwriting handwritten material. Qwen receives only these pairs, not scene prompts or free-form background. There is no persistent glossary. Switching services preserves language drafts.

`LiveTranslationClient` and the provider registry separate protocol handling from capture, permissions, subtitles and history. Future Microsoft or Doubao integrations can add a client and registry entry. [Integration guide (Chinese)](docs/09-streaming-providers.md).

Current version: **2.8.1 / 42**. A connection test only verifies the handshake; real audio, quality and long phone sessions still require live testing with your own account.

## Getting started

### Install

Grab the APK from [Releases](https://github.com/xieyuanqing/vtuber-live-translate/releases/latest), or build it yourself:

```bash
git clone https://github.com/xieyuanqing/vtuber-live-translate.git
cd vtuber-live-translate/android
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requires JDK 17 and Android SDK 35. The `android/app/debug.keystore` in this repository is a fixed public debug key so local and CI artifacts can replace each other on install — it is **not** a release signing key.

### First run

1. Open **Settings → Speech Translation Service**, select **Gemini 4** (default) or **Qwen 3.8**, enter your API key (comma-separated keys for Gemini) and endpoint if needed, then test the connection.
2. Pick source language, target language and a scene on the Live or Video home screen. Edit prompts in the scene library when needed.
3. Grant microphone permission for Live; Video additionally needs overlay permission and a MediaProjection prompt on every start.
4. Once a session starts the page switches to a subtitle-focused running state, and returns to configuration when you stop.

Background analysis AI is configured separately under **Settings → Background Analysis AI** and does not share the real-time connection state.

## Requirements

- Android 10 (API 29) or newer
- Network access to the selected Gemini or Qwen translation endpoint
- At least one valid API key

Video subtitles have two additional system constraints:

- The target app must allow AudioPlaybackCapture. DRM playback, calls and apps that explicitly opt out cannot be captured.
- Video mode needs the system overlay permission plus a MediaProjection confirmation each time capture starts.

## Data and privacy

- API keys are encrypted with Android Keystore AES-GCM before being stored in local SharedPreferences.
- Session history is stored as structured JSON in the app-private `history_v2` directory and is never copied to public Downloads automatically.
- Audio is sent to your configured endpoint only while a translation session is running.
- Session context enters the current session prompt; history keeps only a truncated summary of it.
- When analysing an unknown platform page, the full target URL (including query parameters) is sent to the third-party Jina Reader. Known YouTube, Bilibili and Twitch links never use that service. Generic fetching rejects single-label/intranet hosts, local/private/reserved addresses, URLs carrying credentials and non-standard ports, and checks every resolved A/AAAA record before sending.
- No account system, ad SDK or analytics SDK.

When you point the app at a custom base URL or a third-party analysis service, data handling is governed by that provider — evaluate it yourself.

<details>
<summary><b>Permissions</b></summary>

| Permission | Purpose |
|---|---|
| `INTERNET` | Reaching the translation and analysis endpoints |
| `RECORD_AUDIO` | Microphone interpretation and AudioPlaybackCapture |
| `SYSTEM_ALERT_WINDOW` | Overlay subtitles; required for video mode |
| `FOREGROUND_SERVICE_*` | Keeping the audio pipeline alive during a session |
| `POST_NOTIFICATIONS` | Foreground service notification on Android 13+; denying it does not block the pipeline |
| `WAKE_LOCK` | Reduces the chance of long sessions being interrupted by sleep |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional entry point for background survival settings |

</details>

<details>
<summary><b>Tech stack and project layout</b></summary>

- Kotlin 2.0.21 · Android XML Views + Material 3
- Gradle 8.9 / AGP 8.7.3 · Java 17
- OkHttp WebSocket · JUnit 4 + Robolectric
- minSdk 29 / compileSdk 35 / targetSdk 35

```text
.
├── android/                         # Android Studio / Gradle project
│   └── app/src/
│       ├── main/java/.../           # Kotlin sources
│       ├── main/res/                # Layouts, themes and drawables
│       └── test/java/.../           # JVM / Robolectric regression tests
├── docs/                            # Roadmap, tech notes, dev log, screenshots
├── .github/workflows/               # Unit tests, lint and debug build
├── CLAUDE.md                        # Brief for AI-assisted development
└── README.md
```

</details>

## Documentation

Full index in [docs/README.md](docs/README.md). Most of it is written in Chinese. Frequently used entries:

- [Roadmap](docs/01-roadmap.md) · [Tech notes](docs/02-tech-notes.md) · [Android primer](docs/03-android-primer.md)
- [Dev log](docs/04-dev-log.md) — the reason and the real verification result behind every change
- [UI declutter plan](docs/08-ui-declutter-plan.md)

## Continuous integration

[`.github/workflows/android-debug.yml`](.github/workflows/android-debug.yml) **does not run on push or pull requests**; local verification is the source of truth. Trigger it manually (`workflow_dispatch`) when you need a remote APK artifact or an independent check. It validates the Gradle wrapper, sets up JDK 17 and the Android SDK, runs `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`, and uploads the debug APK.

## Current status

Current version **v2.8.1 (versionCode 42)**.

This release fixes the Gemini 4 Live modality regression on top of v2.8.0:

- **v2.8.1 hotfix — Gemini 4 Live modality fix** — restored `responseModalities` from `["TEXT"]` to `["AUDIO"]` after live testing confirmed `models/gemini-4-live-translate` closes `TEXT` sessions with code `1007` (audio chunks remain ignored; subtitles come from streaming `outputTranscription`).
- **Gemini 4 Live (AUDIO modality) as default, Qwen 3.8 secondary** — upgraded from the removed `gemini-3.5-live-translate-preview` to `models/gemini-4-live-translate` (`responseModalities: ["AUDIO"]`), added `LiveTranslationProvider` / `LiveTranslationClient` abstraction, removed OpenCode Zen, and supported per-session `source = translation` pairs for Qwen.
- **Settings & Home UI cleanup** — reorganized Settings into **Translation** and **App & System**, unified Speech Translation Service and Background Analysis AI field ordering/spacing/button hierarchy, fixed stretched chevron icons and wrapping action links, styled Qwen capability notices cleanly without mis-tapping into the scene library, and deduplicated end-of-sentence repeats in both the in-app stream and overlay.
- **Reliability, history & update hardening** — converted the History list to `RecyclerView`, fixed deletion of interrupted sessions killed by the OS (with orphan `endedAt` repair on launch), added 4h WakeLock auto-renewal for long sessions, protected Keystore credentials against empty-key misdetection or unreadable overwrite, and enforced APK SHA-256 verification before in-app update installation.

See the [dev log](docs/04-dev-log.md) for the full change and verification record.

## Known limitations

- Gemini Live Translate uses a preview model; names, regions and quotas can change upstream.
- Real-time output is meant for quick comprehension, not complete, verbatim or publishable subtitles.
- Vendor background policies, overlay policies and the target app's capture policy all affect the experience.
- Builds are debug-signed. Update checking is supported; silent installs, account sync and cross-device history sync are not.
- Not fully tested for accessibility, tablets, landscape or every vendor ROM.

## Contributing

This is a personal project, but reproducible issues and concrete suggestions are welcome. When submitting changes:

- write comments, docs and commit messages in Chinese;
- keep Live and Video configuration strictly isolated;
- never write session context into the scene library;
- update [`docs/04-dev-log.md`](docs/04-dev-log.md);
- pass unit tests, lint and the debug APK build at minimum.

More constraints in [CLAUDE.md](CLAUDE.md).

## License

[MIT](LICENSE) © 2026 xieyuanqing
