# CommerceFlow

A Java 21 / Spring Boot 4.1.1 portfolio commerce platform: one modular monolith, a React/TypeScript frontend, PostgreSQL 17, Kafka and Redis. Payments and notifications are local simulations; no real charges or email are sent.

## Feature and verification status

Implemented: database catalogue/categories, JWT authentication and administrator authorization, persistent carts, audited inventory, transactional checkout, immutable order snapshots, simulated payments/refunds, customer cancellation, administrator fulfilment, durable idempotency, transactional outbox/Kafka notifications, Redis detail caching, frontend workflows, Docker and CI configuration.

Local evidence (2026-09-14):
- Maven `verify`: **21 PostgreSQL/Kafka/Redis integration tests passed**, zero failures/errors/skips.
- Frontend TypeScript/Vite production build passed, including Docker image build.
- Both Playwright journeys passed against the real five-service stack using installed Microsoft Edge (18.4 seconds): customer/admin flows, failed payment, lost-response retry after refresh/re-login, notifications, fulfilment, pagination, cancellation and deactivation. Desktop/mobile screenshots were visually reviewed.
- Fresh isolated Compose stack became healthy; V1–V3 applied successfully. API/PostgreSQL restart preserved orders, carts, stock and original checkout responses. Pending Kafka events recovered automatically; a separate extended outage verified explicit retry of a parked event. Cache evidence after restart: one miss followed by one hit.
- The development stack is healthy with its original PostgreSQL volume and unchanged V1. V2/V3 applied successfully. The Maven-launched API also reached readiness using UTC. Exact evidence and checkpoints are recorded in [build progress](docs/build-progress.md).
- GitHub Actions is configured; no remote workflow execution is claimed.

See [the learning guide](docs/learning-guide.md) for request flows, exact code references, tradeoffs, interview questions, exercises and a five-minute demo.

## Start locally (Windows)

Requirements: Docker Desktop with Linux containers and Compose **2.24.4+**; Java **21** and Node **22.12+** for development outside Docker. Maven is supplied by the wrapper.

From the repository root:

```powershell
.\scripts\init-local.ps1 -DemoAdmin
docker compose up -d --build --wait
```

Open **http://localhost:8081**; the API is **http://localhost:8080**. The helper creates missing random local secrets without printing them or replacing existing values. It configures an optional development administrator. Read the administrator email/password privately in your local `.env`; existing explicit settings take precedence. Do not commit that file. [.env.example](.env.example) lists the configuration names without real secrets.

The catalogue initially contains no demo products. Log in as the configured administrator, create categories/products, then adjust stock with a reason. New products always start with zero stock. The structural `Uncategorized` category supports older product requests that omit `categoryId`.

A pre-existing account with the demo email is never promoted from CUSTOMER to ADMIN. Provisioning runs only under the `dev` profile with `DEMO_ADMIN_ENABLED=true`. It does not reset an existing administrator's password.

### Keep Java in IntelliJ

Run infrastructure only:

```powershell
docker compose up -d postgres kafka redis
.\mvnw.cmd spring-boot:run
```

Alternatively run `CommerceflowApplication` in IntelliJ using JDK **21**, repository root as working directory, and VM option **`-Duser.timezone=UTC`**. Application properties import the project-local `.env`; use `SPRING_PROFILES_ACTIVE=dev` there to enable explicitly configured demo provisioning.

For the frontend:

```powershell
cd frontend
npm ci
npm run dev
```

Open **http://localhost:5173**. Vite proxies `/api` to port 8080. If the Compose API already occupies 8080, stop that project's `api` service before running Java locally. Never run two APIs on the same port.

UTC is required here because PostgreSQL rejected the JVM's `Asia/Calcutta` timezone. It is set in `.mvn/jvm.config`, Surefire, the Spring Boot Maven plugin and the API image. For a packaged JAR use:

```powershell
java -Duser.timezone=UTC -jar target/commerceflow-0.0.1-SNAPSHOT.jar
```

### Configuration

