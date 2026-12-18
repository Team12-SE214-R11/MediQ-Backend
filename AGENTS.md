# AGENTS.md

## WHY

This repository is the backend service for **MediQ** — a medical Q&A social network (*mạng xã hội Hỏi & Đáp Y tế*) built for the SE214 course (Team 12). Source of truth for requirements and design: the `MediQ-Docs` repository (SRS, ADR-001, Component Diagram, Database Design, OpenAPI contract).

> **Core Mission:** Normal users ask medical questions and read articles; **Verified Doctors** (hồ sơ được Admin xác minh) answer and publish articles with a trusted **Doctor Badge**; **Admins** verify doctors, moderate reported content and audit sensitive actions.

### Core Goals:
- **Trustworthy Medical Content (*Nội dung y khoa đáng tin cậy*)**: Questions, Articles (with revision history), Comments, Votes and Bookmarks, with a Doctor Badge computed from the verification state (BR-05).
- **Doctor Verification (*Xác minh bác sĩ*)**: Submit license documents, Admin approve / reject / revoke, resubmission, and purge of license images after the retention window (BR-33).
- **Strong Authentication (*Xác thực mạnh*)**: Email + password, 2FA TOTP, Passkey (WebAuthn / FIDO2), JWT access token + rotating refresh token, instant revocation when an account is suspended (NFR-04.6).
- **Moderation & Auditability (*Kiểm duyệt & Truy vết*)**: Report workflow, cascading soft delete in one transaction (SD-ADM-02), account suspension, immutable audit log (NFR-07).
- **Data Integrity & Privacy**: ACID business operations, strict boundary validation, no secrets in source (NFR-04.10), no personal data in logs.
- **Small, Reliable Footprint**: Modular monolith designed for 20–50 concurrent users (NFR-02), deployed with Docker Compose behind Nginx.

---

## Tech Stack

Decided in `MediQ-Docs/Architecture-And-Database-Design/01-Architecture/ADR-001-Tech-Stack.md` (21 accepted decisions). Do not deviate without a new ADR.

