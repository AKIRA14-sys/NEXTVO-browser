# Delivery status and roadmap

This initial independent Android foundation does not satisfy the full master specification yet. Implemented items are listed in README. Important remaining work:

1. Add browser ViewModels/repositories and robust multi-WebView tabs, tab restoration, history, bookmarks, download manager, desktop mode, permissions and saved sessions.
2. Expand structured extraction into typed media, variant, supplier listing, specification and validation entities; add supplier adapters and parser fixtures/tests. Current generic extraction covers title/description/image/price/currency only.
3. Add product editing screens, collections, notes, duplicate handling and richer Room relations/migrations.
4. Implement AI provider abstraction/fallback and encrypted user credential configuration only after safe proxy or user-key UX/security review. No AI request is currently functional.
5. Implement independently stored logistics quotations by destination and stage, currency rate sourcing, cost/profit calculations with unknown/incomplete state, comparisons and research.
6. Verify NEXTVO Admin receiving route and auth in its repository; implement Direct Send, queue, idempotency and server-confirmed result only after that discovery. Existing Sharesheet flow is available now.
7. Add account auth/cloud sync with conflicts, WorkManager retry, downloads, notification categories, analytics, PIN/biometrics, media checks and UI/instrumentation/migration tests.
8. Add a Gradle wrapper in a standard Android Studio environment and validate CI end-to-end. Provide a release signing setup via protected secrets when authorized.

Known environment limitation for this implementation session: the checkout environment has no Java, Gradle or Android SDK installed, so local Android compilation, APK generation, lint, installation and device testing could not be performed. GitHub Actions provisions Java/SDK and is the intended build validation route; its result is pending the workflow run.
