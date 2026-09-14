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

## Later chapters

Frontend flows and the five-minute demo will be documented as their actual implementations are completed.
