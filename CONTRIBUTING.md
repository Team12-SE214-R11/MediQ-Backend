# Contributing Guide

## Code of Conduct

Be respectful, professional, and constructive in all discussions, reviews, and issue threads. Keep feedback focused on the code and design, avoid personal attacks, and help create a welcoming environment for every team member.

## How to Report a Bug

Open an issue with the **Bug report** template (`.github/ISSUE_TEMPLATE`). Include:
- HTTP method, endpoint URI, relevant headers and request body.
- Expected status code and response vs. actual output.
- Relevant application logs or stack traces. Remove tokens, passwords, TOTP secrets, email addresses and any other personal data first.
- Environment details (Java version, OS, local run or Docker Compose).

## Local Development Setup

1. **Prerequisites**:
   - **Java 21** (LTS). Verify with `java -version`.
   - The Maven Wrapper (`./mvnw` / `mvnw.cmd`) is included; no separate Maven install is needed.
   - **Docker** and **Docker Compose** for PostgreSQL, Redis, MinIO and Mailpit.
2. Create your local configuration (`.env` is git-ignored):
   ```bash
   cp .env.example .env     # Windows PowerShell: Copy-Item .env.example .env
   ```
   Change the passwords if you like. The same `.env` is read by Docker Compose and by Spring Boot.
3. Start the auxiliary services and wait until they are healthy:
   ```bash
   docker compose up -d --wait
   ```
   | Service | Host port | Purpose |
   | :--- | :---: | :--- |
   | PostgreSQL 16 | 5432 | Main database |
   | Redis 7 | 6379 | Token blacklist |
   | MinIO | 9000 / 9001 | Object storage API / console |
   | Mailpit | 1025 / 8025 | Dev SMTP catcher / web UI |
4. Build and run all tests (the tests connect to the real services above):
   ```bash
   ./mvnw -B -ntp verify
   ```
5. Run the application (default port `8080`):
   ```bash
   ./mvnw spring-boot:run
   ```
6. Stop the services when done: `docker compose down` (add `-v` to also delete the data volumes).

To try the production stack (Nginx + TLS) locally, see `MediQ-Docs/.../01-Architecture/Deployment-And-Environments.md` section 3.

## Branching Strategy & Git Workflow

This project is built by a team. We follow ADR-001 section 3.3.

### 1. Branch Hierarchy
- **`main`**: default integration branch. Direct commits are forbidden; changes arrive by PR only.
- **`production`**: stable, accepted releases. Updated only by a PR from `main`.
- **`ph5/<short-topic>`**: work branches created from `main` (for example `ph5/auth-login`). Use `ph4/<short-topic>` for design-phase work and `fix/<short-topic>` for bug fixes.

### 2. Workflow Steps
1. **Sync with main**:
   ```bash
   git checkout main
   git pull origin main
   ```
2. **Create your branch**:
   ```bash
   git checkout -b ph5/<short-topic>
   ```
3. **Commit your work** following the commit convention below.
4. **Push and open a PR** targeting `main`.
5. **Release**: once `main` is validated, a release PR merges `main` into `production`.

---

## Commit Format (Scope-Based)

`<type>(<scope>): <short summary in imperative mood>`

### Allowed Types:
- `feat`: A new feature or endpoint
- `fix`: A bug fix
- `refactor`: Code change that neither fixes a bug nor adds a feature
- `style`: Formatting only
- `perf`: Performance improvement (query, index)
- `chore`: Dependencies, tooling, Docker, CI
- `docs`: Documentation only
- `test`: Adding or updating tests

### Common Scopes:
- **Modules**: `auth`, `user`, `verification`, `content`, `social`, `notification`, `moderation`, `audit`, `job`, `security`, `common`
- **Cross-cutting**: `db` (migrations), `api` (contract changes), `config`, `docker`, `ci`, `deps`

### Examples:
- `feat(auth): add TOTP login verification`
- `fix(content): filter soft-deleted comments in feed query`
- `refactor(moderation): extract cascade delete into a service method`
- `chore(deps): bump spring boot to 4.1.2`
- `test(verification): cover resubmission after rejection`

Keep individual commits small, focused, and descriptive.

---

## Pull Request (PR) Convention

### 1. PR Title Format
`<type>(<scope>): <short description in imperative mood>`, for example `feat(verification): implement submit verification API`.

### 2. PR Target Branch Rule
- Feature and fix PRs target **`main`**.
- Only release PRs from `main` target **`production`**.

### 3. PR Description
Use `.github/pull_request_template.md`: description, type of change, how it was tested, checklist, and `Closes #<issue>`.

Also confirm, when relevant:
- The change follows `openapi.yaml`; if the contract had to change, the `MediQ-Docs` PR is linked.
- New error codes are added to `ERROR_CODES.md` in the same PR.
- New tables or columns come with a Flyway migration (`V<n>__<description>.sql`).
- No secrets, tokens or personal data are committed or logged.

### 4. PR Guidelines & Review Policy
- **Atomic PRs**: one responsibility per PR (*một PR chỉ giải quyết một mục tiêu*).
- **Pre-flight**: `./mvnw -B -ntp verify` passes locally. CI runs the same command and must be green before merge.
- **Dependency direction**: new cross-module calls must respect the Component Diagram. There is no automated check (no ArchUnit), so reviewers verify it.
- **Review**: at least one peer approval before merging into `main`.
- **Merge Strategy**: **Squash and Merge** (or Rebase and Merge) to keep history linear.

---

## Code Style, Architecture, and Testing Requirements

- **Layered, package-by-feature architecture**: Controller → Service → Repository inside each module; modules depend one way only. Details in `agent-docs/code_conventions.md`.
- **DTOs & Entity Protection**: use Java `record` DTOs; never expose JPA entities from controllers.
- **Response Shapes (SRS 3.1.4)**: return domain DTOs directly without a `{success, data}` wrapper, use `204 No Content` when there is no payload (e.g. deletes), use `PaginationResponse` / `CursorPaginationResponse` for lists, and only use `common.api.MessageResponse` when the OpenAPI contract explicitly specifies it (currently only 4 endpoints in `auth.yaml`).
- **Validation**: `jakarta.validation` on every request DTO, limits per NFR-06.13.
- **Centralized errors**: throw `AppException` with a code listed in `ERROR_CODES.md`; `GlobalExceptionHandler` formats the response.
- **Privacy & security**: no real personal data, no credentials in code (NFR-04.10), no sensitive values in logs.
- **Testing**: add unit tests for service logic and API tests for endpoints with the change; see `agent-docs/testing.md`. All tests must pass with `./mvnw -B -ntp verify`.