| Name | Purpose |
|---|---|
| `DB_PASSWORD` | Existing PostgreSQL password; generated only if missing |
| `JWT_SECRET` | Base64 encoding of at least 32 random bytes; stable across restarts |
| `DB_URL`, `DB_USER` | Local defaults target `localhost:5432/commerceflow`; Compose overrides container address |
| `SPRING_PROFILES_ACTIVE` | Optional `dev` profile |
| `DEMO_ADMIN_ENABLED`, `DEMO_ADMIN_EMAIL`, `DEMO_ADMIN_PASSWORD` | Explicit development-only admin setup |
| `CORS_ORIGINS` | Comma-separated exact origins; defaults to localhost ports 5173/8081 |
| `REDIS_HOST`, `REDIS_PORT`, `KAFKA_BOOTSTRAP_SERVERS` | Infrastructure addresses; Compose supplies internal hostnames |
| `CACHE_ENABLED`, `MESSAGING_ENABLED` | Local development switches, default true in application configuration |

Never print `docker compose config` without `--quiet` when sharing logs: resolved configuration can contain secrets. The helpers preserve existing keys, including intentionally blank keys; replace blank example secrets privately before starting.

## Architecture and reliability

```mermaid
flowchart LR
  UI[React frontend] --> API[Spring Security and REST]
  API --> Catalog[Catalogue / JPA]
  API --> Cart[Cart]
  API --> Checkout[Checkout and orders]
  Checkout --> Inventory[Inventory]
  Checkout --> Payment[Local payment simulator]
  Catalog --> DB[(PostgreSQL)]
  Cart --> DB
  Inventory --> DB
  Payment --> DB
  Checkout --> DB
  Checkout --> Outbox[Transactional outbox]
  Outbox --> DB
  Publisher[Async publisher] --> DB
  Publisher --> Kafka[Kafka]
  Kafka --> Consumer[Notification consumer]
  Consumer --> DB
  Catalog --> Redis[(Redis detail cache)]
```

Business packages live under `com.siva.commerceflow`: `auth`, `catalog`, `cart`, `inventory`, `order`, `payment`, `notification`, and `common`. There is one deployable Spring Boot application. JPA handles catalogue/accounts; Spring JdbcClient expresses PostgreSQL-specific commerce operations in the same Spring transaction manager. DTOs are returned, never entities.

**Checkout:** lock the authenticated customer's cart, then product rows in ascending ID order, then inventory rows in ascending ID order. Re-read authoritative prices and active status; reserve via conditional PostgreSQL updates; write immutable item snapshots, order/payment/stock history, outbox event and retry outcome. Successful mock payment commits stock and clears the cart. Failure releases stock and retains cart/history. Any unexpected exception or partial stock failure rolls the transaction back.

**Retries:** `Idempotency-Key` is mandatory (1–100 letters, digits, underscores or hyphens), unique per customer. The fingerprint covers the submitted `cartVersion` and `paymentOutcome`, not a fresh read of the cart. Replay lookup precedes current-cart checks. Identical requests return the original stored response and one logical order/payment—even after the cart is cleared or the order advances. A changed body under the same key gives 409. Lock waits time out after three seconds with a retriable 409 and `Retry-After: 2`. Rolled-back attempts leave no durable outcome and can retry. A failed-payment outcome is durable; use a new key for a new payment attempt.

**Cancellation:** only CONFIRMED orders can be cancelled by their owner; repeat cancellation does not restock twice. It records a simulated refund. Administrator transitions are CONFIRMED → PROCESSING → SHIPPED → DELIVERED. Processing closes the cancellation window.

**Events:** `order-confirmed.v1` / `payment-failed.v1` carry event/order/customer IDs, version, type and timestamp. The outbox survives restart. Publish-ACK/DB-completion crashes can duplicate messages; notification insertion itself is the atomic event-ID dedup marker. This is **at-least-once delivery**, not end-to-end exactly once. Consumer failures get three attempts then `commerceflow.orders.v1.DLT`; a failed DLT send does not discard the source record. Five failed producer attempts park the durable outbox row for explicit admin retry. No automatic DLT replay is claimed.

