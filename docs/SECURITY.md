# Security guide

- No provider keys, tokens, passwords or server secrets are in the repository. The present build performs no AI/network API calls.
- WebView uses HTTPS when sites support it, does not override TLS validation, and does not enable arbitrary JavaScript interfaces. JavaScript is enabled for normal supplier page functionality and extraction reads the current page only. No file/content access overrides are enabled.
- Internet and network-state permissions are used for browsing; notifications permission is declared for future event notifications but no notification feature is yet active. No broad storage permission is requested.
- Android backup is disabled for this app data. Room currently stores sourcing content locally; production credential persistence must use Android Keystore-backed encryption and exclude secrets from backup/logs.
- Do not treat a key embedded in an APK as secret. Prefer a user-authenticated server-side proxy with short-lived access tokens. Never embed Supabase service-role credentials.
- Direct Admin transfer is not enabled until a real authenticated endpoint and authorization contract are verified. Sharesheet is a user-mediated handoff, not a confirmed API transfer.
- Future security requirements: session expiration and revocation; rate-limits; idempotent writes; safe URL scheme filtering; transfer audit records; Android biometric/PIN gate; no sensitive values in logs; server-side authorization and schema validation.
