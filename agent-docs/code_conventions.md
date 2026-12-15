# Code Conventions - MediQ Backend

Coding standards, architecture rules and naming conventions for the **MediQ** Spring Boot backend. Design background lives in `MediQ-Docs` (ADR-001, Component Diagram, Database Conventions).

---

## 1. Architecture: Modules, Layers, Dependencies

MediQ is a **modular monolith organised by feature** (`com.mediq.<module>`), not by global technical layer. Inside a module the usual layers apply:

```
Controller (HTTP, validation, role checks)
      ↓
Service (business rules, transactions)
      ↓
Repository (Spring Data JPA, explicit SQL filters)
      ↓
PostgreSQL
```

### Layer Responsibilities
- **Controller**: routing, `@Valid`, `@PreAuthorize`, status codes. No business logic, no repository calls, no `@Transactional`. Accepts and returns **DTOs only**.
- **Service**: business rules, cross-entity validation, state transitions (for example `PENDING → APPROVED`), `@Transactional`, calls to adapters, `AuditLogService` and `NotificationService`.
- **Repository**: persistence and queries only. Soft-delete filtering is written explicitly (see section 6).
- **Entity**: JPA mapping of one table. Keep state encapsulated; no business workflow inside entities.
- **DTO**: Java `record` for requests and responses.

### Module Dependency Rules (NFR-09.1)
Allowed direction, from the Component Diagram:

```
common → {security, audit, notification} → user → {auth, verification, content} → social → moderation → job
```

1. A module may call only modules to its **left**. Never create a cycle.
2. Call another module **only through its public service interface**. Never import its repository or entity.
3. If a lower module needs behaviour owned by a higher one, the lower module defines an **interface** and the higher module implements it (example: `security.OwnershipChecker` implemented by `content` and `social`).
4. `common` knows no module. Infrastructure interfaces (`StorageAdapter`, `MailAdapter`) live in `common`.
5. Multi-entity business operations run in **one transaction** opened by the highest-layer service (for example `moderation` resolving a report calls `content` and `social` inside one `@Transactional`).

There is no automated architecture test; reviewers enforce these rules in PRs.

---

## 2. Naming Conventions

| Item | Convention | Example |
| :--- | :--- | :--- |
| Package | lowercase | `com.mediq.verification` |
| Controller | `<Feature>Controller` | `AdminVerificationController` |
| Service interface | `<Feature>Service` | `VerificationService` |
| Service implementation | `<Feature>ServiceImpl` | `VerificationServiceImpl` |
| Repository | `<Entity>Repository` | `QuestionRepository` |
| Entity | PascalCase singular noun | `Account`, `Question`, `DoctorVerification` |
| Request DTO | `<Action><Thing>Request` | `SubmitVerificationRequest` |
| Response DTO | `<Thing>Response` or `<Thing>Summary` | `QuestionResponse`, `AuthorSummary` |
| Error code enum | `<Module>ErrorCode` | `VerificationErrorCode` |
| Constants | `UPPER_SNAKE_CASE` | `MAX_IMAGES_PER_QUESTION` |
| Enum values | `UPPER_SNAKE_CASE`, equal to SRS section 1.3 and the DB `CHECK` | `PENDING`, `VERIFIED_DOCTOR` |
| Test class | `<Class>Test` / `<Feature>IntegrationTest` | `VerificationServiceTest` |

Do not compare against role or status string literals (`"ADMIN"`); use the enums. Do not declare enums or constants inside DTOs or service classes when other classes need them.

---

## 3. REST API Design (contract-first)

