# Error Codes

Source of truth: SRS section 3.1.4.4 (`MediQ-Docs/Requirements-Specification`) and `components/common.yaml` in the OpenAPI contract. If this file and the contract disagree, fix the contract first, then this file.

Add every new code here **in the same change** that introduces it: the frontend maps `code` to the message shown to the user.

## 1. Architecture Overview

```
  Service / Filter throws                      GlobalExceptionHandler
  AppException(ErrorCode, details?)  ───────▶  (@RestControllerAdvice, com.mediq.common.api)
                                                         │ serializes
                                                         ▼
                                               ErrorResponse (JSON, RFC 7807 style)
```

- `code` is a stable `UPPER_SNAKE_CASE` string. The client branches on `code`, never on `message`.
- `message` is a friendly Vietnamese sentence that says what went wrong and what to do.
- Validation failures are **HTTP 422 `VALIDATION_FAILED`** with a per-field `errors[]` list. Unknown routes (including an unmapped HTTP method), missing or foreign resources use `NOT_FOUND` (404).
- Code running outside Spring MVC (servlet filters, security handlers) writes the same envelope with `ErrorResponseWriter`.
- Internal details (SQL, stack trace, class names) never reach the response; they go to the server log only.

### Error Envelope

```json
{
  "status": 422,
  "code": "VALIDATION_FAILED",
  "message": "Dữ liệu không hợp lệ. Vui lòng kiểm tra lại các trường được đánh dấu.",
  "errors": [
    { "field": "title", "code": "MAX_LENGTH_EXCEEDED", "message": "Tiêu đề tối đa 300 ký tự." }
  ],
  "details": null,
  "timestamp": "2026-11-21T11:30:00Z"
}
```

| Field | Type | Notes |
| :--- | :--- | :--- |
| `status` | integer | HTTP status |
| `code` | string | Business error code (tables below) |
| `message` | string | Vietnamese, user-facing |
| `errors` | array or null | Only for 422; items are `{field, code, message}` with `field` in `camelCase` |
| `details` | object or null | Extra context, for example `suspendedUntil`, `lockExpiresAt`, `consentVersion` |
| `timestamp` | string | ISO 8601 UTC, ends with `Z` |

### Success and Pagination Shapes

See `agent-docs/code_conventions.md` section 3 (REST API Design). This file covers errors only.

---

## 2. General Codes

| Code | HTTP | Meaning |
| :--- | :---: | :--- |
| MALFORMED_REQUEST | 400 | Request is structurally wrong: bad JSON, missing body or required header, unsupported `Content-Type`. A wrong value or type for a known field is `VALIDATION_FAILED` instead |
| UNAUTHENTICATED | 401 | No credentials were sent |
| TOKEN_INVALID | 401 | Access token is malformed or its signature is wrong |
| TOKEN_EXPIRED | 401 | Access token expired (client should call refresh once) |
| TOKEN_REVOKED | 401 | Token revoked by logout, suspension, password change or deletion (checked against the Redis blacklist). When the cause is a suspension (on a Bearer request and on refresh), `details` is `{ reason: "ACCOUNT_SUSPENDED", suspendedUntil }` (`suspendedUntil` null = indefinite); for every other cause `details` is null |
| ROLE_NOT_ALLOWED | 403 | The caller's role may not call this endpoint (REQ-AUTH-009) |
| NOT_OWNER | 403 | The caller does not own the resource (REQ-AUTH-010) |
| FORBIDDEN | 403 | `Origin` / `Referer` check failed on a cookie endpoint (logout, refresh), or an Admin calls change password (REQ-AUTH-012) |
| NOT_FOUND | 404 | Resource does not exist or is `DELETED`; a notification that is not the caller's also returns this |
| VALIDATION_FAILED | 422 | Invalid data; see `errors[]` |
| TOO_MANY_REQUESTS | 429 | Rate limit exceeded, for example resending the verification email (REQ-AUTH-002) or five wrong current-password confirmations in 15 minutes on `PUT /auth/password` and `DELETE /users/me`; `details.retryAfterSeconds` and the `Retry-After` header |
| INTERNAL_ERROR | 500 | Unexpected server error; generic message, cause only in the log |

## 3. Field Error Codes (`errors[].code`)

| Code | Meaning |
| :--- | :--- |
| REQUIRED | Required field is missing |
| BLANK | Empty after trim (NFR-06.3) |
| MAX_LENGTH_EXCEEDED | Longer than the maximum (NFR-06.13) |
| MIN_LENGTH_NOT_REACHED | Shorter than the minimum (NFR-06.13) |
| INVALID_FORMAT | Wrong format (email, date-time, enum, cursor) |
| OUT_OF_RANGE | Outside the allowed range (`size`, `practiceStartYear`, `days`, ...) |
| TOO_MANY_ITEMS | Too many items in a list (for example more than 5 images per question) |
| TOO_MANY_PENDING_IMAGES | Too many images waiting to be attached |
| INVALID_IMAGE_ID | Image id does not exist, is not yours, or is not attachable |
| INVALID_TAG_ID | Tag id does not exist or is inactive |
| FILE_TOO_LARGE | Uploaded file is larger than the limit (10 MB per image, CI-05) |
| UNSUPPORTED_FILE_TYPE | MIME type or magic bytes are not an allowed image type (NFR-04.11) |
| PASSWORD_POLICY_VIOLATION | Password must be 8–64 characters with lowercase, uppercase, digit and special character (NFR-04.2) |
| PASSWORD_UNCHANGED | New password must differ from the current one |

