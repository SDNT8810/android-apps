# Bale Notifier

Android app for:

- logging into Bale inside an embedded WebView
- capturing the Bale web session cookie (`access_token`)
- running a foreground background-monitor service on Android
- polling Bale for unread dialogs and ongoing calls
- notifying the user about:
  - new unread Bale messages
  - incoming Bale calls
  - likely missed Bale calls

## Current architecture

This app uses the Bale web login flow inside a `WebView`, then reuses the detected `access_token` cookie for direct gRPC-web polling against Bale endpoints.

Why it uses a foreground service:

- fast polling on Android is not realistic with `WorkManager` alone because periodic work is too infrequent for near-real-time calls/messages
- a foreground service lets the app keep monitoring every 10 seconds while showing a persistent notification

## Current behavior

- user opens Bale web inside the app
- user logs in normally on Bale web
- app saves the detected session from WebView cookies
- user starts monitoring
- app polls Bale every 10 seconds
- app ignores the initial baseline so old unread items do not immediately spam notifications

## APK build / release

GitHub Actions builds the Android APK on:

- push
- manual workflow dispatch
- published GitHub release

Rolling debug release tag:

- `android-bale-notifier-latest`

Published release events attach the built APK to the GitHub Release.

## Important limitations

- this depends on Bale web continuing to expose a usable `access_token` cookie for the authenticated session
- if Bale changes its web auth/session model, the app may need updates
- missed-call detection is still best-effort: if a call starts and ends between poll intervals, Android cannot infer it locally
