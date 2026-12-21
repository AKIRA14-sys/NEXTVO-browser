# NEXTVO Browser

Independent native Android product-sourcing browser for the NEXTVO ecosystem. Kotlin + Jetpack Compose + WebView, local-first Room product library, and Android Sharesheet handoff using the existing `com.nextvo.product-draft.v1` format.

## Current implementation

- Dark NEXTVO-styled Compose shell with Home, Browser, Library, device-local Analytics and AI/Settings sections.
- Standard HTTPS/HTTP WebView browsing, URL/search input, back/forward/reload, loading progress, and supplier shortcuts for Jumia, Konga, Jiji, Temu, AliExpress, 1688 and Alibaba.
- Page-local extraction using JSON-LD Product/Offer, Open Graph, product DOM, price, gallery, video, variant, specification, SKU, brand, availability and seller candidates. `evaluateJavascript` results are decoded as JSON strings (preserving Unicode, escaped quotes and multiline values); low-evidence non-product pages are rejected and missing fields are called out for review.
- WebView renderer-death recovery, per-tab WebView instances with tab selection/close, background pause/resume, and WebView cleanup on release/activity teardown.
- Editable extraction review, confidence/method display, responsive public HTTPS image previews, broken-link detection, offline Room save and local sourcing list. Images that fail status/MIME/decode checks or resolve to private addresses are excluded from saved product galleries and Admin drafts. Preview requests send no supplier cookies and do not bypass access controls; links requiring authentication may remain unavailable.
- Share reviewed draft through Android Sharesheet. Supplier fields and source metadata are carried in the compatible format.
- Added Room models/DAO for bookmarks, browsing visits, destination-specific delivery quotations, and a duplicate-key-protected transfer queue schema; bookmarks and recent browsing history are accessible from Home, and manual delivery quotations can be recorded per destination/stage during review. The explicit v1-to-v2 migration preserves existing product rows.
- Added a landed-cost calculator that returns an incomplete result when any required charge or the exchange rate is unknown rather than substituting zero.
- Original cyan/navy sourcing-browser app icon with legacy density assets plus adaptive/round launcher resources; app label is NEXTVO Browser and application ID remains `com.nextvo.browser`.
- Gradle/Android CI builds and uploads the debug APK artifact.

This is an initial maintainable foundation, not a claim that every capability in the full sourcing workstation specification has been completed. See [Architecture](docs/ARCHITECTURE.md), [Admin integration](docs/ADMIN-INTEGRATION.md), [Security](docs/SECURITY.md) and [known limitations](docs/ROADMAP.md).

## Stack and versions

- Android Gradle Plugin 8.7.3; Gradle wrapper uses the version configured by the workflow/setup environment (recommended Gradle 8.9).
- Kotlin 2.0.21; Java 17; compile/target SDK 35; min SDK 26.
- Compose BOM 2024.12.01, Room 2.6.1, DataStore 1.1.1, WorkManager 2.10.0, Retrofit 2.11.0.

## Build

Open the repository in Android Studio with JDK 17 and Android SDK platform 35 installed, then sync and run the `app` configuration. Or use a local Gradle 8.9 installation:

```sh
gradle testDebugUnitTest lintDebug assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`, or copy it to the device and approve installation from that trusted source. Debug builds are for testing and are not release-signed.

GitHub Actions runs for pushes, pull requests, and manual dispatch. Download `nextvo-product-browser-debug-apk` from the completed workflow run's **Artifacts** section. Release signing should later use protected GitHub Actions secrets or a secure local keystore; never commit signing material.

## AI, credentials and sync

No AI requests are enabled in this build, and no credentials are bundled. Provider selection/fallback, encrypted credential management, authentication, cloud sync, and the provider connections require implementation and/or a separately configured secure proxy. Do not put provider keys or Supabase service-role keys in source or APKs. No new Supabase project is created.

## Supplier and logistics limitations

Supplier shortcuts open the actual public sites. Extraction only reads data available in the current user-loaded page; markup differs by site and fields may be missing or wrong. Captchas, authentication, anti-bot controls and restricted checkout flows are not circumvented. Shipping is not inferred or fabricated; logistics quotations and destination-specific cost modeling remain future work.

## Tests and troubleshooting

Android unit tests cover extraction field parsing, Unicode/evaluation-result decoding, URL/media filtering, Admin envelope validation/expiry/ID generation/share contract, and incomplete landed costs. CI runs these tests, Android lint, Kotlin compilation, debug APK assembly, and an API 35 x86_64 Android emulator smoke test that launches the actual activity; the APK is uploaded as an artifact. The Admin repository's existing handoff and share-receive route tests were also run: 7 passed. A representative v1 payload matching the Android serializer was accepted by the actual Admin validator. No Admin code was modified.

Real device installation, WebView renderer stress testing, and choosing an installed NEXTVO Admin PWA from Android Sharesheet were not possible in this environment. CI success is not a substitute for those device checks. WebView compatibility depends on each supplier and Android System WebView version; if a site fails, update WebView and retry.

## NEXTVO Admin

Android Sharesheet is the supported handoff in this version. Direct authenticated transfer is intentionally not faked: Admin API route/authentication/schema contract must be verified against the Admin repository before implementation. See the contract document.
