# CommerceFlow learning guide

This guide follows the actual implementation. Verification status is recorded in `build-progress.md`; compilation alone is not feature verification.

## 1. Start with the request lifecycle

Read `CommerceflowApplication.main`, `WelcomeController.welcome`, then `ProductController.create`.
Spring discovers controllers below `com.siva.commerceflow`; Jackson maps JSON to `CreateProductRequest`; Bean Validation rejects invalid fields before the service runs.
`GlobalExceptionHandler.validation` maps validation errors to the existing `ApiError(status,message,fieldErrors)` shape.

Exercise: send price `0`, an invalid ID, and malformed JSON. Compare the status and JSON shape. Add a too-long name and explain why the DTO and database both limit it.

Interview: **Why use DTOs?** They define the API independently from persistence and prevent lazy associations or private fields leaking. Follow-up: how would you evolve a paginated API without breaking clients?

## 2. Catalogue persistence and transactions

Read `Product`, `ProductRepository`, `ProductService.createProduct`, `update`, `browse`, and `CategoryController`.
The controller calls a transactional service; JPA issues SQL against the Flyway-managed schema and maps entities to `ProductResponse` while the transaction is open. Open Session in View is disabled.
`browse` uses a JPA specification with literal-text LIKE escaping, bounded page size and an explicit sort allowlist. Public reads require active products. Administrator browsing includes inactive products.
V1 is immutable. V2 adds categories and associates existing products with the fallback category. Normalization conflicts cause the migration transaction to fail, preserving data for investigation.

Interview: **Why is an existence check insufficient for a unique SKU?** Two transactions can both observe absence. PostgreSQL's unique constraint arbitrates the insert race. Follow-up: why does Java synchronization not protect two application replicas?

Exercise: create `keyboard-x` and then ` KEYBOARD-X `. Inspect the 409. Restart the application and fetch the first product. Run the duplicate-race integration test and explain its two independent transactions.

## 3. Authentication and authorization

Read `AuthController`, `AuthService.register`, `login`, `session`, and `SecurityConfig.security`.
Registration always selects CUSTOMER. BCrypt stores a one-way password hash. Login returns a signed, 30-minute JWT; Spring Security's resource-server support validates signature, issuer and time claims and maps roles. No custom cryptographic implementation or token-validation filter is used.
`DemoAdminProvisioner` is enabled only with the `dev` profile and explicit environment configuration. An existing customer account is never silently promoted.
Security exceptions use JSON 401/403. CORS permits configured local frontend origins; it is not authentication. Authorization remains enforced on the backend even if the UI hides controls.

Interview: **What does a JWT signature guarantee?** Integrity and authenticity with a trusted signing key, not secrecy. Follow-up: how do key rotation, logout and account revocation affect already-issued access tokens?

Exercise: call product POST without a token, with a customer token and with an admin token. Try adding `role: ADMIN` to registration; unknown request fields are rejected.

## 4. Cart and inventory

Read `CartController.set`, `CartService.set`, `lock` and `snapshot`. The JWT subject selects the cart; request JSON never selects the owner. Each mutation advances a version while holding a PostgreSQL cart-row lock. Cart items are unique by customer/product and quantities are 1–99. Totals are previews and items reserve no stock.

Read `InventoryService.adjust`, `reserve`, `finish` and `restock`. A database trigger initializes inventory at zero for every inserted product. Stock changes append an audit row with actor, action and reason. The conditional reservation update plus PostgreSQL row locks and CHECK constraints prevent overselling across application instances.

Interview: **Why lock in an agreed order?** Multi-product operations that acquire locks in opposite orders can deadlock. Checkout locks products in ascending ID order, then inventory in ascending ID order. Follow-up: why must lock timeout and transaction retry be considered even with a consistent order?

Exercise: set inventory to one unit and run two independent customer checkouts concurrently. Read `finalUnitConcurrencyCannotOversellAcrossCustomers`; explain why one transaction rolls back.

## 5. Checkout, payment and safe retries

Follow `OrderController.checkout` -> `CheckoutService.checkout` -> `CartService.lock` -> product locks -> `InventoryService.reserve` -> `SimulatedPaymentService.pay` -> `InventoryService.finish` -> `OrderService.transition` -> `OutboxWriter.append`. The same transaction writes the immutable order-item snapshots, audit/history and retry outcome.

`CheckoutService.fingerprint` hashes a versioned canonical string containing submitted cart version and payment outcome. It does not hash the mutable cart on retry. The `(customer_id,idempotency_key)` primary key scopes retries. The cart lock serializes concurrent attempts; a three-second lock timeout returns a retriable conflict. Completed retries return their stored initial response even if fulfilment subsequently changes the order. Insufficient-stock failures roll back all business writes, so the key can be retried after restock.

