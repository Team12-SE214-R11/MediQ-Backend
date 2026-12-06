# Testing Guide - MediQ Backend

Testing strategy, tools and practices for the **MediQ** backend. Requirements: NFR-09.2 (tests run in CI), NFR-01 (performance), NFR-04 (security).

---

## 1. Test Types

```
        /   API / Integration   \     (@SpringBootTest + real PostgreSQL / Redis from docker compose)
       /    Controller Slices    \    (@WebMvcTest: routing, JSON, validation, role rules)
      /        Unit Tests         \   (JUnit 5 + Mockito: services, utilities)
```

| Type | Where | Tool | Needs services | Purpose |
| :--- | :--- | :--- | :---: | :--- |
| **Unit** | `src/test/java/com/mediq/<module>/**` | JUnit 5 + Mockito + AssertJ | No | Business rules, state transitions, validation in isolation |
| **Controller slice** | same package as the controller | `@WebMvcTest` + MockMvc | No | Status codes, JSON shape, `@Valid`, who gets 401 / 403 |
| **Repository slice** | `src/test/java/com/mediq/integration/**` | `@DataJpaTest` + Testcontainers PostgreSQL 16 | Docker | Flyway migrations, entity mapping and repository queries |
| **Integration** | `src/test/java/com/mediq/integration/**` | `@SpringBootTest` | **Yes** | Whole flows against the real database and Redis (constraints, triggers, migrations) |

A test that starts the whole application is an integration test and goes under `integration/`, never next to controller slice tests.

---

## 2. Core Libraries

- JUnit 5 Jupiter, Mockito, AssertJ (`assertThat`), Spring MockMvc: all from the Spring Boot test starters already in `pom.xml` (`*-test` starters).
- JaCoCo writes the coverage report to `target/site/jacoco` during `verify`. There is no minimum threshold yet; add one in `pom.xml` once real code exists.
- Full application integration tests use the services started by `docker compose up -d --wait`, as in CI.
- `MediaSocialRepositoryTest` starts its own PostgreSQL 16 instance with Testcontainers, applies the real Flyway migrations and rolls back fixtures after each test. A running Docker engine is sufficient for this slice.

---

## 3. Unit Tests (Service Layer)

Mock repositories and adapters; assert behaviour and error codes.

```java
@ExtendWith(MockitoExtension.class)
class VerificationServiceTest {

    @Mock private DoctorVerificationRepository repository;
    @Mock private AuditLogService auditLogService;
    @Mock private NotificationService notificationService;
    @InjectMocks private VerificationServiceImpl service;

    @Test
    @DisplayName("Approve fails with INVALID_VERIFICATION_STATE when the request is not PENDING")
    void approveRejectsNonPending() {
        var verification = DoctorVerificationFixtures.withStatus(VerificationStatus.REJECTED);
        when(repository.findById(verification.getId())).thenReturn(Optional.of(verification));

        assertThatThrownBy(() -> service.approve(verification.getId(), UUID.randomUUID()))
            .isInstanceOf(AppException.class)
            .extracting("errorCode").isEqualTo(VerificationErrorCode.INVALID_VERIFICATION_STATE);

        verifyNoInteractions(auditLogService, notificationService);
    }
}
```

What to cover first (highest risk):
- State machines: account, content, verification, report, image, vote (`05-State-Diagrams`).
- Business rules: BR-05 Doctor Badge, BR-11 deleted content never restored, BR-25 reuse of email / username, BR-33 license purge.
- Authorization: role and ownership decisions.
- Cascade delete (SD-ADM-02): content, comments and images handled in one transaction, and rolled back on failure.

---

## 4. Controller Slice Tests

Use `@WebMvcTest(TheController.class)` with the security configuration imported and services replaced by `@MockitoBean`. Assert only web-layer behaviour:
- Status codes and the error envelope (`code`, `status`, `errors[]`).
- Validation: a bad body returns `422 VALIDATION_FAILED` and the service is **never called** (`verifyNoInteractions`).
- Access rules: no token → 401, wrong role → 403 `ROLE_NOT_ALLOWED`, not the owner → 403 `NOT_OWNER`.
- Pagination parameters: `size` above 20 is rejected or clamped as the contract says.

Business rules belong in service and integration tests.

---

## 5. Integration Tests

For full application integration tests, start the services with `docker compose up -d --wait` (needs `.env`).

- Run against **real PostgreSQL 16 and Redis 7**, not H2, so partial unique indexes, `CHECK` constraints, triggers (`fn_prevent_mutation`), generated `tsvector` columns and Flyway migrations behave as in production.
- Each test creates its own data and cleans up after itself (truncate in `@AfterEach`, or a shared cleaner helper). Tests must not depend on order or on rows left by other tests.
- Keep the number of distinct Spring configurations small (per-class `@TestPropertySource` and extra `@MockitoBean` create a new context and slow the suite).
- Worth covering with integration tests: login + token refresh rotation, Redis revocation after suspend, doctor approval transaction (role + badge + notification), cascade delete, full-text search with Vietnamese accents, immutable `audit_logs`.

---

## 6. Domain Testing Guidelines

1. **Synthetic data only**: fake names, emails (`user1@example.test`), and medical text. Never real people or real patient information.
2. **Deterministic time**: inject `java.time.Clock` into services and use `Clock.fixed(...)` for token expiry (15 min / 7 days / 24 h / 10 min / 5 min), lockout (15 min) and job windows (1 hour, 30 days). Avoid `Instant.now()` in assertions.
3. **Boundary values** from NFR-06.13: exactly max length passes, max + 1 fails; blank after trim fails; password length 7 / 8 / 64 / 65.
4. **Security cases** (NFR-04): wrong password gives the same error as an unknown email; refresh token reuse revokes the chain; a fake image (wrong magic bytes) is rejected; a `SUSPENDED` account cannot reuse an old access token.
5. **Privacy**: assert that response DTOs and logs do not contain `password_hash`, `totp_secret`, object keys or IP addresses.
6. **Performance** (NFR-01): list endpoints never return more than 20 items. Load tests at 20 and 50 users are run separately, not in `verify`.

---

## 7. Commands

Start dependencies, then run everything (this is what CI runs):
```bash
docker compose up -d --wait
./mvnw -B -ntp verify
```

Fast feedback for unit and controller slice tests (adjust the pattern if you keep integration tests elsewhere):
```bash
./mvnw -B -ntp test -Dtest='!com.mediq.integration.**'
```

One class or a pattern:
```bash
./mvnw test -Dtest=VerificationServiceTest
./mvnw test -Dtest='*ServiceTest'
```

Media/Social repository tests on a fresh PostgreSQL 16 container:

```bash
./mvnw -B -ntp -Dtest=MediaSocialRepositoryTest test
```

Coverage report: open `target/site/jacoco/index.html` after `verify`.

Skip tests only for a quick local package (never in a PR): `./mvnw clean package -DskipTests`.

CI (`.github/workflows/ci.yml`) copies `.env.example` to `.env` with random passwords, starts the compose services, runs `./mvnw -B -ntp verify`, and uploads `surefire-reports` and the JaCoCo report as artifacts.
