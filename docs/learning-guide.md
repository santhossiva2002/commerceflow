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

## Later chapters

Cart/stock/checkout, idempotency, outbox/notifications, cache, frontend flows and the five-minute demo will be documented as their actual implementations are completed.