- **Language & Runtime**: Java 21 (LTS). *(ADR #2 lowered it from 25 for library compatibility.)*
- **Framework**: Spring Boot 4.1.x (Spring Web MVC, Spring Data JPA, Bean Validation).
- **Database**: PostgreSQL 16, UUID v4 primary keys (`gen_random_uuid()`), `TIMESTAMPTZ` in UTC, native full-text search (`simple` + `unaccent` + GIN + `pg_trgm`).
- **Migrations**: Flyway, SQL-first (`V1__init.sql` from `schema.sql`); Hibernate runs with `ddl-auto: validate` only.
- **Cache / Revocation**: Redis 7 token blacklist (`revoked_account:{accountId}`, JTI blacklist).
- **Object Storage**: MinIO (`io.minio:minio`), three image variants (`original`, `display`, `thumbnail`), magic-byte check with Apache Tika.
- **Security**: Spring Security + `spring-security-oauth2-resource-server` (Nimbus JWT), `com.yubico:webauthn-server-core` for Passkey.
- **Email**: Gmail SMTP in production, Mailpit in dev, sent through the `email_outbox` table (outbox pattern).
- **Jobs**: Spring `@Scheduled` + ShedLock (lock table in PostgreSQL).
- **API Contract**: Contract-first OpenAPI 3.1 (`MediQ-Docs/.../04-API-Specification/openapi.yaml`).
- **Build & Quality**: Apache Maven (`./mvnw`), JaCoCo coverage report, GitHub Actions CI (no CD yet).
- **Containerization**: Docker & Docker Compose (`docker-compose.yml` for dev services, `docker-compose.prod.yml` for production), Nginx as the single entry point.

> **Current state**: all six sub-systems below are implemented and expose the 84 operations of the OpenAPI contract, on Flyway migrations `V1` (schema) and `V2` (indexes). Sample data lives in `db/seed` and loads only with the `dev` profile. Production starts empty; create the Admin as described in `README.md`.

---

## WHAT

AI agents and backend developers working on this service should focus on the six business sub-systems (SRS section 3.2). Each maps to a module under `com.mediq`.

### 1. Authentication & Sessions — `auth`, `security`
- Register, verify email (24 h link), login, 2FA TOTP, Passkey login/registration (max 10 per account), token refresh with rotation, logout, change / reset password (10 min link, single use).
- Brute-force lock: 5 failed logins lock the account for 15 minutes (`ACCOUNT_LOCKED`, HTTP 423).
- Access token 15 min, refresh token 7 days in an `HttpOnly; Secure; SameSite=Strict` cookie.

### 2. User Management — `user`
- Account (role `NORMAL_USER` / `VERIFIED_DOCTOR` / `ADMIN`, status `ACTIVE` / `SUSPENDED` / `DELETED`), profile, avatar, account deletion (BR-27), username/email reuse after deletion (BR-25).

### 3. Doctor Verification — `verification`
- Submit, resubmit, update, approve, reject, revoke, undo rejection; verification history; private license images in the `mediq-private` bucket.

### 4. Content & Social — `content`, `social`
- Questions, Articles + revisions, Tags (specialties), Images (PENDING → CONFIRMED → DETACHED, or ORPHANED / SOFT_DELETED), Comments (reply threads), Votes, Bookmarks, global search (FTS).

### 5. Notifications — `notification`
- Created inside the transaction of the triggering action; the client polls `GET /api/v1/notifications/unread-count` every 30–60 s (no WebSocket).

### 6. Administration & Moderation — `moderation`, `audit`, `job`
- Reports (PENDING → REVIEWING → RESOLVED / REJECTED), resolve with cascade delete, suspend / unsuspend, Tag management, dashboard, immutable `audit_logs`.
- Four scheduled jobs: orphan-image cleanup, license-image purge, auto-unsuspend, email outbox sender.

### 7. System Health & Operations
- Actuator `/actuator/health` is exposed and public. The backend container healthcheck in the compose files still only checks that port 8080 accepts connections (Deployment doc section 7).

---

## HOW

### 1. Architectural Guidelines & Source Layout
**Package-by-feature**, one-directional dependencies (see `Component-Diagram.md`). Base package: `com.mediq`.

```
common → {security, audit, notification} → user → {auth, verification, content} → social → moderation → job
```

A module may only call modules to its left. When a lower layer needs something from a higher one, the lower layer defines an interface and the higher layer implements it (for example `security.OwnershipChecker` is implemented in `content` and `social`). Never reach into another module's repository or entity; call its public service. See `FOLDER_STRUCTURE.md` for the full tree and `agent-docs/code_conventions.md` for the rules.

### 2. Backend Principles & Defensive Coding
- **Contract-first**: `openapi.yaml` is the single source of truth. Change the contract (in `MediQ-Docs`) before changing an endpoint's shape.
- **Strict Boundary Validation**: validate every request body with `jakarta.validation`; limits come from NFR-06.13. Reject blank-after-trim text (NFR-06.3). Field errors return `422 VALIDATION_FAILED` with `errors[]`.
- **Explicit soft delete**: filter `WHERE deleted_at IS NULL` in repositories. Do **not** use `@SQLRestriction` / `@Where` (ADR #5). Soft-deleted content never comes back (BR-11).
- **Entity Protection**: never return JPA entities from controllers; use `record` DTOs. Sensitive columns (`password_hash`, `totp_secret`, `token_hash`, `public_key`, license `object_key`, `ip_address`) never appear in a DTO.
- **Transactions**: multi-entity operations (cascade delete, doctor approval + role grant + notification) run in **one** `@Transactional` opened by the highest-layer service.
- **Audit**: every admin action (suspend, resolve report, verification decision, tag change) writes an `audit_logs` row; the table is append-only (DB trigger + `INSERT, SELECT` grant only).
- **Safe Error Responses**: use the central `GlobalExceptionHandler` and the codes in `ERROR_CODES.md`. Never leak SQL, stack traces or internal paths. Login failures use one generic message (no account enumeration).
- **Secrets & Config**: no hard-coded credentials (NFR-04.10). Configuration comes from `.env` / environment variables; `application.yml` has no defaults for database settings so a missing variable fails fast. Config files use the `.yml` extension.
- **Zero Real Personal Data**: use synthetic data only in tests, fixtures and docs. Never log passwords, tokens, TOTP secrets, license images or full email addresses.

### 3. Git Workflow, Commits, and PRs
- **Branch Hierarchy** (ADR-001 section 3.3):
  - `main`: default integration branch. Direct commits are forbidden; changes arrive by PR with green CI and at least one review.
  - `production`: stable, accepted releases. Updated only by a PR from `main`.
  - `ph5/<short-topic>` (or `ph4/<short-topic>` for design work): work branches created from `main`, for example `ph5/auth-login`.
- **Commit Format (Scope-based)**: `<type>(<scope>): <short description in imperative mood>`, for example `feat(auth): add TOTP verification endpoint`.
- **Pull Request**: same `<type>(<scope>): <description>` title, target `main`, link the issue with `Closes #<issue>`. Follow `.github/pull_request_template.md`.

### 4. Verification & Operational Commands

```bash
# Start dev services (PostgreSQL, Redis, MinIO, Mailpit); needs .env copied from .env.example
docker compose up -d --wait

# Compile, run all tests and build the JaCoCo report (this is what CI runs)
./mvnw -B -ntp verify

# Run the application locally (reads .env)
./mvnw spring-boot:run

# Stop dev services
docker compose down
```

Windows PowerShell uses `.\mvnw.cmd` instead of `./mvnw`.

---

## Progressive Disclosure

Read further documentation only when relevant to your current subtask:
- `FOLDER_STRUCTURE.md`: Current and target folder layout.
- `ERROR_CODES.md`: Error envelope and every business error code (read before adding or throwing an error).
- `agent-docs/code_conventions.md`: Layering rules, naming, DTO and transaction rules, security and privacy rules.
- `agent-docs/testing.md`: Test types, how tests use the compose services, commands.
- `CONTRIBUTING.md`: Setup, branching, commit and PR rules.
- `MediQ-Docs`: SRS, ADR-001, Component Diagram, Database Design (`03-Database`), OpenAPI (`04-API-Specification`), sequence / state diagrams.
