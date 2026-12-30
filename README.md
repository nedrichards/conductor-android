<img align="right" width="88" src="artwork/conductor.svg" alt="">

# Conductor for Android

Conductor is in development. [Build it locally](#build-and-test) or read the [changelog](CHANGELOG.md).

Conductor finds and queues music from Jellyfin on Google Cast speakers, groups and displays. The speaker plays directly from Jellyfin and owns its active queue. You can also explicitly choose **This phone**.

Use the **Search** tab to find songs, albums, artists and playlists together. In **Library**, use the search button to narrow the current list. In Artists and Albums, drag along the alphabet to jump through the catalogue. Scroll in either direction to see neighbouring titles.

## Connect to Jellyfin

Use an ordinary Jellyfin account with access to a music library. Enter a server address on your LAN, including a port and any Jellyfin base path. Android 17 asks for nearby-device access before Conductor can reach your server. Choose a music library or browse all accessible music libraries.

If the phone uses a VPN or a name your speakers cannot resolve, set a speaker-facing address for the same Jellyfin server. **Test connection** checks from the phone. Start a track on the speaker to verify its own connection. A private IP address usually makes the first test easier. No public port forwarding is required.

For HTTP, credentials and streams can be observed on the network. Casting requires consent to place the current Jellyfin token in the stream URL. The receiver and other controllers may have access to that URL. Use a trusted network and a standard account.

## Build and test

Install JDK 25, Android SDK platform 37.1, Build Tools 36.0.0 and platform-tools. Point `JAVA_HOME` to JDK 25 and set `ANDROID_HOME` or configure the SDK path in an ignored `local.properties`. The Gradle daemon, app toolchain and CI use JDK 25. The app pins Java source and target compatibility and the Kotlin JVM target to 17.

```bash
sdkmanager 'platforms;android-37.1' 'build-tools;36.0.0' 'platform-tools'
./gradlew --version
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:lintRelease
./gradlew :app:assembleRelease -Pconductor.debugSignRelease=false
./gradlew :app:connectedDebugAndroidTest
```

Run the last command with an Android device or emulator connected. GitHub Actions runs the instrumentation suite on an API 36 Google Play emulator. To check Cast on hardware, play a track on a speaker or display, try pause and resume, then reconnect and check that the receiver queue is preserved.

Add `--configuration-cache` to opt in for local builds, lint and connected tests. Gradle can reuse the cached configuration when you repeat the same command.

The optional read-only Jellyfin probe runs against an explicitly configured test account. [Jellyfin smoke probe](docs/JELLYFIN-SMOKE.md)

### Cast display name

The shared Media3 receiver can appear as **ExoPlayer**. To show **Conductor** when the receiver loads, [register a Styled Media Receiver](https://developers.google.com/cast/docs/registration) named Conductor with audio-only support. Set `conductor.castReceiverId` in the ignored `local.properties` to its eight-character application ID and rebuild. You can also pass `-Pconductor.castReceiverId=YOUR_ID` to Gradle.

Use the same ID on phones that need to share a session. Unpublished receivers require registered test devices. Leave the setting unset to keep using the shared receiver.

## Install for development

Debug builds install as **Conductor Dev** (`com.nedrichards.conductor.dev`) and use a `-dev` version suffix. Release builds install as **Conductor** (`com.nedrichards.conductor`). Each has its own app data.

For a locally installable release, pass `-Pconductor.debugSignRelease=true` or set `conductor.debugSignRelease=true` in the ignored `local.properties`. This signs the release variant with the same Android development key as the debug variant.

```bash
./gradlew :app:assembleDebug :app:assembleRelease -Pconductor.debugSignRelease=true
apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk
apksigner verify --verbose app/build/outputs/apk/release/app-release.apk
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/release/app-release.apk
```

Use `adb install -r` for an update with the same package ID and signing certificate. The original development build used the release package ID, so the test-signed release can update it when signed by the same key. A fresh checkout produces an unsigned release unless test signing is explicitly enabled. Keep the test keystore and any future distribution key outside the repository.

When Android Studio and the command-line SDK use different Android user directories, set `ANDROID_USER_HOME` to the directory containing the original `debug.keystore` when building a test update. Use `./gradlew :app:signingReport` to confirm which certificate signs each variant.

## Contributing

Read the [implementation decisions](docs/DECISIONS.md) and [contribution guide](CONTRIBUTING.md). Please [report security issues privately](SECURITY.md).

## Licence

Original Conductor code and artwork use GPLv3-only with a Section 7 exception for the specified Google Cast client libraries. APK sharing requires confirming Google’s redistribution terms and fulfilling the corresponding-source and Jellyfin SDK obligations. [GPLv3](COPYING) · [Cast linking exception](licenses/AdditionRef-Conductor-Cast-Exception.txt) · [Third-party notices](THIRD_PARTY_NOTICES.md)
