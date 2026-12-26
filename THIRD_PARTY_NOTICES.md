# Conductor notices

Conductor's original code and artwork are offered under GNU GPL version 3 only with the Conductor Cast linking exception. The licence and additional permission are included as `COPYING` and `AdditionRef-Conductor-Cast-Exception.txt` in the APK. Libraries retain their respective licences. This inventory covers the Android release runtime dependencies. [GPLv3](COPYING) · [Conductor Cast linking exception](licenses/AdditionRef-Conductor-Cast-Exception.txt)

## Google Cast and Google Play services

Google Cast support uses AndroidX Media3 Cast, which links the Google Play services client artifacts below. The client code is part of the APK. The full Play services implementation runs on the device, and Google provides the Default Media Receiver. The Google client POMs identify the Android SDK licence. Their AARs contain `classes.jar` and upstream `third_party_licenses.json` and `third_party_licenses.txt`. Google's third-party entries are retained in `licenses/Google-Play-services-third-party.txt` and copied into the APK assets. [Android SDK terms](https://developer.android.com/studio/terms.html) · [Google Play services](https://developers.google.com/android/guides/overview) · [Cast SDK terms](https://developers.google.com/cast/docs/terms) · [Google APIs terms](https://developers.google.com/terms)

| Google client component | Version |
| --- | --- |
| play-services-cast-framework | 22.3.1 |
| play-services-cast | 22.3.1 |
| play-services-base | 18.7.2 |
| play-services-basement | 18.9.0 |
| play-services-flags | 18.1.0 |
| play-services-tasks | 18.3.2 |

