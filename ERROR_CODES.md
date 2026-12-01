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
- Validation failures are **HTTP 422 `VALIDATION_FAILED`** with a per-field `errors[]` list. Unknown routes, missing or foreign resources use `NOT_FOUND` (404).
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

Successful responses return the resource directly (no wrapper). Lists are paged, **max 20 items per page** (NFR-01.3):

- Offset (Admin lists, search, tag management, history): `{ "items": [], "page": 1, "size": 20, "totalItems": 85, "totalPages": 5 }`
- Cursor (feeds, comments, notifications, bookmarks): `{ "items": [], "size": 20, "nextCursor": "…", "hasMore": true }`

---

## 2. General Codes

| Code | HTTP | Meaning |
| :--- | :---: | :--- |
| MALFORMED_REQUEST | 400 | Request is structurally wrong (bad JSON, wrong type) |
| UNAUTHENTICATED | 401 | No credentials were sent |
| TOKEN_INVALID | 401 | Access token is malformed or its signature is wrong |
| TOKEN_EXPIRED | 401 | Access token expired (client should call refresh once) |
| TOKEN_REVOKED | 401 | Token revoked by logout, suspension, password change or deletion (checked against the Redis blacklist) |
| ROLE_NOT_ALLOWED | 403 | The caller's role may not call this endpoint (REQ-AUTH-009) |
| NOT_OWNER | 403 | The caller does not own the resource (REQ-AUTH-010) |
| NOT_FOUND | 404 | Resource does not exist or is `DELETED`; a notification that is not the caller's also returns this |
| VALIDATION_FAILED | 422 | Invalid data; see `errors[]` |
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
| TOO_MANY_REQUESTS | 429 | Too many resend requests (rate limit) | REQ-AUTH-002 |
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
| INVALID_VERIFICATION_STATE | 409 | The verification is not in the source state of this action (another admin handled it) | REQ-DV-007, 008, 009 |
| APPLICANT_SUSPENDED | 409 | The applicant is `SUSPENDED`; the verification stays `PENDING` until unsuspended | REQ-DV-007 |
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
2. Add the enum constant to the owning module's `<Module>ErrorCode` (`code`, HTTP status, default message).
3. Add the row to the right table here, plus the contract (`components/common.yaml` and the endpoint's `responses`) if the endpoint is public.
4. Throw it as `new AppException(<Module>ErrorCode.X)` and cover it with a test.
5. Do not put personal data in `message` or `details`.