## 4. Authentication & Session (AUTH)

| Code | HTTP | Meaning | REQ |
| :--- | :---: | :--- | :--- |
| EMAIL_ALREADY_EXISTS | 409 | Email is used by a non-`DELETED` account | REQ-AUTH-001 |
| USERNAME_ALREADY_EXISTS | 409 | Username is used by a non-`DELETED` account | REQ-AUTH-001 |
| VERIFICATION_TOKEN_INVALID | 400 | Email verification token does not exist or does not match | REQ-AUTH-002 |
| VERIFICATION_TOKEN_EXPIRED | 400 | Email verification token older than 24 hours | REQ-AUTH-002 |
| EMAIL_ALREADY_VERIFIED | 409 | Email was already verified | REQ-AUTH-002 |
| INVALID_CREDENTIALS | 401 | Wrong email or password (one generic message, no account enumeration) | REQ-AUTH-003 |
| EMAIL_NOT_VERIFIED | 403 | Email not verified (returned only when the password is correct) | REQ-AUTH-003 |
| ACCOUNT_SUSPENDED | 403 | Account is `SUSPENDED` (only when the password is correct); `details.suspendedUntil` | REQ-AUTH-003 |
| ACCOUNT_LOCKED | 423 | Login blocked for 15 minutes after 5 consecutive failures; `details.lockExpiresAt` | REQ-AUTH-003 |
| RESET_TOKEN_INVALID | 400 | Reset token does not exist or was already used | REQ-AUTH-006 |
| RESET_TOKEN_EXPIRED | 400 | Reset token older than 10 minutes | REQ-AUTH-006 |
| TOTP_INVALID | 401 | TOTP code is wrong or expired | REQ-AUTH-007 |
| CHALLENGE_EXPIRED | 401 | 2FA `challengeToken` is invalid or older than 5 minutes | REQ-AUTH-007 |
| CHALLENGE_INVALID | 400 | WebAuthn challenge does not match, was used, or expired (5 minutes) | REQ-AUTH-008 |
| PASSKEY_AUTH_FAILED | 401 | Passkey login failed (one generic message) | REQ-AUTH-008 |
| PASSKEY_REGISTRATION_FAILED | 400 | WebAuthn data for registering a Passkey could not be verified | REQ-AUTH-008 |
| PASSKEY_LIMIT_REACHED | 409 | The account already has 10 Passkeys | REQ-AUTH-008 |

## 5. User Management (USR)

| Code | HTTP | Meaning | REQ |
| :--- | :---: | :--- | :--- |
| INVALID_PASSWORD | 403 | Confirmation password is wrong (delete account) or the current password is wrong (change password) | REQ-USR-004, REQ-AUTH-012 |

## 6. Doctor Verification (DV)

| Code | HTTP | Meaning | REQ |
| :--- | :---: | :--- | :--- |
| VERIFICATION_ALREADY_PENDING | 409 | The account already has another `PENDING` verification | REQ-DV-001, 002, 003, 008 |
| VERIFICATION_ALREADY_SUBMITTED | 409 | The account already submitted before; use resubmit | REQ-DV-001 |
| RESUBMISSION_NOT_ALLOWED | 409 | No `REJECTED` or `REVOKED` verification exists; use first-time submit | REQ-DV-002 |
| INVALID_VERIFICATION_STATE | 409 | The verification is not in the source state of this action (another admin handled it); `details.currentStatus` | REQ-DV-007, 008, 009 |
| APPLICANT_SUSPENDED | 409 | The applicant is `SUSPENDED`; the verification stays `PENDING` until unsuspended; `details.applicantStatus` | REQ-DV-007 |
| CERTIFICATE_PURGED | 409 | License images were purged (BR-33); a rejection cannot be undone, submit a new one | REQ-DV-008 |
| CONSENT_REQUIRED | 409 | Showing the Doctor Profile again needs fresh consent; `details.consentVersion` | REQ-DV-011 |

## 7. Administration & Moderation (ADM)

| Code | HTTP | Meaning | REQ |
| :--- | :---: | :--- | :--- |
| SELF_REPORT_NOT_ALLOWED | 403 | Reporting your own content or account | REQ-ADM-001 |
| REPORT_ALREADY_EXISTS | 409 | The reporter already has a `PENDING` or `REVIEWING` report on the same target | REQ-ADM-001 |
| INVALID_REPORT_STATE | 409 | The report is not in the source state of this action | REQ-ADM-003, 004, 005, 006 |
| ACCOUNT_ALREADY_SUSPENDED | 409 | The target account is already `SUSPENDED` | REQ-ADM-010 |
| CANNOT_SUSPEND_SELF | 403 | An admin cannot suspend their own account | REQ-ADM-010 |
| ACCOUNT_NOT_SUSPENDED | 409 | The target account is `ACTIVE`; nothing to unsuspend | REQ-ADM-011 |
| TAG_ALREADY_EXISTS | 409 | Tag name already exists (case-insensitive) | REQ-ADM-012 |

