<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" alt="SocialDL Logo" width="120" />
  <h1>SocialDL</h1>
  <p>
    An open-source Android media downloader built with Kotlin, Jetpack Compose, and Material 3.
  </p>
  <p>
    <a href="https://github.com/SouravDutta2206/SocialDL/releases"><img src="https://img.shields.io/github/v/release/SouravDutta2206/SocialDL?style=flat-square" alt="Latest Release" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg?style=flat-square" alt="MIT License" /></a>
    <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+" />
  </p>
</div>

---

## About

**SocialDL** lets you extract and download videos, audio, and images from popular social media platforms directly on your Android device — with format selection, background downloads, and optional authenticated session support.

### Supported Platforms

- **YouTube** — Videos, audio streams, Shorts, and playlists
- **Instagram** — Reels, posts, carousels, and images
- **X (Twitter)** — Videos, GIFs, and images
- **Threads** — Videos, carousels, and images

### Key Features

- **Format & Quality Picker** — Inspect available streams and choose between **Video**, **Audio**, and **Image** formats before downloading.
- **Batch Downloads** — Queue multiple items from carousels or playlists in one go.
- **Background Download Queue** — Powered by Android WorkManager with live progress, cancellation, and persistent history (open, share, or delete saved files).
- **Cookie & Session Management** — Sign in inside the app or import/export Netscape `cookies.txt` files per platform to access age-restricted or login-gated media. Saved sessions are stored encrypted on-device.

---

## Installation & Usage

### 1. Download & Install

Grab the APK matching your device's CPU architecture from the [GitHub Releases](https://github.com/SouravDutta2206/SocialDL/releases) page:

| ABI           | Target Devices                                         |
| :------------ | :----------------------------------------------------- |
| `arm64-v8a`   | Most modern Android phones & tablets **(recommended)** |
| `armeabi-v7a` | Older 32-bit ARM devices                               |
| `x86_64`      | 64-bit x86 emulators & Chromebooks                     |
| `x86`         | 32-bit x86 emulators                                   |

### 2. Downloading Media

1. Copy a link from YouTube, Instagram, X, or Threads.
2. Open **SocialDL** and paste the URL into the search bar (or tap the paste button).
3. Select a media card to open the **Format Sheet**, pick your preferred **Video**, **Audio**, or **Image** format, and start the download. For multi-item posts or playlists, use the **Batch Download** option.
4. Open the **Downloads** screen to monitor active jobs, cancel downloads, or play/share/delete completed files.

### 3. Settings

Open **Settings** from the top bar to configure:

- **Folders** — Choose custom storage locations for Audio, Video, and Image files.
- **Downloads** — Configure Wi-Fi only mode, Force H.264 transcoding, concurrent fragment downloads, and concurrent job limits.
- **Cookies** — Add platform sessions via in-app sign-in or import/export a `cookies.txt` file.

---

## Native Packages Repository

SocialDL bundles prebuilt native **FFmpeg** (for muxing and transcoding) and **Node.js** (for JavaScript runtime tasks used during extraction). To keep this repository lightweight, those prebuilt binaries are built and published separately in:

