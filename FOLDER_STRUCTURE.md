# Folder Structure - MediQ Backend

This project is the Spring Boot backend (a **modular monolith**) for **MediQ**, located in `MediQ-Backend`.

## Current Layout (what exists today)

```
MediQ-Backend/
├── .github/                       → CI workflow (ci.yml), Dependabot, PR and issue templates
├── .mvn/wrapper/                  → Maven wrapper configuration
├── nginx/default.conf             → Production entry point: TLS, /api/v1 → backend, /media → MinIO, / → frontend
├── src/main/java/com/mediq/
│   └── MediqBackendApplication.java → Application entry point
├── src/main/resources/
│   └── application.yml            → Configuration (reads .env; no default DB settings)
├── src/test/java/com/mediq/       → Tests (currently the context test)
├── .env.example                   → Template for local / production settings (copy to .env, git-ignored)
├── Dockerfile                     → Multi-stage build (JDK 21) and JRE 21 runtime as a non-root user
├── docker-compose.yml             → Dev services: PostgreSQL 16, Redis 7, MinIO, Mailpit
├── docker-compose.prod.yml        → Production stack: Nginx, frontend, backend, PostgreSQL, Redis, MinIO
├── pom.xml                        → Maven build descriptor (Spring Boot 4.1.x, Java 21, JaCoCo)
├── AGENTS.md / CONTRIBUTING.md / FOLDER_STRUCTURE.md / ERROR_CODES.md
└── agent-docs/                    → code_conventions.md, testing.md
```

## Target Layout (built in Phase 5)

Source: `MediQ-Docs/Architecture-And-Database-Design/02-Component-Diagram/Component-Diagram.md`. **Package-by-feature**: each module owns its controller, service, repository and entity.

```
src/main/java/com/mediq/
├── common/                  → Layer 0: shared, depends on no module
│   ├── api/                 →   GlobalExceptionHandler, ErrorResponse, Pagination, AppException
│   ├── storage/             →   StorageAdapter (interface) + MinioStorageAdapter
│   └── mail/                →   MailAdapter (interface) + SmtpMailAdapter, EmailOutboxService
├── security/                → Layer 1: JwtAuthenticationFilter, TokenRevocationStore (Redis),
│                              PermissionEvaluator, OwnershipChecker (interface), SecurityConfig
├── audit/                   → Layer 1: AuditLogService (append-only audit_logs)
├── notification/            → Layer 1: NotificationService (create, read, mark as read)
├── user/                    → Layer 2: Account, profile, avatar, account deletion
├── auth/                    → Layer 3: register, login, 2FA TOTP, Passkey, token rotation, password flows
├── verification/            → Layer 3: doctor verification (user and admin controllers, DVService)
├── content/                 → Layer 3: Question, Article, Tag, Revision, Image, global search (FTS)
├── social/                  → Layer 4: Comment, Vote, Bookmark
├── moderation/              → Layer 5: Report, resolve (cascade delete), suspend, tag management, dashboard
└── job/                     → Layer 6: four scheduled jobs + ShedLock
```

Inside each feature module use the same sub-packages:

```
<module>/
├── <Name>Controller.java    → REST controller (@RestController), routing and validation only
├── <Name>Service.java       → Public service interface used by other modules
├── internal/ (or impl/)     → Service implementation, mappers, helpers (not used by other modules)
├── <Name>Repository.java    → Spring Data JPA repository (explicit deleted_at filtering)
├── entity/                  → JPA entities mapped to tables of this module
├── dto/                     → Request / response records for this module
└── <Name>ErrorCode.java     → Error codes of this module (documented in ERROR_CODES.md)
```

Rule of thumb: a module is called through its public service only, never through its repository or entity.

```
src/main/resources/
├── application.yml          → Configuration properties
└── db/migration/            → Flyway SQL migrations: V1__init.sql (from schema.sql), V2__..., ...

src/test/java/com/mediq/     → Mirrors the main packages (see agent-docs/testing.md)
```

## Where Things Come From

| Need | Look here |
| :--- | :--- |
| Table, column, constraint, enum | `MediQ-Docs/Architecture-And-Database-Design/03-Database/` (`sql/schema.sql`) |
| Endpoint shape, request / response | `MediQ-Docs/Architecture-And-Database-Design/04-API-Specification/openapi.yaml` |
| Business rules and limits | `MediQ-Docs/Requirements-Specification/` (BR-xx, NFR-xx) |
| Flow of one use case | `MediQ-Docs/System-Analysis-And-Design/04-Sequence-Diagrams/` |
| State transitions | `MediQ-Docs/System-Analysis-And-Design/05-State-Diagrams/` |
