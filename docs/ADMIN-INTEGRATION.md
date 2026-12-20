# NEXTVO Admin handoff contract — inspected from Admin source

Inspected Admin files from `AKIRA14-sys/nextvo-admin`: `src/lib/product-handoff.ts`, `src/app/manifest.ts`, `src/app/api/share/receive/route.ts`, and `src/app/share/receive/page.tsx` (no Admin source was modified).

## Exact v1 payload

`schema` must be `com.nextvo.product-draft.v1`. The JSON envelope is `{schema, draft_id, created_at, expires_at, sources, product}`. `draft_id` is a UUID-like 16–80 hex/hyphen string; timestamps must parse as dates, created time cannot be more than 30 seconds in the future, expiry must be in the future and no later than 10 minutes plus 5 seconds after creation. There must be 1–8 sources. The Admin normalizes source URLs, derives `supplier_host` from the accepted URL, trims/truncates optional strings, and filters unsafe images.

Each source has required `url`, `supplier_host`, `captured_at`; optional `history_id`, `title`, `brand`, `price`, `currency`, `original_price`, `description`, `images`, `features`, `specifications`, `variations`, `sku`, `availability`, `category`, and `seller`. `history_id` is retained only if UUID-like. URLs must be public HTTP(S), without credentials or local/private host names. Images must be public HTTPS URLs. Lists and maps are capped/cleaned by the Admin validator (sources: images 8, features 40, specs 100 entries, variations 40, variation values 50).

`product` is an object with optional `title`, `brand`, `description`, `supplier_reference_price`, `supplier_reference_currency`, `sku`, `images`, `image_sources`, `features`, `specifications`, `variations`, and `preorder`. The optional preorder shape is `{is_preorder:boolean,min_days:number|null,max_days:number|null,message:string|null,supplier_cost:number|null,shipping_cost:number|null}`. Image lists are sanitized/deduplicated by Admin. Maximum serialized handoff text is 64 KiB.

The Browser builds this exact top-level schema with a UUID and 10-minute timestamps, carries supplier URL/host, timestamps and available product details in `sources`, mirrors current product fields under `product`, serializes Unicode and JSON escapes with Moshi, and validates the final UTF-8 JSON locally before launching Sharesheet. Invalid/private URLs, malformed JSON and oversized documents are rejected with user-visible feedback. Missing values serialize as null/empty collections; they are not fabricated.

The Admin v1 model has no video URL field. Video links remain in the local product record and a warning is shown before sharing rather than silently implying they were transferred.

## Android Sharesheet compatibility

Admin's manifest declares a Web Share Target: POST `/api/share/receive`, `application/x-www-form-urlencoded`, form parameter `text` (plus optional `title` and `url`). The receiver reads the form `text`, parses JSON, calls `validateProductHandoffPayload`, and redirects to `/share/receive#draft=...`; the client validates again and holds the draft in session storage for the editor. The route is unauthenticated and deliberately does not persist the draft until the user continues in Admin.

The Browser uses `Intent.ACTION_SEND`, MIME `text/plain`, puts the **entire JSON string** in `Intent.EXTRA_TEXT`, and uses the product title in `EXTRA_SUBJECT`. This is the Android/PWA web-share-target compatible path, not `application/json`. Opening the chooser is reported as a handoff attempt only; it is not reported as a confirmed Admin import. Admin must be installed as an eligible PWA/WebAPK share target on device for its name to appear. No Android device or installed Admin PWA was available here, so target visibility and end-to-end on-device receipt remain unverified.

The existing receiver/validator are reused without Admin changes. The Admin route test suite passed against the inspected Admin repository; see task results in the final implementation summary.