**Availability:** active sold-out products stay in the catalogue. Product and cart responses expose `availableQuantity` from PostgreSQL `inventory.on_hand - inventory.reserved`. Cards and product pages show stock badges; sold-out products cannot be added. Cart additions/increases lock and check current inventory, returning 409 with `Out of stock.` or `Only N left.` without changing the cart or its version. Existing quantities can still be reduced or removed when stock drops; setting the same quantity is a no-op. Carts do not reserve stock. Checkout retains its transactional stock check because another buyer can purchase the same units first.

**Cache:** product detail uses a 60-second Redis TTL, versioned keys, and eviction after commit. A small PostgreSQL active/version/availability query remains on each cache hit, preventing a failed eviction from exposing a deactivated product and replacing cached stock with current sellable quantity. Stock adjustments, sales and cancellations do not wait for the cache TTL. Hits avoid the full JPA read, not all SQL. Redis failures fall back to PostgreSQL. Overlapping reads may observe pre-update values; out-of-band SQL must advance `version` or product content can remain stale until TTL. Checkout never uses cached prices or inventory. Admin cache counters show observed hits/misses/errors; no performance percentage is claimed.

## API reference

Base path: `/api/v1`. JSON errors use `{status,message,fieldErrors}`; validation lists one message per field. Malformed input/invalid parameters: 400; unauthenticated: 401; forbidden: 403; missing or another customer's resource: 404; uniqueness/business/lock conflict: 409.

| Method/path | Access and request |
|---|---|
| GET `/health/welcome` | Public; original welcome response |
| POST `/auth/register` | Public: `email,password`; CUSTOMER only; returns token/session (201) |
| POST `/auth/login` | Public: `email,password`; returns 30-minute Bearer token/session |
| GET `/categories`, `/categories/{id}` | Public category list/detail |
| POST `/categories`; PUT `/categories/{id}` | ADMIN: `name,slug` |
| GET `/products` | Public active products; `search,categoryId,minPrice,maxPrice,page,size,sort` |
| GET `/products/{id}` | Public active product detail |
| POST `/products`; PUT `/products/{id}` | ADMIN: `name,sku,price,categoryId?`; POST returns 201 and Location |
| DELETE `/products/{id}` | ADMIN: deactivate (204), retains history |
| GET `/admin/products` | ADMIN: paginated products including inactive |
| GET `/cart` | Authenticated customer's cart/version/preview total |
| PUT `/cart/items/{productId}`; DELETE same | Own cart; PUT: `quantity` (1–99); additions/increases cannot exceed current availability (409); reductions/removal remain allowed; maximum 50 distinct products |
| GET `/admin/inventory/{productId}` | ADMIN stock counts |
| POST `/admin/inventory/{productId}/adjustments` | ADMIN: nonzero `delta` (±1,000,000), nonblank `reason` |
| POST `/checkout` | Authenticated: `cartVersion,paymentOutcome` (SUCCESS/FAILURE), Idempotency-Key header; order result (201/Location) |
| GET `/orders`, `/orders/{id}` | Own orders; paginated list and snapshot/history detail |
| POST `/orders/{id}/cancel` | Owner; cancellation rules above |
| GET `/admin/orders`, `/admin/orders/{id}` | ADMIN list/detail |
| PUT `/admin/orders/{id}/status` | ADMIN: `status` PROCESSING/SHIPPED/DELIVERED |
| GET `/notifications` | Own latest 100 simulated notifications |
| GET `/admin/outbox`; POST `/admin/outbox/{eventId}/retry` | ADMIN: latest 100 pending/parked events; explicit retry |
| GET `/admin/cache/stats` | ADMIN cache counters for this application process |

Pages use `{content,page,size,totalElements,totalPages}`, zero-based page 0–10,000, size 1–100. Product sorts: `id`, `price`, `-price`, `name`, `-createdAt`, with stable ID tie-breaks. This intentionally replaces the original unbounded product array. Existing product response fields `id,name,sku,price` remain; category/status/timestamps and `availableQuantity` are added. Names/SKUs are stripped; SKUs become uppercase and are unique in PostgreSQL.

Example public request:

```text
GET http://localhost:8080/api/v1/products?search=lamp&minPrice=100&page=0&size=12&sort=price
```