Cast brings Android Data Transport and Firebase encoders as transitive libraries. Conductor implements no analytics service. Google Play services and the Cast receiver may contact Google. [Google Play services overview](https://developers.google.com/android/guides/overview)

## Jellyfin Kotlin SDK

The SDK API, core, model and OkHttp transport at version 1.9.4 are copyright the Jellyfin contributors and licensed under GNU LGPL version 3. The SDK's upstream license text is retained in `licenses/LGPL-3.0.txt`, alongside the GPLv3 text in `COPYING`. Use the exact v1.9.4 source tag for this version. The APK combines SDK code and Conductor in DEX, so a recipient needs a way to rebuild and install a combined work with a modified SDK. [SDK v1.9.4 source and license](https://github.com/jellyfin/jellyfin-sdk-kotlin/tree/v1.9.4) · [LGPLv3 section 4](https://www.gnu.org/licenses/lgpl-3.0.html#section4)

## Other open-source components

The following projects use Apache 2.0 for their listed runtime libraries. The licence text is in `licenses/Apache-2.0.txt`. AndroidX DataStore also carries Protocol Buffers Java code under the BSD 3-Clause terms in `licenses/Protobuf-BSD-3-Clause.txt`. The Material icons used in the interface come from the Compose Material icon artifacts. Platform fonts come from Android. The launcher and notification artwork are original Conductor artwork.

| Project | Copyright and source |
| --- | --- |
| AndroidX, Compose, Media3, Material icon artifacts | Android Open Source Project and contributors. [AndroidX source](https://android.googlesource.com/platform/frameworks/support/) · [Media3 source](https://github.com/androidx/media) |
| Kotlin, Kotlin Coroutines, Serialization, AtomicFU, Compose Multiplatform and annotations | JetBrains and contributors. [Kotlin](https://github.com/JetBrains/kotlin) · [Coroutines](https://github.com/Kotlin/kotlinx.coroutines) · [Serialization](https://github.com/Kotlin/kotlinx.serialization) · [AtomicFU](https://github.com/Kotlin/kotlinx-atomicfu) · [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform-core) · [Annotations](https://github.com/JetBrains/java-annotations) |
| OkHttp and Okio | Square and contributors. [OkHttp source](https://github.com/square/okhttp) · [Okio source](https://github.com/square/okio) |
| Coil | Coil contributors. [Source](https://github.com/coil-kt/coil) |
| Kotlin Logging | Ohad Shai and contributors. [Source](https://github.com/oshai/kotlin-logging) |
| Guava 33.8.0-android and JSR-330 API | Google and contributors. [Guava](https://github.com/google/guava) · [JSR-330](https://github.com/javax-inject/javax-inject) |
| JSpecify | JSpecify contributors. [Source](https://github.com/jspecify/jspecify) |
| Accompanist | Google and contributors. [Source](https://github.com/google/accompanist) |
| Android Data Transport and Firebase encoders | Google and contributors. [Source](https://github.com/firebase/firebase-android-sdk) |

The SLF4J API and no-op provider at 2.0.20 are copyright QOS.ch under the MIT license. Their identical embedded notice is in `licenses/SLF4J-MIT.txt`. The no-op provider supplies the Jellyfin SDK's logging API without emitting messages. [SLF4J source](https://github.com/qos-ch/slf4j/tree/v_2.0.20)

## APK sharing status

The GPLv3 Section 7 exception applies to the original Conductor material covered by its notice. Google’s terms govern redistribution of the listed client components. APK sharing remains pending confirmation of those terms, including how the Default Media Receiver guidance applies to this sender. [Licensing requirements](docs/LICENSING.md) · [Cast exception](licenses/AdditionRef-Conductor-Cast-Exception.txt) · [Google registration guide](https://developers.google.com/cast/docs/registration)

When sharing a cleared APK, supply corresponding source for that exact build, including applicable dependency sources, build files, wrapper, notices, and build and install directions. For the LGPL SDK, provide the exact library source and a documented way to rebuild the app with a modified library at that dependency coordinate. Verify independently signed rebuilds can be installed, review whether installation information is required, and keep the owner's key private. A separately signed APK requires a separate application ID for co-installation, or removal of the existing install before installing under the same ID. Preserve exact version and hash with the matching source and APK. [GNU GPLv3 section 6](https://www.gnu.org/licenses/gpl-3.0.html#section6) · [GNU LGPLv3 section 4](https://www.gnu.org/licenses/lgpl-3.0.html#section4)

## Resolved release runtime inventory

Run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to reproduce the dependency graph. Entries marked AAR or JAR below contributed selected runtime payloads. Other entries are platform/BOM or multiplatform metadata coordinates. Android Gradle packaging determines which files and classes from those archives reach each APK.

| Group | Module and resolved version |
| --- | --- |
| `androidx.activity` | `activity-compose:1.13.0` (aar), `activity-ktx:1.13.0` (aar), `activity:1.13.0` (aar) |
| `androidx.annotation` | `annotation-experimental:1.4.1` (aar), `annotation-jvm:1.10.0` (jar), `annotation:1.10.0` |
| `androidx.appcompat` | `appcompat-resources:1.7.1` (aar), `appcompat:1.7.1` (aar) |
| `androidx.arch.core` | `core-common:2.2.0` (jar), `core-runtime:2.2.0` (aar) |
| `androidx.autofill` | `autofill:1.0.0` (aar) |
| `androidx.collection` | `collection-jvm:1.6.0` (jar), `collection-ktx:1.6.0` (jar), `collection:1.6.0` |
| `androidx.compose` | `compose-bom:2026.11.01` |
| `androidx.compose.animation` | `animation-android:1.13.0` (aar), `animation-core-android:1.13.0` (aar), `animation-core:1.13.0`, `animation:1.13.0` |
| `androidx.compose.foundation` | `foundation-android:1.13.0` (aar), `foundation-layout-android:1.13.0` (aar), `foundation-layout:1.13.0`, `foundation:1.13.0` |
| `androidx.compose.material` | `material-icons-core-android:1.7.8` (aar), `material-icons-core:1.7.8`, `material-icons-extended-android:1.7.8` (aar), `material-icons-extended:1.7.8`, `material-ripple-android:1.13.0` (aar), `material-ripple:1.13.0` |
| `androidx.compose.material3` | `material3-android:1.5.0` (aar), `material3-ripple-android:1.5.0` (aar), `material3-ripple:1.5.0`, `material3:1.5.0` |
| `androidx.compose.runtime` | `runtime-android:1.13.0` (aar), `runtime-annotation-android:1.13.0` (aar), `runtime-annotation:1.13.0`, `runtime-retain-android:1.13.0` (aar), `runtime-retain:1.13.0`, `runtime-saveable-android:1.13.0` (aar), `runtime-saveable:1.13.0`, `runtime:1.13.0` |
| `androidx.compose.ui` | `ui-android:1.13.0` (aar), `ui-geometry-android:1.13.0` (aar), `ui-geometry:1.13.0`, `ui-graphics-android:1.13.0` (aar), `ui-graphics:1.13.0`, `ui-text-android:1.13.0` (aar), `ui-text:1.13.0`, `ui-tooling-preview-android:1.13.0` (aar), `ui-tooling-preview:1.13.0`, `ui-unit-android:1.13.0` (aar), `ui-unit:1.13.0`, `ui-util-android:1.13.0` (aar), `ui-util:1.13.0`, `ui:1.13.0` |
| `androidx.concurrent` | `concurrent-futures:1.2.0` (jar) |
| `androidx.core` | `core-ktx:1.19.0` (aar), `core-viewtree:1.0.0` (aar), `core:1.19.0` (aar) |
| `androidx.cursoradapter` | `cursoradapter:1.0.0` (aar) |
| `androidx.customview` | `customview-poolingcontainer:1.0.0` (aar), `customview:1.0.0` (aar) |
| `androidx.datastore` | `datastore-android:1.3.0` (aar), `datastore-core-android:1.3.0` (aar), `datastore-core-okio-jvm:1.3.0` (jar), `datastore-core-okio:1.3.0`, `datastore-core:1.3.0`, `datastore-preferences-android:1.3.0` (aar), `datastore-preferences-core-android:1.3.0` (aar), `datastore-preferences-core:1.3.0`, `datastore-preferences-external-protobuf:1.3.0` (jar), `datastore-preferences-proto:1.3.0` (jar), `datastore-preferences:1.3.0`, `datastore:1.3.0` |
| `androidx.documentfile` | `documentfile:1.0.0` (aar) |
| `androidx.drawerlayout` | `drawerlayout:1.0.0` (aar) |
| `androidx.emoji2` | `emoji2-views-helper:1.7.0` (aar), `emoji2:1.7.0` (aar) |
| `androidx.exifinterface` | `exifinterface:1.4.2` (aar) |
| `androidx.fragment` | `fragment-ktx:1.9.1` (aar), `fragment:1.9.1` (aar) |
| `androidx.graphics` | `graphics-path:1.1.0` (aar), `graphics-shapes-android:1.0.1` (aar), `graphics-shapes:1.0.1` |
| `androidx.interpolator` | `interpolator:1.0.0` (aar) |
| `androidx.legacy` | `legacy-support-core-utils:1.0.0` (aar) |
| `androidx.lifecycle` | `lifecycle-common-java8:2.11.0` (jar), `lifecycle-common-jvm:2.11.0` (jar), `lifecycle-common:2.11.0`, `lifecycle-livedata-core-ktx:2.11.0` (aar), `lifecycle-livedata-core:2.11.0` (aar), `lifecycle-livedata:2.11.0` (aar), `lifecycle-process:2.11.0` (aar), `lifecycle-runtime-android:2.11.0` (aar), `lifecycle-runtime-compose-android:2.11.0` (aar), `lifecycle-runtime-compose:2.11.0`, `lifecycle-runtime-ktx-android:2.11.0` (aar), `lifecycle-runtime-ktx:2.11.0`, `lifecycle-runtime:2.11.0`, `lifecycle-service:2.11.0` (aar), `lifecycle-viewmodel-android:2.11.0` (aar), `lifecycle-viewmodel-compose-android:2.11.0` (aar), `lifecycle-viewmodel-compose:2.11.0`, `lifecycle-viewmodel-ktx:2.11.0` (aar), `lifecycle-viewmodel-savedstate-android:2.11.0` (aar), `lifecycle-viewmodel-savedstate:2.11.0`, `lifecycle-viewmodel:2.11.0` (aar) |
| `androidx.loader` | `loader:1.0.0` (aar) |
| `androidx.localbroadcastmanager` | `localbroadcastmanager:1.0.0` (aar) |
| `androidx.media` | `media:1.7.0` (aar) |
| `androidx.media3` | `media3-cast:1.11.1` (aar), `media3-common:1.11.1` (aar), `media3-container:1.11.1` (aar), `media3-database:1.11.1` (aar), `media3-datasource-okhttp:1.11.1` (aar), `media3-datasource:1.11.1` (aar), `media3-decoder:1.11.1` (aar), `media3-exoplayer:1.11.1` (aar), `media3-extractor:1.11.1` (aar), `media3-session:1.11.1` (aar) |
| `androidx.mediarouter` | `mediarouter:1.8.1` (aar) |
| `androidx.navigation` | `navigation-common-android:2.10.2` (aar), `navigation-common:2.10.2`, `navigation-compose-android:2.10.2` (aar), `navigation-compose:2.10.2`, `navigation-runtime-android:2.10.2` (aar), `navigation-runtime:2.10.2` |
| `androidx.navigationevent` | `navigationevent-android:1.1.2` (aar), `navigationevent-compose-android:1.1.2` (aar), `navigationevent-compose:1.1.2`, `navigationevent:1.1.2` |
| `androidx.palette` | `palette:1.0.0` (aar) |
| `androidx.print` | `print:1.0.0` (aar) |
| `androidx.profileinstaller` | `profileinstaller:1.4.1` (aar) |
| `androidx.recyclerview` | `recyclerview:1.1.0` (aar) |
| `androidx.resourceinspection` | `resourceinspection-annotation:1.0.1` (jar) |
| `androidx.savedstate` | `savedstate-android:1.5.0` (aar), `savedstate-compose-android:1.5.0` (aar), `savedstate-compose:1.5.0`, `savedstate-ktx:1.5.0` (aar), `savedstate:1.5.0` |
| `androidx.startup` | `startup-runtime:1.2.0` (aar) |
| `androidx.tracing` | `tracing-android:2.0.1` (aar), `tracing:2.0.1` |
| `androidx.vectordrawable` | `vectordrawable-animated:1.1.0` (aar), `vectordrawable:1.1.0` (aar) |
| `androidx.versionedparcelable` | `versionedparcelable:1.1.1` (aar) |
| `androidx.viewpager` | `viewpager:1.0.0` (aar) |
| `androidx.window` | `window-core-android:1.5.0` (aar), `window-core:1.5.0`, `window:1.5.0` (aar) |
| `com.google.accompanist` | `accompanist-drawablepainter:0.37.3` (aar) |
| `com.google.android.datatransport` | `transport-api:3.0.0` (aar), `transport-backend-cct:3.1.3` (aar), `transport-runtime:3.1.3` (aar) |
| `com.google.android.gms` | `play-services-base:18.7.2` (aar), `play-services-basement:18.9.0` (aar), `play-services-cast-framework:22.3.1` (aar), `play-services-cast:22.3.1` (aar), `play-services-flags:18.1.0` (aar), `play-services-tasks:18.3.2` (aar) |
| `com.google.firebase` | `firebase-encoders-json:18.0.0` (aar), `firebase-encoders-proto:16.0.0` (jar), `firebase-encoders:17.0.0` (jar) |
| `com.google.guava` | `failureaccess:1.0.2` (jar), `guava:33.3.1-android` (jar), `listenablefuture:9999.0-empty-to-avoid-conflict-with-guava` (jar) |
| `com.squareup.okhttp3` | `okhttp-android:5.5.1` (aar), `okhttp:5.5.1` |
| `com.squareup.okio` | `okio-jvm:3.18.1` (jar), `okio:3.18.1` |
| `io.coil-kt.coil3` | `coil-android:3.6.3` (aar), `coil-compose-android:3.6.3` (aar), `coil-compose-core-android:3.6.3` (aar), `coil-compose-core:3.6.3`, `coil-compose:3.6.3`, `coil-core-android:3.6.3` (aar), `coil-core:3.6.3`, `coil-network-core-android:3.6.3` (aar), `coil-network-core:3.6.3`, `coil-network-okhttp-android:3.6.3` (aar), `coil-network-okhttp:3.6.3`, `coil:3.6.3` |
| `io.github.oshai` | `kotlin-logging-android:8.0.4` (aar), `kotlin-logging:8.0.4` |
| `javax.inject` | `javax.inject:1` (jar) |
| `org.jellyfin.sdk` | `jellyfin-api-jvm:1.9.4` (jar), `jellyfin-api-okhttp-jvm:1.9.4` (jar), `jellyfin-api-okhttp:1.9.4`, `jellyfin-api:1.9.4`, `jellyfin-core-android:1.9.4` (aar), `jellyfin-core:1.9.4`, `jellyfin-model-jvm:1.9.4` (jar), `jellyfin-model:1.9.4` |
| `org.jetbrains` | `annotations:23.0.0` (jar) |
| `org.jetbrains.androidx.lifecycle` | `lifecycle-common:2.9.6`, `lifecycle-runtime-compose:2.9.6`, `lifecycle-runtime:2.9.6` |
| `org.jetbrains.androidx.savedstate` | `savedstate-compose:1.3.6`, `savedstate:1.3.6` |
| `org.jetbrains.compose.animation` | `animation-android:1.12.0` (aar), `animation-core-android:1.12.0` (aar), `animation-core:1.12.0`, `animation:1.12.0` |
| `org.jetbrains.compose.foundation` | `foundation-android:1.12.0` (aar), `foundation-layout-android:1.12.0` (aar), `foundation-layout:1.12.0`, `foundation:1.12.0` |
| `org.jetbrains.compose.runtime` | `runtime-android:1.12.0` (aar), `runtime-saveable-android:1.12.0` (aar), `runtime-saveable:1.12.0`, `runtime:1.12.0` |
| `org.jetbrains.compose.ui` | `ui-android:1.12.0` (aar), `ui-geometry-android:1.12.0` (aar), `ui-geometry:1.12.0`, `ui-graphics-android:1.12.0` (aar), `ui-graphics:1.12.0`, `ui-text-android:1.12.0` (aar), `ui-text:1.12.0`, `ui-unit-android:1.12.0` (aar), `ui-unit:1.12.0`, `ui-util-android:1.12.0` (aar), `ui-util:1.12.0`, `ui:1.12.0` |
| `org.jetbrains.kotlin` | `kotlin-stdlib-common:2.4.21`, `kotlin-stdlib:2.4.21` (jar) |
| `org.jetbrains.kotlinx` | `atomicfu-jvm:0.28.0` (jar), `atomicfu:0.28.0`, `kotlinx-coroutines-android:1.11.0` (jar), `kotlinx-coroutines-bom:1.11.0`, `kotlinx-coroutines-core-jvm:1.11.0` (jar), `kotlinx-coroutines-core:1.11.0`, `kotlinx-serialization-bom:1.11.0`, `kotlinx-serialization-core-jvm:1.11.0` (jar), `kotlinx-serialization-core:1.11.0`, `kotlinx-serialization-json-jvm:1.11.0` (jar), `kotlinx-serialization-json:1.11.0` |
| `org.jspecify` | `jspecify:1.0.0` (jar) |
| `org.slf4j` | `slf4j-api:2.0.20` (jar), `slf4j-nop:2.0.20` (jar) |
