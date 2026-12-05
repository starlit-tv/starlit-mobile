# Starlit Mobile

Independent Android and iOS client for Starlit, based on
[Nuvio](https://github.com/NuvioMedia/NuvioMobile). Starlit is not an official
Nuvio release.

- [Mobile releases](https://github.com/starlit-tv/starlit-mobile/releases)
- [Android build and installation](docs/ANDROID.md)
- [iOS build and packaging](docs/IOS.md)
- [Episode skip detection](docs/SKIP-DETECTION.md)
- [Release notes](docs/RELEASE-NOTES.md)
- [Tracking provider configuration](docs/TRACKING-PROVIDERS.md)
- [Localization](docs/LOCALIZATION.md)
- [Episode release calendar](docs/EPISODE-CALENDAR.md)

## Install and update

Choose the APK for your device architecture from a published, verified Android
release (most current phones use arm64-v8a). Existing GitHub-distributed
Starlit 1.x installations use the same package ID, com.starlit.app. Install
the matching signed APK over the existing app to migrate to the independent
2.x release channel; do not uninstall or clear your data. The Full variant
checks this repository for subsequent updates. Store builds continue to use
their distribution channel. The original shared 1.x release feed remains
available; it is not automatically redirected to the mobile-only feed.

The iOS client uses the existing Xcode project and Apple distribution
mechanisms. An unsigned IPA must be signed before installation; the Android
in-app updater does not install iOS updates.

## Build from source

Android: JDK 21, Android SDK platform 37.0 and build-tools 36.0.0. From the
repository root, [prepare the pinned Starlit Engine AAR](docs/ANDROID.md#prepare-the-android-engine)
before building either distribution individually:

    ./gradlew :androidApp:assembleFullDebug :composeApp:testAndroidHostTest -Pnuvio.android.distribution=full
    ./gradlew :androidApp:assemblePlaystoreDebug :composeApp:testAndroidHostTest -Pnuvio.android.distribution=playstore

For iOS, use a supported macOS/Xcode environment and the steps in
[the iOS build guide](docs/IOS.md).

The Compose module contains the shared mobile source. Desktop, Android TV,
Samsung Tizen and LG webOS packaging are outside this repository.

## Maintainers

The Android and iOS version files are androidApp/Configuration/Version.properties
and iosApp/Configuration/Version.xcconfig. Keep their versions and build numbers
in sync. The Android release workflow validates the version and change notes,
builds all four APK architectures, signs with the existing Android release key,
verifies its certificate against the previously published APK, checks the
package identity and version, and publishes SHA-256 checksums.

Configure the existing protected signing and account-server release
credentials in the repository's Actions secrets. Never commit credentials
or generate a replacement key for an existing installation.

The initial source snapshot derives from [Starlit 2a031634](https://github.com/Beelzebub2/starlit/commit/2a031634d8ff351bb85d0c9a7c3282a0e8518ec3).
Earlier Git history remains available there. See [LICENSE](LICENSE).