## 8. Social (SOC) and Notification (NTF)

These sub-systems have **no codes of their own**:
- Limit violations use `VALIDATION_FAILED` with a field code from section 3.
- Acting on missing or `DELETED` content, or on someone else's notification, uses `NOT_FOUND`.
- Editing or deleting content you do not own uses `NOT_OWNER`.

## 9. How to Add a Code

1. Check whether a general code (sections 2 and 3) already fits; do not create near-duplicates.
2. Add the enum constant to the owning module's `<Module>ErrorCode` (HTTP status and Vietnamese default message). The constant name is the `code` sent to clients, so renaming it breaks the API.
3. Add the row to the right table here, plus the contract (`components/common.yaml` and the endpoint's `responses`) if the endpoint is public.
4. Throw it as `new AppException(<Module>ErrorCode.X)`, add it to `ErrorCodeCatalogTest` and cover the behaviour with a test.
5. Do not put personal data in `message` or `details`.

## 10. Using the Shared Classes (`com.mediq.common.api`)

### Throwing

```java
throw AppException.notFound();
throw AppException.notOwner();
throw new AppException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED, "Quản trị viên không dùng chức năng gửi báo cáo.");

// With details. Use singletonMap when the value can be null (Map.of rejects null).
throw AppException.withDetails(AuthErrorCode.ACCOUNT_SUSPENDED,
        Collections.singletonMap("suspendedUntil", suspendedUntil));

// A field rule that annotations cannot express (422)
throw AppException.validation("imageIds", FieldErrorCode.INVALID_IMAGE_ID);
```

Do not build error responses in controllers and do not use `ResponseStatusException`.

`AppException` is unchecked, so `@Transactional` **rolls back**. To persist something and still fail (for example the failed-login counter), use `noRollbackFor` or a separate transaction.

A module throws only its own codes, `CommonErrorCode`, and codes of modules in lower layers.

### Bean Validation Mapping

| Annotation | `errors[].code` |
| :--- | :--- |
| `@NotNull` | REQUIRED |
| `@NotBlank` | `null`: REQUIRED. Empty or whitespace: BLANK |
| `@NotEmpty` | `null` or empty list: REQUIRED. Empty string: BLANK |
| `@Size` on text | MAX_LENGTH_EXCEEDED / MIN_LENGTH_NOT_REACHED |
| `@Size` on a list | Over `max`: TOO_MANY_ITEMS. Empty: REQUIRED. Below `min`: OUT_OF_RANGE |
| `@Min`, `@Max`, `@Positive`, `@Past`, `@Future`, ... | OUT_OF_RANGE |
| `@Pattern`, `@Email`, `@AssertTrue` and any other | INVALID_FORMAT |

- One error per field; when several rules fail, the code declared first in `FieldErrorCode` wins.
- Prefer a specific message: `@Size(max = 300, message = "Tiêu đề tối đa 300 ký tự.")`.
- To choose a code (typically in a custom constraint), set `message` to the code name, for example `message = "PASSWORD_POLICY_VIOLATION"`.
- Use wrapper types (`Integer`, `Boolean`) with `@NotNull` for required fields; a missing primitive is not reported as REQUIRED.

### Handled Automatically

| Situation | Response |
| :--- | :--- |
| Malformed UUID or unknown enum in path or query | 422 INVALID_FORMAT |
| Wrong value or type for a known body field | 422 INVALID_FORMAT, `field` is the path (`tags[1]`, `nested.code`) |
| Broken JSON, missing body or header, unsupported `Content-Type` | 400 MALFORMED_REQUEST |
| Missing query parameter or multipart part | 422 REQUIRED |
| Upload above the multipart limit | 422 FILE_TOO_LARGE, `field` is `file` |
| Unknown path or unmapped method | 404 NOT_FOUND |
| Any other exception | 500 INTERNAL_ERROR, cause logged on the server |

Spring Boot's default multipart limit is below 10 MB; whoever builds an upload API must set `spring.servlet.multipart.*`.

### Filters and Spring Security

`GlobalExceptionHandler` does not see exceptions thrown by servlet filters. Write the envelope directly:

```java
errorResponseWriter.write(response, CommonErrorCode.TOKEN_REVOKED);
```

Whoever adds Spring Security **must** provide an `AuthenticationEntryPoint` and an `AccessDeniedHandler` that use `ErrorResponseWriter`, and handle `AccessDeniedException` (403 ROLE_NOT_ALLOWED) and `AuthenticationException` (401) in `GlobalExceptionHandler`. Otherwise `@PreAuthorize` failures become 500.

### Database Errors

Constraint and trigger errors are **not** translated into business codes yet: they return 500, and only the constraint name and SQLState are logged. Check preconditions in the service, and catch `DataIntegrityViolationException` where concurrent requests can race (for example registering the same email).
