# NEXTVO Admin integration contract

## Implemented handoff

The app invokes Android Sharesheet with `application/json` and the product draft text. The payload preserves the known existing discriminator `com.nextvo.product-draft.v1` and supplier metadata keys `supplier_name`, `supplier_url`, `supplier_price`, and `supplier_currency`. It also includes name, description, images and extraction source/method/confidence/time metadata. The receiving app must be installed/registered as a share target to appear in Sharesheet. Android's chooser launch is **not** a server receipt; this app makes no transfer-success claim.

## Direct Send status

Not implemented. The Admin repository/API is not present in this checkout, so its route, auth scheme, accepted request body, idempotency behavior, response shape and permissions cannot be inspected. No endpoint has been invented and no service-role credential is embedded.

Before Direct Send is implemented, the Admin owner must provide/verify a server-side authenticated receiving route. Minimum contract: HTTPS POST; short-lived user-scoped bearer authentication; authorization to create review-queue drafts; schema validation; client-generated idempotency key with duplicate-safe response; server confirmation containing stable draft reference and status; typed 4xx/5xx errors; rate limiting and audit trail. Server-side validation must retain original supplier URL and price/currency and preserve extra source metadata rather than silently dropping it. Imported products must enter a review queue and never publish automatically.

Once the existing Admin route is inspected, reuse it if it supports this contract. Otherwise the minimal Admin-side change is an authenticated adapter around its existing share-receive validation/storage path, with a stable idempotency key and explicit confirmed response. This does not assert that such a route currently exists.
