# CommerceFlow build progress

## 2026-09-14 — implementation started

This is an implementation log, not a claim that the full project is verified.

### Milestones
1. A/B: database catalogue, consistent errors, authentication and authorization.
2. C/D: persistent cart, inventory, order/payment transactions and safe retries.
3. E/F: transactional outbox, Kafka notifications and resilient Redis cache.
4. G: React/TypeScript customer and administrator workflows.
5. H: isolated integration tests, Docker/CI, browser/restart verification and learning guide.

### Initial evidence and safeguards
- No applicable AGENTS.md found in inspected repository/parent paths.
- Existing modified configuration and newly staged V1/Compose are user work; preserved.
- `.env` is already untracked and ignored; its contents were not printed.
- V1 is reported applied by the user and will remain byte-for-byte unchanged.
- Local Java verified: Temurin 21.0.12.1; Maven Wrapper verified: Maven 3.9.16.
- Node verified: 22.16.0; npm: 10.9.2.
- Docker daemon initially unavailable. Requested Docker Desktop start; migration history check pending. No development database migrations will run before checksum verification.
- Java CLI/tests/containers must use `-Duser.timezone=UTC` due to the confirmed PostgreSQL rejection of Asia/Calcutta.
- No tests have run yet.

### Decisions
- One Spring Boot application; business packages remain beneath `com.siva.commerceflow`.
- Preserve V1; additive numbered Flyway migrations only. Tests use disposable containers.
- Use Spring Security resource-server JWT validation and Nimbus signing, not a custom JWT filter.
- Official compatibility references: https://docs.spring.io/spring-boot/reference/testing/testcontainers.html and https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html (Boot documentation reports 4.1.1).

### A/B implementation evidence
- Docker Desktop started. Existing PostgreSQL was started without changing its volume.
- Read development `flyway_schema_history`: V1 success, checksum `-1948444168`; local line-normalized CRC32 matches.
- V1 SHA-256: `48E5B03AFE05CE1037F773F1BF61088D07D4FE4FE8E52DE8A4E550E6AA5B5D48`.
- Added V2 catalogue/accounts schema; no new migration has been applied to development yet.
- Implemented JPA products/categories, active browsing, filters/pages, normalized SKUs, security/JWT/BCrypt, dev-only admin provisioning, errors and correlation IDs.
- Intentional API change: product listing returns `{content,page,size,totalElements,totalPages}`; create/detail preserve old fields and add category/status/timestamps. Product POST now requires ADMIN.
- `./mvnw.cmd -B -ntp -DskipTests compile`: BUILD SUCCESS, 22 source files, Java 21.
- `./mvnw.cmd -B -ntp test`: 4 tests passed, 0 failures/errors/skips, against disposable PostgreSQL 17.11. Initial test assertion mistakenly queried an unnormalized UUID SKU; corrected the assertion and reran successfully.
- Coverage so far: fresh migrations/UTC, product persistence/normalization/deactivation, malformed requests, validation, 401/403, customer-only registration, BCrypt storage and concurrent duplicate SKU. More catalogue edge cases remain for the final suite.

### C/D implementation
- A/B checkpoint committed locally as `9c97fe2` after staged-diff review; `.env` excluded.
- Added V3 for persistent carts, inventory/audit, orders/snapshots/history, local payments, checkout outcomes, outbox and notification storage.
- JPA remains the catalogue persistence mechanism. Spring JdbcClient expresses PostgreSQL lock/conditional-update operations in commerce modules, participating in the same Spring transaction manager.
- Checkout lock order: customer cart -> ascending product IDs -> ascending inventory IDs. Cancellation: customer cart -> order -> ascending inventory IDs. Fulfilment locks only the order; stock adjustment locks only inventory. All lock waits are bounded at three seconds.
- Successful payment commits stock and clears cart. Failure releases reservation, retains cart/order/payment history and stores the stable failed outcome. Only CONFIRMED orders can cancel; cancellation simulates refund and restocks once. Processing prevents cancellation.
- Retry fingerprint is versioned explicit intent (cartVersion/paymentOutcome), scoped to customer/key. Existing outcomes are checked before current cart version. A rolled-back attempt has no durable outcome and can retry the same key.
- No external payment/email integration. The local mock is intentionally transactional; a real provider needs an asynchronous state machine, provider idempotency and reconciliation.
- `./mvnw.cmd -B -ntp test`: 12 passed, 0 failures/errors/skips (31.192 seconds). Tests cover stock races, same-key concurrent checkout, lost response replay, immutable snapshots, authoritative repricing, partial rollback/retry, payment compensation, cancellation/fulfilment, ownership and bounded in-progress wait.
- The lock-wait test exposed PostgreSQL 55P03 being translated as a generic SQLException. Configured Spring's database-specific `SQLErrorCodeSQLExceptionTranslator` in `JdbcConfiguration`; the full suite passed after the fix. Reference: https://github.com/spring-projects/spring-framework/blob/main/spring-jdbc/src/main/resources/org/springframework/jdbc/support/sql-error-codes.xml.

### Remaining
E/F verification and commit; G/H implementation and verification.

### E/F implementation
- C/D checkpoint committed locally as `87539a9` with 12 passing tests.
- Outbox publisher locks one pending event with SKIP LOCKED, awaits broker acknowledgement and then records completion. A scheduler handles bounded batches. Failure attempts/backoff persist; five failures park the row for an explicit ADMIN retry.
- Kafka consumer inserts the notification with event-ID uniqueness in the same database transaction; insertion itself is the deduplication marker. Three consumer attempts lead to a DLT; failed DLT delivery retains the source record for recovery.
- Product cache uses 60-second TTL and a PostgreSQL active/version check before each lookup. It avoids a full JPA load on hits, not all SQL. Versioned keys prevent stale refill becoming visible on subsequent reads. Eviction runs only after transaction commit. Redis failures fall back to PostgreSQL; checkout never uses cache.
- `./mvnw.cmd -B -ntp test`: 17 tests passed, 0 failures/errors/skips (1m10s), including five real Kafka/Redis integration tests for crash-window duplication, atomic consumer rollback/dedup, DLT, TTL/commit/rollback invalidation and Redis outage. Cache test observed exactly one hit from a repeated read and misses after expiry/update. Producer outage/parking and full process restart checks remain for the final verification batch.
- Official references: https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html and https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html.
