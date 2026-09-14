# CommerceFlow build progress

## 2026-09-14 — implementation started

This chronological log distinguishes intermediate results from the final verification evidence below. Milestones A–H are implemented and locally verified; remote GitHub Actions execution and public deployment are not claimed.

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

### Remaining at the C/D checkpoint
G/H browser/operations verification, expanded edge tests, documentation and final review (completed below).

### E/F implementation
- C/D checkpoint committed locally as `87539a9` with 12 passing tests.
- Outbox publisher locks one pending event with SKIP LOCKED, awaits broker acknowledgement and then records completion. A scheduler handles bounded batches. Failure attempts/backoff persist; five failures park the row for an explicit ADMIN retry.
- Kafka consumer inserts the notification with event-ID uniqueness in the same database transaction; insertion itself is the deduplication marker. Three consumer attempts lead to a DLT; failed DLT delivery retains the source record for recovery.
- Product cache uses 60-second TTL and a PostgreSQL active/version check before each lookup. It avoids a full JPA load on hits, not all SQL. Versioned keys prevent stale refill becoming visible on subsequent reads. Eviction runs only after transaction commit. Redis failures fall back to PostgreSQL; checkout never uses cache.
- `./mvnw.cmd -B -ntp test`: 17 tests passed, 0 failures/errors/skips (1m10s), including five real Kafka/Redis integration tests for crash-window duplication, atomic consumer rollback/dedup, DLT, TTL/commit/rollback invalidation and Redis outage. Cache test observed exactly one hit from a repeated read and misses after expiry/update. Producer outage/parking and full process restart checks remain for the final verification batch.
- Official references: https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html and https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html.

### G/H implementation
- E/F checkpoint committed locally as `824422a`.
- React/TypeScript frontend implements registration/login, catalogue filters/pages/detail, persistent cart, checkout results/retries, order history/detail/cancellation, notifications, admin categories/products/stock and fulfilment.
- Tokens remain in memory; sessionStorage stores only customer-scoped checkout intent. Refresh requires login but preserves retry intent. UI role guards supplement backend security.
- `npm run build`: passed (TypeScript and Vite 7.3.6; React 19.3.0). Initial sandbox Vite access restriction required elevated execution; removed an unnecessary CSS import after the subsequent build exposed it.
- Added multi-stage API/frontend images, five-service Compose, UTC, readiness probes, loopback ports, environment examples and secret-generation helpers. Helpers preserve existing environment values and never print secrets.
- Browser tests use `commerceflow-verify`, independent named volumes and ports 15432/16379/19092/18080/18081. They never connect to the development database. Fresh Docker image builds completed successfully.
- Added a Playwright journey against the real API, including an intentionally lost checkout response followed by refresh/re-login/retry.
- GitHub Actions now covers backend integration tests, frontend compilation, real-stack browser journeys and an outage/restart sequence. No remote run is claimed; changes remain local.

### Final verification and operational evidence
- `./mvnw.cmd -B -ntp verify`: **BUILD SUCCESS; 21 tests, zero failures/errors/skips**, total time 1:00 minute. `CommerceflowApplicationTests`: 15; `MessagingCacheTests`: 6. Expanded coverage includes category detail/slug conflicts, literal search, page and length bounds, stale cart/key scoping, unexpected rollback, stock limits, expired JWT, CORS, long UTF-8 passwords, routing errors and producer outage/parking/retry.
- `npm run build` in `frontend`: TypeScript and Vite production build passed (35 modules). Both API and frontend Docker images also built successfully; image builds skip tests, so the Maven result above is the test evidence.
- `$env:PLAYWRIGHT_CHANNEL='msedge'; npm test` in `frontend`: **2 passed in 18.4 seconds** against the real isolated stack. Coverage: administrator category/product/stock edits, customer registration/filter/detail/cart, failed payment then success, deliberately lost response after real backend commit, refresh/re-login with identical retry key/body, order/notification history, fulfilment, pagination, cancellation/refund and deactivation/404. Desktop and mobile screenshots were visually reviewed.
- Playwright Chromium download repeatedly timed out at its CDN. The local browser run therefore used installed Microsoft Edge; CI is configured to install Chromium, but that remote path has not run.
- `node scripts/check-migration.cjs -1948444168`: matched applied V1. Final SHA-256 still `48E5B03AFE05CE1037F773F1BF61088D07D4FE4FE8E52DE8A4E550E6AA5B5D48`.
- Fresh isolated Compose creation applied V1–V3 and reached health for all five services. Tests and fixtures used only disposable containers or `commerceflow-verify` volumes.
- Real restart sequence: stop verification Kafka; `node scripts/verify-runtime.cjs prepare`; stop verification API; restart verification PostgreSQL; bring verification stack back up; `node scripts/verify-runtime.cjs verify`. Observed order/cart/stock persistence, byte-equivalent parsed original checkout outcome and one recovered notification. Cache counters after two reads: `hit=1, miss=1, error=0, bypass=0`.
- A separate longer Kafka outage exhausted five producer attempts. The first notification wait correctly timed out; `node scripts/verify-runtime.cjs verify --retry-parked` explicitly retried the durable parked event and verified one notification. The subsequent shorter-outage run recovered automatically without this option.
- `./scripts/verify-cli.ps1` started Maven's forked Java process against isolated infrastructure at port 18082. Readiness was UP and logs used UTC. The process was then stopped and port 18082 confirmed closed.
- Original development PostgreSQL history was checked before startup: V1 checksum matched. `docker compose up -d --build --wait` retained the original `postgres_data` volume, applied V2/V3, and reached health on all five services. Existing product count was zero before and after; no demo product fixtures were inserted into development. No clean/repair/reset was run.
- An unrelated service already occupied host port 6379. It was left running. Development Redis now binds loopback port 6380 (configurable); internal Compose Redis remains 6379. API overall health and readiness are UP.
- After verification, the isolated `commerceflow-verify` services were stopped without removing volumes. The five development services remain running; the storefront is at http://localhost:8081.
- Configured Java remains 21 / Spring Boot 4.1.1. Runtime evidence: host Temurin 21.0.12.1; API image Temurin 21.0.12 with `JAVA_TOOL_OPTIONS=-Duser.timezone=UTC`; Maven Wrapper 3.9.16; Node 22.16.0 and npm 10.9.2.
- Final privacy review: `.env` is untracked/ignored; `.local`, dependencies, outputs and IDE settings are excluded. No secrets were printed or staged. Local milestone commits were reviewed before creation; nothing was pushed.

### Scope limits and handoff
- No implementation requirement remains knowingly incomplete. The reliability tests cover targeted failure schedules, not every possible concurrency schedule or a performance benchmark.
- Local mock payments/email, single-node infrastructure, in-memory expiring JWT sessions, manual parked-outbox/DLT operations and public-exposure security work are documented in README. No real payments/email, high availability, exactly-once delivery or unmeasured speedup is claimed.
- Resume from README for commands, `docs/learning-guide.md` for actual class/method flows and exercises, and Git history for the milestone checkpoints. The guide is structured for a later DOCX export; no DOCX was requested or generated in this build.
