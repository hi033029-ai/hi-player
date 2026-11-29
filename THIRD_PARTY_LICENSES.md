# Open Source Software & Third-Party Licenses

Hi Player utilizes the following open-source libraries and components. We gratefully acknowledge the contributions of the open-source community.

---

### 1. Android Media3 / ExoPlayer
- **Provider**: Google LLC / The Android Open Source Project
- **License**: Apache License 2.0
- **URL**: https://github.com/androidx/media
- **Modules**: `media3-exoplayer`, `media3-ui`, `media3-session`, `media3-common`, `media3-extractor`, `media3-decoder-av1`
- **Purpose**: Low-latency hardware video playback, automatic Libgav1 software fallback for unsupported AV1 hardware decoders, HDR/subtitle rendering, and background playback service. The locally built AV1 module includes Apache-2.0-licensed `libgav1` and `cpu_features`.

---

### 2. Jetpack Compose & AndroidX Libraries
- **Provider**: Google LLC / The Android Open Source Project
- **License**: Apache License 2.0
- **URL**: https://developer.android.com/jetpack
- **Modules**:
  - `androidx.compose.ui`
  - `androidx.compose.material3`
  - `androidx.compose.material-icons-extended`
  - `androidx.lifecycle:lifecycle-runtime-compose`
  - `androidx.lifecycle:lifecycle-viewmodel-compose`
  - `androidx.activity:activity-compose`
  - `androidx.navigation:navigation-compose`
  - `androidx.core:core-ktx`
- **Purpose**: Declarative UI layout, reactive architecture, theme management, and system integration.

`androidx.security:security-crypto` (Apache License 2.0) is also used for Android Keystore-backed encryption of user-owned Jellyfin and WebDAV connection credentials on the device.

---

### 3. Room Database
- **Provider**: Google LLC / The Android Open Source Project
- **License**: Apache License 2.0
- **URL**: https://developer.android.com/training/data-storage/room
- **Modules**: `androidx.room:room-runtime`, `androidx.room:room-ktx`
- **Purpose**: High-speed local SQLite persistence for video watch history, bookmarks, equalizer presets, playlists, and file caches.

---

### 4. Kotlin & Kotlinx Coroutines
- **Provider**: JetBrains s.r.o. / Google LLC
- **License**: Apache License 2.0
- **URL**: https://github.com/Kotlin/kotlinx.coroutines
- **Modules**: `kotlinx-coroutines-android`, `kotlinx-coroutines-core`
- **Purpose**: Asynchronous programming, media scanning, directory indexing, and background task execution.

---

### 5. Coil (Coroutine Image Loader)
- **Provider**: Coil Contributors
- **License**: Apache License 2.0
- **URL**: https://github.com/coil-kt/coil
- **Modules**: `io.coil-kt:coil-compose`
- **Purpose**: High-performance image and video frame thumbnail caching and loading.

---

### 6. OkHttp
- **Provider**: Square, Inc.
- **License**: Apache License 2.0
- **URL**: https://github.com/square/okhttp
- **Direct module**: `com.squareup.okhttp3:okhttp`
- **Purpose**: HTTP networking.

---

### 8. Google Play Services & Credentials
- **Provider**: Google LLC
- **License**: Android Software Development Kit License / Apache 2.0
- **URL**: https://developers.google.com/android/guides/overview
- **Modules**: `androidx.credentials`, `com.google.android.libraries.identity.googleid`
- **Purpose**: Secure credential management and identity support.

---

### 9. Robolectric & JUnit (Testing Toolchain)
- **Provider**: Robolectric Team / JUnit Team
- **License**: MIT License (Robolectric) / Eclipse Public License 1.0 (JUnit)
- **URL**: https://github.com/robolectric/robolectric / https://junit.org/
- **Purpose**: Local JVM unit and integration testing without requiring an emulator.


### Additional directly used components and filter sources

- **SMBJ** (`com.hierynomus:smbj`): Apache License 2.0; https://github.com/hierynomus/smbj.
- **Reorderable** (`sh.calvin.reorderable:reorderable`): Apache License 2.0; https://github.com/Calvin-LL/Reorderable.
- **FFmpeg**: The app includes `media3-ffmpeg-decoder-debug.aar`, containing native FFmpeg JNI libraries. FFmpeg is generally LGPL 2.1 or later; optional components or build options may change the applicable license. See https://ffmpeg.org/legal.html and the [LGPL 2.1 text](licenses/FFmpeg-LGPL-2.1.txt). The exact source revision, configuration, accompanying notices, corresponding source and applicable relinking obligations must be verified for this binary before distribution. This notice alone is not a claim of compliance or a patent license.
- **EasyList / EasyPrivacy**: The browser can download filter data from these lists. The projects describe dual licensing under Creative Commons Attribution-ShareAlike and the GNU General Public License; see https://easylist.to/pages/licence.html. Determine the license and attribution requirements for the actual versions and any bundled or modified rules before distribution.
- **Peter Lowe's ad and tracking server list**: The browser can download filter data from https://pgl.yoyo.org/adservers/. Verify the terms and attribution requirements for the exact list used.

This inventory is not a complete transitive-dependency or service license report. Review the actual release dependency graph, native binaries, SDK terms, notices and content-provider rights before publication.

### EasyList ad-server domains

The Play release includes generic domain rules extracted from the EasyList authors’ [ad-server list](https://github.com/easylist/easylist/blob/c61deee23d7bc6b2203051b4080fe081529ffc7d/easylist/easylist_adservers.txt). Only unconditional domain rules are included. This snapshot is distributed under [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). Attribution and source revision are also included in the bundled asset.