- `openapi.yaml` in `MediQ-Docs` is the single source of truth (ADR-001 #21). Match its paths, field names, status codes and error codes exactly.
- Every endpoint lives under `/api/v1`. The prefix is added automatically (`common.api.ApiWebConfig`) to `@RestController` classes in `com.mediq`, so **mappings must not repeat it**: write `@RequestMapping("/questions")`.
- Plural nouns in kebab-case: `/questions`, `/admin/verification-requests/{requestId}/approve`.
- JSON fields are `camelCase`; DB columns are `snake_case`. Enums keep `UPPER_SNAKE_CASE`.
- Time values are `Instant`, serialized as ISO 8601 UTC ending in `Z` (ADR #9); fractional seconds are allowed. The client formats them to GMT+7.
- Validation: `@Valid` on every `@RequestBody`; constraints on DTO fields (`@NotBlank`, `@Size`, `@Pattern`, ...). Limits come from NFR-06.13.
- Authorization: `@PreAuthorize` for role (`NORMAL_USER`, `VERIFIED_DOCTOR`, `ADMIN`; wrong role → `ROLE_NOT_ALLOWED`), and the ownership check for edit / delete (`NOT_OWNER`). Admin cannot create or interact with content (BR-03).

### Input Trimming

Every incoming string (JSON body, query, path, form) is stripped of surrounding whitespace **before** validation (SRS 3.1.3.1, NFR-06.3). Do not trim again in services.

**Passwords are trimmed too**, on every endpoint including login, so a password is always checked in the same form it was stored. A password made only of spaces is rejected by `@NotBlank`.

Trimming applies to HTTP input only; the application's `JsonMapper` bean does not trim.

### Success Responses

**No envelope** (`{success, data}`): return the DTO itself; the HTTP status says whether it worked. Errors use the envelope in `ERROR_CODES.md`.

| Case | Status | Controller returns |
| :--- | :---: | :--- |
| Read, update, action with a result | 200 | the DTO |
| Create | 201 | `ResponseEntity.status(HttpStatus.CREATED).body(dto)` (the contract uses no `Location` header) |
| Nothing to return (delete, logout, change password) | 204 | `ResponseEntity.noContent().build()` |
| Contract says `MessageResponse` | 200 | `new MessageResponse("...")` *(currently only the 4 `auth.yaml` flows: `verify-email`, `resend-verification`, `forgot-password`, `reset-password`)* |

- A field without a value is sent as `null`, never omitted; an empty collection is `[]`. Do not set `NON_NULL` / `NON_EMPTY` inclusion.
- A success body carries no `message` unless the contract declares one.
- **Do not reuse `common.api.MessageResponse` outside contracts that explicitly declare `MessageResponse`**: other modules must return `204 No Content` when no body is needed (e.g. deletes), their own domain `record` DTOs for creates/updates/actions, `PaginationResponse` / `CursorPaginationResponse` for lists, and throw `AppException` (`ErrorResponse`) for errors.

### Lists

Max `size` is 20; no list endpoint may return an unbounded result (NFR-01.3). The shared classes for these two shapes are **not built yet**.

| Kind | Used for | Body |
| :--- | :--- | :--- |
| Offset (`page` from 1, `size`) | Admin lists, search, tags, revision and verification history | `{ "items": [], "page": 1, "size": 20, "totalItems": 85, "totalPages": 5 }` |
| Cursor (`cursor`, `size`), ordered by `(createdAt, id)` | Feeds, comments, notifications, bookmarks | `{ "items": [], "size": 20, "nextCursor": "…", "hasMore": true, "totalItems": null }` |

`size` defaults to 20 and is the requested size. A `page` beyond `totalPages` returns `items: []`. A `size` outside 1–20 or a bad cursor returns `422 VALIDATION_FAILED`.

---

## 4. Service & Transaction Management

- Use `@Transactional` for writes and `@Transactional(readOnly = true)` for reads, on **services** only.
- **Fail early**: validate preconditions at the top of the method and throw `AppException` with a code from `ERROR_CODES.md`.
- State machines (account, content, verification, report, image, notification, vote) are enforced in the service, not trusted from the client. See `MediQ-Docs/.../05-State-Diagrams`.
- No slow external calls inside a transaction. Email goes through the `email_outbox` table (written in the same transaction, sent by a job). Object-storage writes use compensating deletes if the database step fails (NFR-10.6).
- Every admin action writes an audit row through `AuditLogService` in the same transaction.
- Comments, replies, verification decisions and manual report transitions create notifications inside the business transaction. For owner deletions and admin content removals, the deletion, report closures and audit entries commit together. After commit, each individual notification runs in its own REQUIRES_NEW transaction. A failed delivery leaves the other recipients eligible for delivery, including recipients of the same target. For admin removals the publisher uses `ReportsResolvedByDeletion.adminRemoved(...)` once for the root and once for each cascaded comment with open reports. A delivery failure logs only the target ID. [PR #58 decision](https://github.com/Team12-SE214-R11/MediQ-Backend/pull/58#issuecomment-7723099405)

### Notification events (FR-09, BR-19)

| Event | Notification and recipient | `event_id` |
| --- | --- | --- |
| Comment on a question or article | `COMMENT_ON_QUESTION` or `COMMENT_ON_ARTICLE` to the root author | New comment ID |
| Reply | `COMMENT_REPLY` (stored as `REPLY_TO_COMMENT`) to the immediate parent author | New reply ID |
| Doctor verification decision | `VERIFICATION_APPROVED`, `VERIFICATION_REJECTED` or `VERIFICATION_REVOKED` to the applicant | Verification history entry ID |
| Report submitted | `REPORT_CREATED` to the reporter as a system acknowledgement | Report ID |
| Admin resolves, rejects or reopens a report | `REPORT_RESOLVED`, `REPORT_REJECTED` or `REPORT_REOPENED` to the reporter. Resolution also sends `REPORT_AGAINST_YOU_RESOLVED` to the reported party | Report ID for terminal resolution. For each rejection or reopening, reuse the persisted ID returned by the transition’s audit write |
| Author deletes reported content or admin removes it | `REPORT_RESOLVED` to each reporter and one `REPORT_AGAINST_YOU_RESOLVED` to the content owner | Report ID for each reporter, content ID for the owner |

The unique key is `(event_id, recipient_id, type)`. A new rejection after reopening has its own event ID. `RESOLVED` is terminal under BR-20. Both resolution paths store `actor_id = NULL` for the reported party. Votes and self-interactions generate no notification. [MediQ SRS (Markdown)](https://github.com/Team12-SE214-R11/MediQ-Docs/blob/main/Requirements-Specification/Tai-lieu-dac-ta-yeu-cau.md)

---

## 5. DTOs & Mapping

- **Never return JPA entities** from controllers. Doing so risks lazy-loading errors, serialization cycles and leaking columns.
- Use `record` DTOs:
  ```java
  public record CreateQuestionRequest(
      @NotBlank @Size(max = 300) String title,
      @NotBlank String body,
      @Size(max = 5) List<UUID> imageIds,
      @Size(max = 5) List<UUID> tagIds
  ) {}
  ```
- **Never expose** `password_hash`, `totp_secret`, `token_hash`, passkey `public_key`, license `object_key`, `ip_address` or MinIO object keys. Return URLs through the media gateway only (NFR-04.12).
- Derived values are computed on read, not stored: Doctor Badge (`verifiedDoctor`), years of experience, reply and comment counts. The exception is the denormalised `score` kept in the same transaction as the vote.
- Keep mapping in small mapper classes next to the DTOs.

---

## 6. Database & JPA Rules

Full rules: `MediQ-Docs/.../03-Database/00-Conventions-And-ERD-Overview.md`.

- **Schema is owned by Flyway** (`db/migration/V<n>__<description>.sql`, plain SQL). `spring.jpa.hibernate.ddl-auto=validate`. Never edit a migration that was merged; add a new one.
- Primary keys are `UUID` generated by the database (`gen_random_uuid()`).
- Timestamps are `TIMESTAMPTZ` in UTC; use `Instant` in Java. `updated_at` is set by a DB trigger, not by the application.
- Enums are stored as `VARCHAR` with a `CHECK`; map with `@Enumerated(EnumType.STRING)`.
- **Soft delete is explicit**: add `WHERE deleted_at IS NULL` to repository queries. Do not use `@SQLRestriction` / `@Where`. Admin queries may read deleted rows on purpose.
- **Polymorphic references** use `<prefix>_type` + `<prefix>_id` with no foreign key (`target_type/target_id`, `owner_type/owner_id`, ...). The service validates the target.
- **Content is three tables** (`questions`, `articles`, `comments`); do not use JPA `@Inheritance`.
- Append-only tables (`audit_logs`, `revisions`, `verification_history_entries`) are never updated or deleted by code.
- Every foreign key has an index. Feeds use keyset `(created_at DESC, id DESC)` queries for cursors.
- Full-text search uses the generated `tsvector` columns and `fn_unaccent_immutable`; keep the query in the repository.

---

## 7. Exception Handling

- Throw `AppException(<Module>ErrorCode.X)` (optionally with `details`). All errors are formatted by `common.api.GlobalExceptionHandler` into the envelope in `ERROR_CODES.md`.
- Bean Validation failures map to `422 VALIDATION_FAILED` with `errors[]`; unreadable JSON maps to `400 MALFORMED_REQUEST`.
- Never include SQL, stack traces or class names in a response. Log the cause server-side.
- Login errors must not reveal whether an email exists (`INVALID_CREDENTIALS` for both cases).

---

## 8. Security, Privacy & Configuration

- **Passwords**: store only a strong hash (NFR-04.1). Policy 8–64 chars with lower, upper, digit, special (NFR-04.2).
- **Tokens**: access token 15 min kept in client memory; refresh token 7 days in an `HttpOnly; Secure; SameSite=Strict` cookie, rotated on each use. Reuse of a rotated token revokes the chain. Endpoints that use the cookie check `Origin` / `Referer` (CSRF).
- **Instant revocation** (NFR-04.6): `JwtAuthenticationFilter` checks the Redis blacklist (`revoked_account:{accountId}`, JTI) after signature validation → `401 TOKEN_REVOKED`.
- **Uploads**: verify MIME type and magic bytes with Apache Tika, never trust the extension (NFR-04.11); max 10 MB per image; license images go only to the private bucket.
- **Secrets**: never hard-code credentials (NFR-04.10). Read them from environment variables defined in `.env.example`. Do not commit `.env`.
- **Logging**: never log passwords, tokens, TOTP secrets, reset or verification tokens, full email addresses or license image content. Log ids: `log.info("Approved verification {} by admin {}", verificationId, adminId);`.
- **Config files** use the `.yml` extension (`application.yml`, `docker-compose.yml`).
- **Synthetic data only** in tests, seeds and docs.

---

## 9. General Java Style

- Java 21: use `record`, `switch` expressions, `var` for obvious local types, text blocks for SQL.
- Prefer constructor injection (a single constructor needs no `@Autowired`); fields are `final`.
- Keep methods short and named for the business action (`approve`, `resolveReport`).
- Comment the **why** (a business rule id such as `BR-11`, a trade-off), not the what.
- Remove unused imports and dead code before opening a PR.