Example checkout (use the version returned by GET cart; keep the same key/body on retry):

```http
POST /api/v1/checkout
Authorization: Bearer <access-token>
Content-Type: application/json
Idempotency-Key: <new-uuid-for-this-checkout>

{"cartVersion":1,"paymentOutcome":"SUCCESS"}
```

## Database and operations

V1 has **not been edited**. Its applied Flyway checksum is `-1948444168`; `node scripts/check-migration.cjs -1948444168` verifies the local file. V2 adds categories/account/cart metadata; V3 adds commerce/outbox/notification tables, zero-stock initialization and immutable order-item protection. Hibernate validates the schema; Flyway owns changes and clean is disabled. Never edit applied migrations or run blind repair.

Compose retains `postgres_data` at `/var/lib/postgresql/data` and Kafka's `kafka_data`. Host ports bind to **127.0.0.1** only: PostgreSQL 5432, Kafka 9092, Redis **6380** (configurable through `REDIS_PORT`), API 8080, frontend 8081. Port 6380 avoids an existing local service on 6379; Redis still uses 6379 inside the Compose network. The original development PostgreSQL volume is retained. Redis is disposable cache storage.

`/actuator/health/liveness` checks application liveness; `/actuator/health/readiness` includes PostgreSQL. Redis/Kafka failure degrades optional work without rejecting authoritative checkout. The overall health endpoint may report Redis down. Health details are not public. Request IDs are validated/generated, echoed as `X-Request-ID`, and put into log MDC; SQL error detail logging is suppressed. Nginx supplies security headers and resolves API DNS after container recreation.

Use `docker compose stop` to pause the local stack without deleting volumes. **Do not use `down -v` on the development project.** Existing database passwords cannot be changed merely by changing `.env`; investigate authentication failures without deleting data.

## Verification

```powershell
.\mvnw.cmd -B -ntp verify
cd frontend
npm ci
npm run build
```

Backend tests start disposable PostgreSQL 17, Kafka 4.0.0 and Redis 7.4 containers. Docker is required; tests fail rather than silently skip. They do not clean or connect to the development database.

For full browser verification, from the root:

```powershell
.\scripts\init-verification.ps1
docker compose -p commerceflow-verify --env-file .local/verify.env -f compose.yaml -f compose.verify.yaml up -d --build --wait
cd frontend
npx playwright install chromium
npm test
```

If the browser CDN is unavailable and Edge is already installed on Windows: `$env:PLAYWRIGHT_CHANNEL='msedge'; npm test`. The verification stack uses separate volumes and ports **15432, 16379, 19092, 18080, 18081**. `.local` is ignored and contains generated test-only configuration/state; do not share it. The restart helper uses only this isolated stack: see the CI workflow's outage/restart sequence. `verify --retry-parked` explicitly exercises recovery after a long outage exhausted the five producer attempts.

The disposable stack can be removed with the same `-p commerceflow-verify --env-file .local/verify.env -f compose.yaml -f compose.verify.yaml` flags followed by `down -v`. Never substitute the development project.

## Security and scope limits

JWTs stay in frontend memory; refresh requires login. Only the customer-scoped checkout key/body is in sessionStorage. Tokens expire after 30 minutes; there is no refresh token, immediate revocation, email verification, password reset or login rate limiting. Unknown registration fields (including role) are rejected. BCrypt uses cost 12 and enforces the 72-byte input limit. Backend authorization protects every administrator mutation and enforces ownership.

Before public exposure add HTTPS, managed secret/key rotation, abuse controls, credential recovery/verification, monitoring/backups, and authenticated/encrypted infrastructure. Current Kafka/Redis are single-node local services and not an HA deployment. CORS is restricted but does not replace authentication.

The payment simulator has no remote side effects, so payment and stock can share one local database transaction. A real provider would require durable pending states, provider idempotency, signed webhook handling, reservation expiry and reconciliation. This project deliberately sends no real payments or email.

No taxes, shipping integration, product photos, promotions, multi-currency, refunds after fulfilment, general event-order guarantees, or automatic DLT replay are claimed. These are outside the implemented portfolio scope.
