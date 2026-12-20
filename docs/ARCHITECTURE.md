# Architecture

## Current component boundaries

- `app`: Compose entry point, navigation-by-section and WebView lifecycle.
- `data`: Room product entity and DAO (local offline source of truth).
- `extraction`: pure URL validation and conversion of structured page metadata into a typed product record.
- `MainActivity`: composition of the current UI; planned decomposition is listed in ROADMAP.

Room uses a versioned schema (`products`, v1) and a unique source URL index to avoid duplicate URL records. Schema exports are enabled. Future schema changes must use explicit Room migrations and retain saved records. The current UI observes Room Flow and writes edits locally.

## Extraction data flow

The user navigates a WebView normally; a constrained in-page JavaScript expression reads JSON-LD Product/Offer, Open Graph, description, title and accessible price/itemprop values. Values are passed to Kotlin, URL-validated, then reviewed and corrected before persistence or sharing. The extraction record labels its method and confidence; blanks represent unknown information. This is not a guarantee of supplier accuracy.

## Planned modular boundaries

Split the UI into feature modules/packages for browser, extraction, sourcing library, AI, logistics/commercial, media, Admin integration, sync, security, downloads, notifications and analytics as those capabilities are implemented. Repositories should expose Flow and suspend APIs; ViewModels own UI state. Network interfaces must be injected and credential-free by default. Keep Android WebView access in browser UI and parsing/validation in testable Kotlin modules.