- **[SocialDL-packages](https://github.com/SouravDutta2206/SocialDL-packages)**

Each `ffmpeg-v*` and `node-v*` release in `SocialDL-packages` provides per-ABI archives (`ffmpeg-<version>-<abi>-jniLibs.zip`, `node-<version>-<abi>-jniLibs.zip`).

### Installing Native Binaries for Local Builds

Local builds default to `arm64-v8a`. If you are building for another ABI (or refreshing binaries), download the matching archives from `SocialDL-packages`, verify their SHA-256 checksums, and extract the `.so` files into:

```text
core/ffmpeg/src/main/jniLibs/<abi>/   # libffmpeg.so, libffmpeg.zip.so
core/node/src/main/jniLibs/<abi>/     # libnode.so, libnode.zip.so
```

GitHub Actions release builds automatically fetch and verify the latest `ffmpeg-v*` and `node-v*` releases from `SocialDL-packages` for all four ABIs.

---

## Build from Source

### Prerequisites

- **JDK 17** (Temurin or equivalent)
- **Android SDK** (`compileSdk = 35`, `minSdk = 24`)
- **Python 3.11** (used by Chaquopy at build time to install pip dependencies)
- Native FFmpeg & Node `jniLibs` for your target ABI(s) (see [Native Packages Repository](https://github.com/SouravDutta2206/SocialDL-packages))

### Clone & Build Debug APK

```sh
git clone https://github.com/SouravDutta2206/SocialDL.git
cd SocialDL
./gradlew assembleDebug
```

### Chaquopy / Python Configuration

- **`:core:python`** is the sole owner of the `com.chaquo.python` plugin, Python source directory (`python/src/main/python`), and pip dependencies. Do not re-apply the Chaquopy plugin in other modules.
- **Pip dependencies** are pinned in [`python/requirements.txt`](python/requirements.txt) and read automatically by `:core:python`.
- **Build-time Python interpreter**: If Python 3.11 is not on your `PATH`, pass the path via a Gradle property or environment variable (do not commit machine-local paths):

```sh
./gradlew assembleDebug -Psocialdl.python.buildPython=/path/to/python3.11
# or
SOCIALDL_PYTHON=/path/to/python3.11 ./gradlew assembleDebug
```
---
## Running Tests

Tests are maintained in the companion **[SocialDL-tests](https://github.com/SouravDutta2206/SocialDL-tests)** repository to keep this repository clean. Clone it alongside `SocialDL` (e.g. `../SocialDL-tests`) and attach it on demand:

```sh
# Android unit tests (debug or release)
# Note: in PowerShell, quote "-Psocialdl.testsDir=..\SocialDL-tests"
./gradlew testDebugUnitTest -Psocialdl.testsDir=../SocialDL-tests
./gradlew testReleaseUnitTest -Psocialdl.testsDir=../SocialDL-tests

# Android Lint
./gradlew lintDebug

# Python bridge unit tests
SOCIALDL_PYTHON_SRC=python/src/main/python python -m unittest discover -s ../SocialDL-tests/python/tests -v
```

GitHub Actions automatically checks out `SocialDL-tests` and runs both suites before building release APKs.

---

## Thank You & Acknowledgements

SocialDL stands on the shoulders of many great open-source projects. A huge thank you to the maintainers and contributors of:

### Extraction & Native Runtimes

- **[yt-dlp](https://github.com/yt-dlp/yt-dlp)** & **[yt-dlp-ejs](https://github.com/yt-dlp/ejs)** — Video/audio extraction and JS challenge solving
- **[gallery-dl](https://github.com/mikf/gallery-dl)** — Image, gallery, and social media extraction
- **[Instaloader](https://github.com/instaloader/instaloader)** — Instagram media extraction
- **[Chaquopy](https://chaquo.com/chaquopy/)** — Running Python seamlessly inside Android
- **[FFmpeg](https://ffmpeg.org/)** — Media muxing, remuxing, and H.264 transcoding
- **[Node.js](https://nodejs.org/)** — JavaScript runtime bundled for extraction support

### Android, Kotlin & Jetpack

- **[Kotlin](https://kotlinlang.org/)**, **[Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines)**, **[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)**, & **[KSP](https://github.com/google/ksp)**
- **[Jetpack Compose](https://developer.android.com/compose)** & **[Material 3](https://m3.material.io/)** (Compose UI, Navigation Compose, Material Icons Extended, Google Fonts)
- **[AndroidX Jetpack](https://developer.android.com/jetpack)** — Core KTX, AppCompat, Activity Compose, Lifecycle, Room, DataStore, WorkManager, Security Crypto
- **[Dagger Hilt](https://dagger.dev/hilt/)** — Dependency injection for Android & WorkManager
- **[OkHttp](https://square.github.io/okhttp/)** — HTTP networking (and MockWebServer for tests)
- **[Coil](https://coil-kt.github.io/coil/)** — Image loading for Jetpack Compose

### Testing

- **[JUnit 4](https://junit.org/junit4/)**
- **[Robolectric](https://robolectric.org/)**
- **[AndroidX Test](https://developer.android.com/training/testing)**

---

## License

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.