The deterministic mock either commits stock or releases its reservation. Failure retains cart and history. Successful checkout clears cart. `OrderService.cancel` permits only CONFIRMED orders, refunds locally and restocks once; PROCESSING -> SHIPPED -> DELIVERED are administrator transitions.

Interview: **Does this transaction model work unchanged with a real payment network?** No. A database rollback cannot undo a remote charge. Use provider idempotency, durable pending states, outbox-driven work, webhooks and reconciliation. Follow-up: how would reservation expiry interact with a late successful payment?

Exercises: deliberately lose a successful response and resend the same key/body; change the payment choice while reusing the key; fail payment and check the stock audit; rename/reprice a product after ordering and inspect the immutable snapshot. Read the corresponding integration tests before predicting each result.

## 6. Durable asynchronous notifications

Read `OutboxWriter.append`, `OutboxScheduler.publishBatch`, `OutboxPublisher.publishNext`, `NotificationConsumer.accept` and `MessagingConfig.kafkaErrorHandler`.
The checkout transaction persists a versioned event carrying only event/order/customer IDs, type and timestamp. Publishing runs outside the HTTP checkout. SKIP LOCKED lets multiple workers claim different rows. Kafka acknowledgement precedes marking the row complete; a crash in between produces a duplicate. Delivery is at least once, not end-to-end exactly once.

The notification insert uses event ID as its primary key and ON CONFLICT DO NOTHING. There is no separate marker that could commit without the notification. Invalid/failed consumption gets bounded retries and a dead-letter topic. If Kafka remains down, five failed producer attempts park the durable outbox row; an administrator can retry it through `OutboxAdminController.retry` after recovery.

Interview: **Why not publish to Kafka directly in checkout?** Database and broker operations cannot be made atomic merely by placing both calls in one Java method. Follow-up: how could you preserve per-aggregate event order if more event types were added? The current two event types represent mutually exclusive initial payment outcomes; no general cross-event ordering guarantee is claimed.

Exercise: stop only the local Kafka service, checkout, inspect pending outbox, restart Kafka and observe a notification. Repeat an event and check that notification count stays one. Never clear the development database to demonstrate recovery.

## 7. Caching with PostgreSQL as authority

Read `ProductDetailReader.get`, `invalidate` and `statistics`. A version/active query selects a versioned Redis key; a hit avoids loading the full product entity. Cache errors are counted and fall back to PostgreSQL. Post-commit eviction removes the previous key; rollback does not evict. Keys also expire after 60 seconds.

A request that overlaps an update may return the version it observed before that update committed. A later request observes the new database revision even if Redis eviction failed. This adds a small SQL read to hits and deliberately favors correctness over maximum cache throughput. Out-of-band SQL writes must advance the product version or can leave cached content stale until TTL. Checkout reads locked PostgreSQL product rows directly.

Interview: **Why can a naive delete-on-update cache still be stale?** A concurrent reader may fetch old data, wait for deletion and then repopulate it. Follow-up: explain why the versioned-key strategy limits that race. Read `MessagingCacheTests.redisHitMissTtlCommitInvalidationAndRollback` and the Redis outage test.

Exercise: fetch the same product twice and inspect `/api/v1/admin/cache/stats`. Record actual hits/misses; do not infer a performance percentage from these counts.

## 8. Frontend state and the API contract

Read `frontend/src/api.ts:api`, `auth.tsx:AuthProvider`, `catalogue.tsx:Catalogue`, `ui.tsx:useLoad`, and `cart.tsx:CartPage` (especially its nested `checkout` and `newCheckout` functions).
The API helper adds an in-memory Bearer token and turns JSON error responses into `ApiFailure`. `useLoad` aborts obsolete requests; views provide loading, empty, validation and failure states. Hash routes require no extra routing service. `AuthProvider` expires the in-memory session; reloading requires login.

`CartPage.checkout` writes the customer-scoped intent to sessionStorage before sending it. A lost response leaves the same key/body available. Refresh and re-login do not create another checkout. Starting a new logical attempt is an explicit button, with order-history guidance if the old result is unknown. A completed replay returns the initial receipt; live order detail shows subsequent fulfilment.

Read `admin.tsx:AdminCatalogue` and `StockEditor`, then `orders.tsx:OrdersPage` and `OrderDetail`. Hiding administrator navigation is only a usability measure; Spring Security remains the authority. Product cards use typographic artwork rather than pretending a product image service exists.

Interview: **Why keep tokens in memory?** It avoids persistent token storage, at the cost of login after refresh. It does not defeat active XSS. Follow-up: what changes if you adopt an HttpOnly cookie or backend-for-frontend? Discuss CSRF, SameSite, CORS and refresh-token rotation before choosing.

