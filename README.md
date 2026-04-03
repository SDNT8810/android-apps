# Sensor Dashboard

This repository now contains two native apps that follow the same minimal, single-screen sensor dashboard concept:

- Android app under `app/`
- iOS app under `ios/`

Both implementations aim to show:

- Roll / pitch / yaw over time
- Accelerometer X / Y / Z over time
- Gyroscope X / Y / Z over time
- Magnetometer X / Y / Z over time
- Latitude / longitude
- Pressure and barometer-derived altitude

## Repository structure

- `app/`: existing Android app and Gradle build
- `ios/SensorDashboardiOS/`: SwiftUI source, `Info.plist`, and assets
- `ios/SensorDashboardiOS.xcodeproj/`: Xcode project and shared scheme
- `.github/workflows/android-sensor-dashboard.yml`: existing Android CI/release flow
- `.github/workflows/ios-build.yml`: macOS build-only workflow for iOS
- `.github/workflows/ios-testflight.yml`: manual TestFlight-oriented workflow using secrets and repository variables

## iOS app structure

The new iOS app is intentionally small:

- `SensorDashboardiOSApp.swift`: app entry point
- `ContentView.swift`: single SwiftUI dashboard screen
- `DashboardViewModel.swift`: sensor/location orchestration and UI state

The iOS implementation uses Apple platform frameworks only:

- `CoreMotion`
  - device motion for roll / pitch / yaw
  - accelerometer for raw acceleration, converted from g to m/s²
  - gyroscope for rad/s rotation rate
  - magnetometer for µT magnetic field data
- `CoreLocation`
  - live latitude / longitude with when-in-use permission
- `CMAltimeter`
  - pressure from the barometer
  - altitude derived from pressure using a standard atmosphere formula, similar in spirit to the Android implementation
- `Charts`
  - Apple’s native Charts framework on iOS 16+, so there is no third-party package manager dependency

Sensors and permissions are handled conservatively:

- missing hardware leaves the relevant chart empty and shows a status message
- denied location permission leaves latitude / longitude blank and exposes a Settings shortcut
- unavailable barometer/altimeter leaves pressure and altitude unavailable instead of crashing or blocking the screen

## Building the iOS app on macOS

Open `ios/SensorDashboardiOS.xcodeproj` in Xcode 15+ or use:

```bash
xcodebuild \
  -project ios/SensorDashboardiOS.xcodeproj \
  -scheme SensorDashboardiOS \
  -configuration Debug \
  -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO \
  build
```

The current project targets iOS 16+.

## What could not be fully validated on this Linux VPS

This environment cannot run Xcode, `xcodebuild`, iOS simulators, or on-device sensor tests. That means the following still require validation on a macOS machine or in GitHub Actions:

- the hand-authored Xcode project file and scheme
- SwiftUI layout and Charts rendering in a real iOS runtime
- CoreMotion / CoreLocation / CMAltimeter behavior on actual Apple hardware
- code signing, archiving, exporting an IPA, and App Store Connect upload
- final bundle identifier, provisioning, and release metadata

Because of that, the first required follow-up step is to run the new iOS build workflow or open the project in Xcode on macOS and fix any project-file or signing issues that only Xcode can surface.

## GitHub Actions

Android CI remains intact and unchanged in behavior:

- rolling latest debug APK on push/manual trigger
- release APK attachment when you publish a GitHub Release
- uploaded Android APK artifacts for CI runs

New iOS workflows:

- `ios-build.yml`
  - runs on `macos-14`
  - builds the SwiftUI app for the iOS Simulator
  - disables code signing so it can act as a pure compile check
- `ios-testflight.yml`
  - manual `workflow_dispatch` only
  - imports a distribution certificate and provisioning profile
  - archives the app, exports an IPA, uploads the IPA artifact, and then uploads to TestFlight

## What is required to ship to TestFlight

Before the iOS app can actually ship through TestFlight, you still need:

- an Apple Developer Program account with App Store Connect access
- a real Apple Team ID
- a production bundle identifier that belongs to your Apple account
- an App Store Connect app record for that bundle identifier
- an Apple Distribution certificate exported as `.p12`
- an App Store provisioning profile matching the bundle identifier
- a real app icon set and any required store metadata
- at least one macOS validation pass with Xcode or GitHub Actions

The project currently uses the placeholder bundle identifier `com.sdnt.sensordashboard.ios`. Replace that before a real release.

## GitHub repository variables and secrets for iOS release

Repository variables expected by `.github/workflows/ios-testflight.yml`:

- `APPLE_TEAM_ID`
- `IOS_BUNDLE_IDENTIFIER`
- `IOS_PROVISIONING_PROFILE_SPECIFIER`

Repository secrets expected by `.github/workflows/ios-testflight.yml`:

- `IOS_BUILD_CERTIFICATE_BASE64`
  - base64-encoded `.p12` Apple Distribution certificate
- `IOS_P12_PASSWORD`
  - password for the `.p12`
- `IOS_MOBILEPROVISION_BASE64`
  - base64-encoded App Store provisioning profile
- `APP_STORE_CONNECT_API_KEY_ID`
- `APP_STORE_CONNECT_API_ISSUER_ID`
- `APP_STORE_CONNECT_API_PRIVATE_KEY`
  - contents of the App Store Connect API `.p8` key

## Android notes

The Android app remains under `app/` and still uses runtime location permission plus `SensorManager.getAltitude(...)` for barometer-derived altitude. No Android source files or workflows were removed.