Exercise: read `frontend/tests/journey.spec.ts`. Its first test lets the real checkout commit, aborts only delivery of the response, reloads the page, logs in and compares retry key/body with the originals. Explain why mocking a successful JSON response would not test the same failure mode.

## 9. Operations and test strategy

Read `Dockerfile`, `frontend/Dockerfile`, `compose.yaml`, `compose.verify.yaml`, `.github/workflows/ci.yml` and `scripts/verify-runtime.cjs`.
The Maven wrapper and enforcer use Java 21. Maven, forked Spring Boot, tests and containers specify UTC because this environment's historical Asia/Calcutta JVM value was rejected by PostgreSQL. Flyway applies new versions and Hibernate validates entity mappings. V1's original checksum is preserved.

`CommerceflowApplicationTests` uses real PostgreSQL: authorization/ownership, normalization/uniqueness races, filtering and pagination, snapshots, final-unit competition, transactional rollback, idempotency, failed payments, cancellation and lock timeouts. `MessagingCacheTests` adds real Kafka and Redis: outbox recovery/crash duplicates, atomic notification rollback, DLT, producer parking/retry, cache TTL/commit/rollback and outages. Awaitility/latches/future deadlines wait for specific conditions; tests do not rely on arbitrary sleeps.

The browser tests use a separate `commerceflow-verify` stack. Its volumes and ports are different from development. The runtime helper verifies order/cart/stock/idempotency after API and PostgreSQL restart, with Kafka recovery. It stores test-only state in ignored `.local`; never attach that directory to a portfolio or support issue.

Interview: **Why test with PostgreSQL rather than H2?** SQL locking, identity columns, constraints, transaction failures and ON CONFLICT semantics are part of this design. Follow-up: distinguish integration tests, deterministic concurrency tests and load tests. This suite verifies targeted races; it is not a throughput benchmark or proof of correctness under every possible schedule.

Exercise: run `./mvnw.cmd -B -ntp verify`, inspect the test methods and explain the regression each assertion catches. Break the conditional reservation update in a disposable branch and predict which test fails. Never modify applied migrations or clean the development database for an exercise.

## Five-minute project demonstration

Prepare the local stack and development administrator with the README commands. Keep `.env`, tokens and passwords off-screen. Start with a catalogue product priced at 1,599 INR and stock 10; create it through the administrator UI if needed.

1. **0:00–0:45 — Architecture:** show the README diagram. One Spring Boot application, clear module packages, PostgreSQL as authority, Kafka/Redis as supporting infrastructure. Point to unchanged V1 and additive V2/V3.
2. **0:45–1:30 — Catalogue/security:** log in as administrator, create/edit a category/product, adjust stock with a reason. Log out and register a customer. Show that admin navigation disappears and explain the backend 403 test.
3. **1:30–2:15 — Purchase:** filter the catalogue, open a product and set cart quantity. Select failed simulated payment first; show retained cart and failed-order history. Start a new checkout, select successful payment, and show the confirmed receipt and cleared cart.
4. **2:15–3:00 — Reliability:** use Retry saved checkout and show the same order ID. Explain the stored cart version/fingerprint and PostgreSQL locks. Open the automated lost-response browser test and final-unit concurrency test.
5. **3:00–3:45 — Asynchronous/cache:** refresh notifications; show the stored confirmation. With an admin token kept private, demonstrate cache counters via the API and explain that a hit still checks the database version. Describe the outbox crash window and consumer dedup.
6. **3:45–4:30 — Order lifecycle:** show the original item name/price snapshot after a catalogue edit. Demonstrate cancellation before processing, or advance another order through processing/shipped/delivered and show cancellation is no longer available.
7. **4:30–5:00 — Evidence and limits:** show observed test/build results and the restart evidence in `build-progress.md`. Explain the local payment mock, single-node infrastructure and remaining public-deployment security work. Do not claim real payment/email, high availability, exactly-once delivery or unmeasured speedups.

## Suggested next learning exercises (not implemented features)

- Add optimistic version checks to administrator edit DTOs to detect a stale form rather than accepting last-writer-wins.
- Design a remote-payment state machine with signed webhooks, provider idempotency and reservation expiry before integrating any real provider.
- Design an operator-reviewed DLT replay procedure and retention policy for outbox/idempotency records.
- Compare in-memory JWT storage with a cookie/BFF design and write down its threat model.
- Add database backup/restore drills in a disposable environment and verify migration compatibility.

These exercises are future learning work, not claims about current implementation. The source/status in `build-progress.md` is the authority when preparing a later DOCX edition.
