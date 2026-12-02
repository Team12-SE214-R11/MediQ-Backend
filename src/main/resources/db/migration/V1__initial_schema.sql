-- MediQ-Backend | V1__initial_schema.sql | PostgreSQL 16
-- Nguồn: MediQ-Docs/Architecture-And-Database-Design/03-Database/sql/schema.sql (PH4-03, PH4-04)
-- Khác bản gốc: bỏ BEGIN/COMMIT và SET LOCAL (Flyway đã bọc mỗi migration trong một transaction),
-- bỏ khối seed cuối tệp (chuyển sang V1_1__seed_data.sql để dữ liệu mẫu tách khỏi lược đồ).
-- MediQ | PH4-03 và PH4-04 | PostgreSQL 16
-- Khởi tạo cơ sở dữ liệu trống: psql -X -v ON_ERROR_STOP=1 -f schema.sql
-- Tệp sinh bởi build_schema.py từ 5 DDL phân hệ theo thứ tự phụ thuộc.


-- Nguồn: 01_identity_auth.sql
-- =============================================================================
-- MediQ - Phase 4 - 01_identity_auth.sql
-- Phân hệ Identity & Auth: accounts, refresh_tokens, passkeys,
--                          email_verification_tokens, password_reset_tokens
-- Người viết: Đạt | PostgreSQL 16 | Chạy ĐẦU TIÊN trong schema.sql
-- Nguồn: CLASS-01, SRS (BR-01, BR-02, BR-22, BR-24..28; NFR-04.1..8, NFR-06.1/2/13),
--        ADR-001 (#4 UUID, #5 xóa mềm, #8 FTS). Quy ước: 00-Conventions mục 2.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 0. EXTENSION & HÀM DÙNG CHUNG (định nghĩa một lần, mọi file sau dùng lại)
-- -----------------------------------------------------------------------------
CREATE EXTENSION IF NOT EXISTS pgcrypto;   -- gen_random_uuid()
CREATE EXTENSION IF NOT EXISTS unaccent;   -- FTS tiếng Việt bỏ dấu
CREATE EXTENSION IF NOT EXISTS pg_trgm;    -- tìm kiếm khớp một phần

-- Gán updated_at khi UPDATE (gắn BEFORE UPDATE cho bảng có cột updated_at)
CREATE OR REPLACE FUNCTION fn_set_updated_at() RETURNS trigger AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- Chặn UPDATE/DELETE/TRUNCATE: gắn cho audit_logs, revisions, verification_history_entries
CREATE OR REPLACE FUNCTION fn_prevent_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$ LANGUAGE plpgsql;

-- unaccent() gốc chỉ STABLE nên không dùng được trong cột GENERATED / index.
-- Bọc lại thành IMMUTABLE (cách làm chuẩn, từ điển 'unaccent' cố định).
CREATE OR REPLACE FUNCTION fn_unaccent_immutable(text) RETURNS text AS $$
    SELECT unaccent('unaccent'::regdictionary, $1);
$$ LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT;

-- -----------------------------------------------------------------------------
-- 1. accounts
-- -----------------------------------------------------------------------------
CREATE TABLE accounts (
    id                  UUID         NOT NULL DEFAULT gen_random_uuid(),
    email               VARCHAR(254),                         -- NULL khi DELETED (BR-25c)
    username            VARCHAR(50)  NOT NULL,
    display_name        VARCHAR(100) NOT NULL,
    bio                 VARCHAR(500),
    avatar_key          VARCHAR(255),
    password_hash       VARCHAR(255),                         -- NULL khi DELETED (BR-25c)
    role                VARCHAR(20)  NOT NULL DEFAULT 'NORMAL_USER',
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    email_verified      BOOLEAN      NOT NULL DEFAULT false,
    suspended_until     TIMESTAMPTZ,                          -- NULL + SUSPENDED = vô thời hạn (BR-22)
    suspension_reason   VARCHAR(1000),                        -- SRS: lý do Admin tối đa 1.000 ký tự
    token_valid_after   TIMESTAMPTZ,                          -- NFR-04.6: JWT có iat <= mốc này bị từ chối (TOKEN_REVOKED)
    two_factor_enabled  BOOLEAN      NOT NULL DEFAULT false,
    totp_secret         VARCHAR(255),                         -- đã mã hóa AES-256 ở tầng ứng dụng
    failed_login_count  SMALLINT     NOT NULL DEFAULT 0,      -- NFR-04.3
    locked_until        TIMESTAMPTZ,                          -- NFR-04.3: khóa đăng nhập 15 phút
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ,
    deleted_at          TIMESTAMPTZ,

    CONSTRAINT pk_accounts PRIMARY KEY (id),
    CONSTRAINT chk_accounts_role   CHECK (role   IN ('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')),
    CONSTRAINT chk_accounts_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETED')),
    -- Đồng bộ status và deleted_at (mục 2.6)
    CONSTRAINT chk_accounts_status_deleted_at CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL)),
    CONSTRAINT chk_accounts_email_lower   CHECK (email = lower(email)),
    CONSTRAINT chk_accounts_email_format  CHECK (email ~ '^[^@[:space:]]+@[^@[:space:]]+$'),
    -- SRS: chữ cái không dấu thường, chữ số, '.', '_', '-' ; 3..50 ký tự (NFR-06.2)
    CONSTRAINT chk_accounts_username_format CHECK (username ~ '^[a-z0-9._-]{3,50}$'),
    CONSTRAINT chk_accounts_display_name_len CHECK (char_length(btrim(display_name)) BETWEEN 3 AND 100),
    CONSTRAINT chk_accounts_failed_login_count CHECK (failed_login_count >= 0),
    -- Thông tin đình chỉ chỉ tồn tại khi SUSPENDED
    CONSTRAINT chk_accounts_suspension CHECK (
        status = 'SUSPENDED' OR (suspended_until IS NULL AND suspension_reason IS NULL)
    ),
    -- Đang hoạt động thì phải có thông tin đăng nhập
    CONSTRAINT chk_accounts_credentials CHECK (
        status = 'DELETED' OR (email IS NOT NULL AND password_hash IS NOT NULL)
    ),
    CONSTRAINT chk_accounts_totp CHECK (two_factor_enabled = false OR totp_secret IS NOT NULL),
    -- ADMIN không bị xóa hay đình chỉ (BR-24, BR-02)
    CONSTRAINT chk_accounts_admin_active CHECK (role <> 'ADMIN' OR status = 'ACTIVE'),
    -- Ẩn danh hóa khi DELETED (BR-25b, BR-25c): email, bio, avatar, mật khẩu, 2FA bị xóa
    CONSTRAINT chk_accounts_deleted_scrubbed CHECK (
        status <> 'DELETED' OR (
            email IS NULL AND bio IS NULL AND avatar_key IS NULL
            AND password_hash IS NULL AND totp_secret IS NULL
            AND two_factor_enabled = false
            AND display_name = 'Deleted MediQ user'
        )
    )
);

-- Unique chỉ trên tài khoản chưa xóa để giải phóng email/username (BR-25)
CREATE UNIQUE INDEX uq_accounts_email_active    ON accounts (email)    WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_accounts_username_active ON accounts (username) WHERE deleted_at IS NULL;
-- BR-02: tối đa một ADMIN trong toàn hệ thống (đúng một: migration seed tạo Admin)
CREATE UNIQUE INDEX uq_accounts_single_admin    ON accounts ((true))   WHERE role = 'ADMIN';
-- Job tự động Unsuspend (FR-10)
CREATE INDEX idx_accounts_suspended_until ON accounts (suspended_until)
    WHERE status = 'SUSPENDED' AND suspended_until IS NOT NULL;
-- Danh sách Admin (offset) theo thời gian tạo
CREATE INDEX idx_accounts_created_at ON accounts (created_at DESC, id DESC);

COMMENT ON TABLE  accounts IS 'Tài khoản người dùng (Account). Xóa mềm: status=DELETED + deleted_at. Nguồn: CLASS-01, STD-01, REQ-AUTH-001, REQ-USR-004, BR-01/02/22/24..28';
COMMENT ON COLUMN accounts.email IS 'Chữ thường, duy nhất trong tài khoản chưa xóa (NFR-06.1). NULL khi DELETED (BR-25c)';
COMMENT ON COLUMN accounts.username IS 'Chữ thường [a-z0-9._-]{3,50}, bất biến sau đăng ký (NFR-06.2), duy nhất trong tài khoản chưa xóa';
COMMENT ON COLUMN accounts.failed_login_count IS 'Số lần đăng nhập thất bại liên tiếp; đặt lại 0 khi thành công (NFR-04.3)';
COMMENT ON COLUMN accounts.locked_until IS 'Tạm khóa đăng nhập đến thời điểm này (5 lần sai -> 15 phút); không đổi status (NFR-04.3)';
COMMENT ON COLUMN accounts.token_valid_after IS 'Trigger đặt khi chuyển sang SUSPENDED/DELETED (NFR-04.6). Service từ chối JWT có iat <= mốc này, kể cả sau khi mở đình chỉ';
COMMENT ON COLUMN accounts.suspended_until IS 'Hết hạn đình chỉ; NULL khi SUSPENDED = vô thời hạn (BR-22)';

-- Trigger 1: giữ bản ghi Account và role ADMIN, chặn khôi phục DELETED và đổi username.
CREATE OR REPLACE FUNCTION fn_accounts_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'ACCOUNT_DELETE_REQUIRES_SOFT_DELETE: account % must be retained', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.role = 'ADMIN' AND NEW.role <> OLD.role THEN
        RAISE EXCEPTION 'ADMIN_ROLE_IMMUTABLE: the system administrator role must be retained'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status = 'DELETED' THEN
        RAISE EXCEPTION 'ACCOUNT_DELETED: account % is deleted and cannot be modified', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    -- Ngoại lệ duy nhất: ẩn danh hóa khi chuyển sang DELETED (BR-25b)
    IF NEW.username IS DISTINCT FROM OLD.username AND NEW.status <> 'DELETED' THEN
        RAISE EXCEPTION 'USERNAME_IMMUTABLE: username cannot be changed (NFR-06.2)'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    -- NFR-04.6: đình chỉ hoặc xóa vô hiệu hóa ngay mọi Access Token đã cấp; mở đình chỉ không xóa mốc này
    IF NEW.status IN ('SUSPENDED', 'DELETED') AND OLD.status IS DISTINCT FROM NEW.status THEN
        NEW.token_valid_after := clock_timestamp();
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_accounts_guard
    BEFORE UPDATE OR DELETE ON accounts
    FOR EACH ROW EXECUTE FUNCTION fn_accounts_guard();

-- Trigger 2: tự ẩn danh hóa khi status chuyển sang DELETED (BR-25)
CREATE OR REPLACE FUNCTION fn_accounts_scrub_deleted() RETURNS trigger AS $$
BEGIN
    NEW.email              := NULL;
    NEW.username           := 'deleted_user';
    NEW.display_name       := 'Deleted MediQ user';
    NEW.bio                := NULL;
    NEW.avatar_key         := NULL;
    NEW.password_hash      := NULL;
    NEW.totp_secret        := NULL;
    NEW.two_factor_enabled := false;
    NEW.email_verified     := false;
    NEW.suspended_until    := NULL;
    NEW.suspension_reason  := NULL;
    NEW.failed_login_count := 0;
    NEW.locked_until       := NULL;
    NEW.deleted_at         := COALESCE(NEW.deleted_at, now());
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_accounts_scrub_deleted
    BEFORE UPDATE OF status ON accounts
    FOR EACH ROW
    WHEN (NEW.status = 'DELETED' AND OLD.status IS DISTINCT FROM 'DELETED')
    EXECUTE FUNCTION fn_accounts_scrub_deleted();

CREATE TRIGGER trg_accounts_set_updated_at
    BEFORE UPDATE ON accounts
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

-- -----------------------------------------------------------------------------
-- 2. refresh_tokens
-- -----------------------------------------------------------------------------
CREATE TABLE refresh_tokens (
    id          UUID         NOT NULL DEFAULT gen_random_uuid(),
    account_id  UUID         NOT NULL,
    family_id   UUID         NOT NULL DEFAULT gen_random_uuid(), -- chuỗi xoay vòng của một phiên (NFR-04.5)
    token_hash  CHAR(64)     NOT NULL,                            -- SHA-256 hex
    expires_at  TIMESTAMPTZ  NOT NULL,                            -- 7 ngày (NFR-04.5)
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at  TIMESTAMPTZ,
    ip_address  VARCHAR(45),
    user_agent  VARCHAR(255),

    CONSTRAINT pk_refresh_tokens PRIMARY KEY (id),
    CONSTRAINT fk_refresh_tokens_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash),
    CONSTRAINT chk_refresh_tokens_hash_format CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_refresh_tokens_expiry CHECK (expires_at > created_at)
);
CREATE INDEX idx_refresh_tokens_account_active ON refresh_tokens (account_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_tokens_family_id      ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expires_at     ON refresh_tokens (expires_at);

COMMENT ON TABLE  refresh_tokens IS 'Phiên đăng nhập (Refresh Token, chỉ lưu băm SHA-256). Nguồn: CLASS-01, NFR-04.5';
COMMENT ON COLUMN refresh_tokens.family_id IS 'Mọi token xoay vòng của cùng một phiên dùng chung family_id; phát hiện token cũ bị dùng lại thì thu hồi cả family (NFR-04.5)';

-- -----------------------------------------------------------------------------
-- 3. passkeys
-- -----------------------------------------------------------------------------
CREATE TABLE passkeys (
    id             UUID          NOT NULL DEFAULT gen_random_uuid(),
    account_id     UUID          NOT NULL,
    name           VARCHAR(50)   NOT NULL,
    credential_id  VARCHAR(255)  NOT NULL,                    -- Base64URL
    public_key     TEXT          NOT NULL,                    -- COSE_Key Base64URL
    sign_count     BIGINT        NOT NULL DEFAULT 0,
    aaguid         VARCHAR(36),
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_used_at   TIMESTAMPTZ,

    CONSTRAINT pk_passkeys PRIMARY KEY (id),
    CONSTRAINT fk_passkeys_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_passkeys_credential_id UNIQUE (credential_id),
    CONSTRAINT chk_passkeys_name CHECK (char_length(btrim(name)) BETWEEN 1 AND 50),
    CONSTRAINT chk_passkeys_sign_count CHECK (sign_count >= 0)
);
CREATE INDEX idx_passkeys_account_id ON passkeys (account_id);

COMMENT ON TABLE passkeys IS 'Khóa công khai FIDO2/WebAuthn. Tối đa 10 mỗi tài khoản (NFR-06.13); tài khoản ADMIN không có Passkey (BR-02). Nguồn: CLASS-01, REQ-AUTH-008, REQ-AUTH-011';

-- Trigger: tối đa 10 Passkey / tài khoản. Khóa dòng tài khoản (NO KEY UPDATE) để
-- hai request đồng thời không cùng vượt ngưỡng.
CREATE OR REPLACE FUNCTION fn_passkeys_limit() RETURNS trigger AS $$
BEGIN
    PERFORM 1 FROM accounts WHERE id = NEW.account_id FOR NO KEY UPDATE;
    IF (SELECT count(*) FROM passkeys WHERE account_id = NEW.account_id) >= 10 THEN
        RAISE EXCEPTION 'PASSKEY_LIMIT_REACHED: account % already has 10 passkeys', NEW.account_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_passkeys_limit
    BEFORE INSERT ON passkeys
    FOR EACH ROW EXECUTE FUNCTION fn_passkeys_limit();

-- Trigger: tài khoản ADMIN không đăng ký Passkey (BR-02: Admin bắt buộc mật khẩu kèm TOTP,
-- không đăng nhập bằng Passkey). Role ADMIN bất biến (fn_accounts_guard) nên không cần khóa dòng.
CREATE OR REPLACE FUNCTION fn_passkeys_no_admin() RETURNS trigger AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM accounts WHERE id = NEW.account_id AND role = 'ADMIN') THEN
        RAISE EXCEPTION 'PASSKEY_NOT_ALLOWED_FOR_ADMIN: admin account % cannot register passkeys', NEW.account_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_passkeys_no_admin
    BEFORE INSERT ON passkeys
    FOR EACH ROW EXECUTE FUNCTION fn_passkeys_no_admin();

-- -----------------------------------------------------------------------------
-- 4. email_verification_tokens  (hiệu lực 24 giờ - NFR-04.7)
-- -----------------------------------------------------------------------------
CREATE TABLE email_verification_tokens (
    id          UUID         NOT NULL DEFAULT gen_random_uuid(),
    account_id  UUID         NOT NULL,
    token_hash  CHAR(64)     NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    used_at     TIMESTAMPTZ,

    CONSTRAINT pk_email_verification_tokens PRIMARY KEY (id),
    CONSTRAINT fk_email_verification_tokens_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_email_verification_tokens_token_hash UNIQUE (token_hash),
    CONSTRAINT chk_email_verification_tokens_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_email_verification_tokens_expiry CHECK (expires_at > created_at),
    CONSTRAINT chk_email_verification_tokens_used CHECK (used_at IS NULL OR used_at >= created_at)
);
-- Mã mới vô hiệu hóa mã cũ: Service DELETE mã chưa dùng của tài khoản rồi INSERT mã mới
-- trong cùng transaction; index này đảm bảo không bao giờ có hai mã còn hiệu lực.
CREATE UNIQUE INDEX uq_email_verification_tokens_account_unused
    ON email_verification_tokens (account_id) WHERE used_at IS NULL;
CREATE INDEX idx_email_verification_tokens_expires_at ON email_verification_tokens (expires_at);

COMMENT ON TABLE email_verification_tokens IS 'Mã xác minh email dùng một lần, chỉ lưu băm; hiệu lực 24 giờ (NFR-04.7). Nguồn: CLASS-01, REQ-AUTH-002';

-- -----------------------------------------------------------------------------
-- 5. password_reset_tokens  (hiệu lực 10 phút, dùng một lần - NFR-04.8)
-- -----------------------------------------------------------------------------
CREATE TABLE password_reset_tokens (
    id          UUID         NOT NULL DEFAULT gen_random_uuid(),
    account_id  UUID         NOT NULL,
    token_hash  CHAR(64)     NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    used_at     TIMESTAMPTZ,

    CONSTRAINT pk_password_reset_tokens PRIMARY KEY (id),
    CONSTRAINT fk_password_reset_tokens_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_password_reset_tokens_token_hash UNIQUE (token_hash),
    CONSTRAINT chk_password_reset_tokens_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_password_reset_tokens_expiry CHECK (expires_at > created_at),
    CONSTRAINT chk_password_reset_tokens_used CHECK (used_at IS NULL OR used_at >= created_at)
);
CREATE UNIQUE INDEX uq_password_reset_tokens_account_unused
    ON password_reset_tokens (account_id) WHERE used_at IS NULL;
CREATE INDEX idx_password_reset_tokens_expires_at ON password_reset_tokens (expires_at);

COMMENT ON TABLE password_reset_tokens IS 'Mã đặt lại mật khẩu dùng một lần, chỉ lưu băm; hiệu lực 10 phút (NFR-04.8). Nguồn: CLASS-01, REQ-AUTH-006';

-- -----------------------------------------------------------------------------
-- 6. Trigger sau cùng: thu hồi phiên khi SUSPENDED / DELETED (BR-22, BR-25a, NFR-04.6)
--    Đặt cuối file vì phụ thuộc các bảng token ở trên.
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_accounts_revoke_sessions() RETURNS trigger AS $$
BEGIN
    UPDATE refresh_tokens
       SET revoked_at = now()
     WHERE account_id = NEW.id AND revoked_at IS NULL;

    IF NEW.status = 'DELETED' THEN
        -- BR-25c: xóa mọi thông tin đăng nhập, gồm Passkey và token một lần
        DELETE FROM passkeys                   WHERE account_id = NEW.id;
        DELETE FROM email_verification_tokens  WHERE account_id = NEW.id;
        DELETE FROM password_reset_tokens      WHERE account_id = NEW.id;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_accounts_revoke_sessions
    AFTER UPDATE OF status ON accounts
    FOR EACH ROW
    WHEN (NEW.status IN ('SUSPENDED', 'DELETED') AND OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION fn_accounts_revoke_sessions();

-- Nguồn: 02_doctor_verification.sql
-- =============================================================================
-- MediQ - Phase 4 - 02_doctor_verification.sql
-- Phân hệ Doctor Verification: doctor_verifications, license_files,
--                              verification_history_entries, doctor_profiles
-- Người viết: Đạt | PostgreSQL 16 | Chạy SAU 01_identity_auth.sql
-- Nguồn: CLASS-02, SRS (BR-28, BR-31, BR-32, BR-33; NFR-06.4/8/9/13),
--        STD-03. Phần FTS tiếng Việt: xem 02-Doctor-Verification-Search.md.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. doctor_verifications
-- -----------------------------------------------------------------------------
CREATE TABLE doctor_verifications (
    id                      UUID          NOT NULL DEFAULT gen_random_uuid(),
    account_id              UUID          NOT NULL,
    type                    VARCHAR(20)   NOT NULL,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    -- Dữ liệu định danh: bị xóa vĩnh viễn khi tài khoản DELETED (BR-28) -> nullable có điều kiện
    license_number          VARCHAR(50),
    specialty               VARCHAR(100),
    professional_title      VARCHAR(100),
    workplace               VARCHAR(200),
    practice_start_year     SMALLINT,
    consented_at            TIMESTAMPTZ   NOT NULL,           -- BR-31
    consent_version         VARCHAR(20)   NOT NULL,           -- BR-31
    rejection_reason        VARCHAR(1000),
    revocation_reason       VARCHAR(1000),
    submitted_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    decided_at              TIMESTAMPTZ,
    license_files_purge_at  TIMESTAMPTZ,                      -- BR-33: decided_at + 30 ngày
    license_files_purge_started_at TIMESTAMPTZ,                -- Job đã nhận xử lý, REOPEN không còn hợp lệ
    identity_purged_at      TIMESTAMPTZ,                      -- BR-28: đã xóa dữ liệu định danh

    CONSTRAINT pk_doctor_verifications PRIMARY KEY (id),
    CONSTRAINT fk_doctor_verifications_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_doctor_verifications_type
        CHECK (type IN ('NEW', 'RESUBMISSION', 'UPDATE')),
    CONSTRAINT chk_doctor_verifications_status
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED')),
    -- Hoặc đủ 5 trường định danh, hoặc đã bị xóa sạch (BR-28)
    CONSTRAINT chk_doctor_verifications_identity CHECK (
        (identity_purged_at IS NULL
            AND license_number IS NOT NULL AND specialty IS NOT NULL
            AND professional_title IS NOT NULL AND workplace IS NOT NULL
            AND practice_start_year IS NOT NULL)
        OR
        (identity_purged_at IS NOT NULL
            AND license_number IS NULL AND specialty IS NULL
            AND professional_title IS NULL AND workplace IS NULL
            AND practice_start_year IS NULL)
    ),
    CONSTRAINT chk_doctor_verifications_text_not_blank CHECK (
        (license_number     IS NULL OR char_length(btrim(license_number))     >= 1) AND
        (specialty          IS NULL OR char_length(btrim(specialty))          >= 1) AND
        (professional_title IS NULL OR char_length(btrim(professional_title)) >= 1) AND
        (workplace          IS NULL OR char_length(btrim(workplace))          >= 1)
    ),
    -- NFR-06.4: không lớn hơn năm hiện tại -> trigger bên dưới; CHECK chỉ chặn giá trị vô lý
    CONSTRAINT chk_doctor_verifications_year
        CHECK (practice_start_year IS NULL OR practice_start_year BETWEEN 1900 AND 2100),
    CONSTRAINT chk_doctor_verifications_consent_version
        CHECK (char_length(btrim(consent_version)) >= 1),
    -- Lý do bắt buộc theo trạng thái (CLASS-02)
    CONSTRAINT chk_doctor_verifications_rejection_reason CHECK (
        status <> 'REJECTED'
        OR (rejection_reason IS NOT NULL AND char_length(btrim(rejection_reason)) >= 1)
    ),
    CONSTRAINT chk_doctor_verifications_revocation_reason CHECK (
        status <> 'REVOKED'
        OR (revocation_reason IS NOT NULL AND char_length(btrim(revocation_reason)) >= 1)
    ),
    -- decided_at: có khi đã quyết định, không có khi đang PENDING; PENDING giữ ảnh nên chưa có lịch purge
    CONSTRAINT chk_doctor_verifications_decided CHECK (
        (status NOT IN ('APPROVED', 'REJECTED', 'REVOKED') OR decided_at IS NOT NULL)
        AND (status <> 'PENDING' OR (decided_at IS NULL AND license_files_purge_at IS NULL))
    ),
    CONSTRAINT chk_doctor_verifications_purge_started CHECK (
        license_files_purge_started_at IS NULL
        OR (status <> 'PENDING' AND license_files_purge_at IS NOT NULL)
    )
);

-- Mỗi tài khoản tối đa một hồ sơ PENDING (CLASS-02, BR-04)
CREATE UNIQUE INDEX uq_doctor_verifications_account_pending
    ON doctor_verifications (account_id) WHERE status = 'PENDING';
-- Lịch sử hồ sơ của một người dùng
CREATE INDEX idx_doctor_verifications_account_submitted
    ON doctor_verifications (account_id, submitted_at DESC);
-- Hàng đợi Admin (offset): theo trạng thái, cũ trước
CREATE INDEX idx_doctor_verifications_status_submitted
    ON doctor_verifications (status, submitted_at, id);
-- Job purge giấy phép (BR-33)
CREATE INDEX idx_doctor_verifications_purge_at
    ON doctor_verifications (license_files_purge_at) WHERE license_files_purge_at IS NOT NULL;

COMMENT ON TABLE  doctor_verifications IS 'Hồ sơ xác minh bác sĩ. Nguồn: CLASS-02, STD-03, BR-04/28/31/33';
COMMENT ON COLUMN doctor_verifications.license_files_purge_at IS 'Trigger gán = decided_at + 30 ngày khi APPROVED/REJECTED; NULL khi PENDING (BR-33)';
COMMENT ON COLUMN doctor_verifications.license_files_purge_started_at IS 'Mốc job nhận purge trước khi gọi MinIO. Giữ lại để chặn REOPEN và truy cập tệp trong khi purge hoặc retry (STD-03, BR-33)';
COMMENT ON COLUMN doctor_verifications.identity_purged_at IS 'Khác NULL: số giấy phép, chuyên khoa, chức danh, nơi công tác, năm hành nghề đã bị xóa vĩnh viễn (BR-28)';
COMMENT ON COLUMN doctor_verifications.decided_at IS 'Thời điểm quyết định gần nhất (approve/reject/revoke); không đổi purge_at khi REVOKED';

-- Trigger: năm hành nghề không lớn hơn năm hiện tại (NFR-06.4) + lịch purge 30 ngày (BR-33)
CREATE OR REPLACE FUNCTION fn_doctor_verifications_before_write() RETURNS trigger AS $$
BEGIN
    IF NEW.practice_start_year IS NOT NULL
       AND NEW.practice_start_year > extract(year FROM now() AT TIME ZONE 'UTC')::int THEN
        RAISE EXCEPTION 'OUT_OF_RANGE: practice_start_year % is greater than current year', NEW.practice_start_year
            USING ERRCODE = 'check_violation';
    END IF;

    IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
        IF NEW.status IN ('APPROVED', 'REJECTED') THEN
            NEW.license_files_purge_at := NEW.decided_at + interval '30 days';
        ELSIF NEW.status = 'PENDING' THEN
            NEW.license_files_purge_at := NULL;   -- REOPEN: giữ ảnh (BR-33)
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_doctor_verifications_before_write
    BEFORE INSERT OR UPDATE ON doctor_verifications
    FOR EACH ROW EXECUTE FUNCTION fn_doctor_verifications_before_write();

-- -----------------------------------------------------------------------------
-- 2. license_files (1..5 tệp mỗi hồ sơ - NFR-06.13)
-- -----------------------------------------------------------------------------
CREATE TABLE license_files (
    id                 UUID          NOT NULL DEFAULT gen_random_uuid(),
    verification_id    UUID          NOT NULL,
    object_key         VARCHAR(255)  NOT NULL,
    original_filename  VARCHAR(255),                           -- xóa cùng lúc purge (tên tệp có thể chứa họ tên)
    mime_type          VARCHAR(50)   NOT NULL,
    size_bytes         BIGINT        NOT NULL,
    uploaded_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    purged_at          TIMESTAMPTZ,

    CONSTRAINT pk_license_files PRIMARY KEY (id),
    CONSTRAINT fk_license_files_doctor_verifications FOREIGN KEY (verification_id)
        REFERENCES doctor_verifications (id) ON DELETE RESTRICT,
    CONSTRAINT uq_license_files_object_key UNIQUE (object_key),
    CONSTRAINT chk_license_files_mime_type
        CHECK (mime_type IN ('image/jpeg', 'image/png', 'image/webp', 'image/gif')),
    CONSTRAINT chk_license_files_size CHECK (size_bytes > 0 AND size_bytes <= 10485760),
    CONSTRAINT chk_license_files_purged CHECK (purged_at IS NULL OR original_filename IS NULL),
    CONSTRAINT chk_license_files_filename CHECK (
        original_filename IS NULL OR char_length(btrim(original_filename)) >= 1
    )
);
CREATE INDEX idx_license_files_verification_id ON license_files (verification_id);
CREATE INDEX idx_license_files_unpurged ON license_files (verification_id) WHERE purged_at IS NULL;

COMMENT ON TABLE  license_files IS 'Tệp giấy phép/chứng chỉ, lưu ở MinIO vùng riêng. Nguồn: CLASS-02, NFR-06.13, BR-33, CI-05';
COMMENT ON COLUMN license_files.purged_at IS 'Thời điểm job đã xóa vật lý tệp khỏi MinIO (BR-33); original_filename bị đặt NULL cùng lúc';

-- Trigger: tối đa 5 tệp / hồ sơ. Khóa dòng hồ sơ để chống race giữa các INSERT đồng thời.
CREATE OR REPLACE FUNCTION fn_license_files_limit() RETURNS trigger AS $$
BEGIN
    PERFORM 1 FROM doctor_verifications WHERE id = NEW.verification_id FOR NO KEY UPDATE;
    IF (SELECT count(*) FROM license_files WHERE verification_id = NEW.verification_id) >= 5 THEN
        RAISE EXCEPTION 'TOO_MANY_ITEMS: verification % already has 5 license files', NEW.verification_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_license_files_limit
    BEFORE INSERT ON license_files
    FOR EACH ROW EXECUTE FUNCTION fn_license_files_limit();

-- Trigger hoãn đến COMMIT: hồ sơ mới phải có ít nhất 1 tệp (NFR-06.13).
-- Service INSERT hồ sơ và tệp trong cùng một transaction.
CREATE OR REPLACE FUNCTION fn_doctor_verifications_require_files() RETURNS trigger AS $$
BEGIN
    IF NEW.identity_purged_at IS NULL
       AND NOT EXISTS (SELECT 1 FROM license_files WHERE verification_id = NEW.id) THEN
        RAISE EXCEPTION 'LICENSE_FILES_REQUIRED: verification % has no license file', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_doctor_verifications_require_files
    AFTER INSERT ON doctor_verifications
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION fn_doctor_verifications_require_files();

-- Job ghi mốc nhận purge dưới khóa của cùng dòng hồ sơ trước khi xóa MinIO.
-- REOPEN chạy trước thì trigger đặt purge_at = NULL. Nếu job nhận trước thì REOPEN bị chặn.
CREATE OR REPLACE FUNCTION fn_doctor_verifications_check_reopen() RETURNS trigger AS $$
BEGIN
    IF OLD.license_files_purge_at <= statement_timestamp()
       OR OLD.license_files_purge_started_at IS NOT NULL
       OR EXISTS (
           SELECT 1 FROM license_files
            WHERE verification_id = OLD.id AND purged_at IS NOT NULL
       ) THEN
        RAISE EXCEPTION 'CERTIFICATE_PURGED: verification % files are no longer retained', OLD.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_doctor_verifications_check_reopen
    BEFORE UPDATE OF status ON doctor_verifications
    FOR EACH ROW
    WHEN (OLD.status = 'REJECTED' AND NEW.status = 'PENDING')
    EXECUTE FUNCTION fn_doctor_verifications_check_reopen();

-- -----------------------------------------------------------------------------
-- 3. verification_history_entries (append-only)
-- -----------------------------------------------------------------------------
CREATE TABLE verification_history_entries (
    id               UUID          NOT NULL DEFAULT gen_random_uuid(),
    verification_id  UUID          NOT NULL,
    actor_id         UUID,                                      -- NULL = hệ thống
    action           VARCHAR(20)   NOT NULL,
    from_status      VARCHAR(20),                               -- NULL chỉ khi action = SUBMITTED
    to_status        VARCHAR(20)   NOT NULL,
    reason           VARCHAR(1000),
    occurred_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_verification_history_entries PRIMARY KEY (id),
    CONSTRAINT fk_verification_history_entries_doctor_verifications FOREIGN KEY (verification_id)
        REFERENCES doctor_verifications (id) ON DELETE RESTRICT,
    CONSTRAINT fk_verification_history_entries_actor FOREIGN KEY (actor_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_verification_history_entries_action
        CHECK (action IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED', 'REOPENED')),
    CONSTRAINT chk_verification_history_entries_from_status
        CHECK (from_status IS NULL OR from_status IN ('PENDING', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED')),
    CONSTRAINT chk_verification_history_entries_to_status
        CHECK (to_status IN ('PENDING', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED')),
    CONSTRAINT chk_verification_history_entries_from_required
        CHECK (from_status IS NOT NULL OR action = 'SUBMITTED')
);
CREATE INDEX idx_verification_history_entries_verification
    ON verification_history_entries (verification_id, occurred_at, id);
CREATE INDEX idx_verification_history_entries_actor
    ON verification_history_entries (actor_id) WHERE actor_id IS NOT NULL;

COMMENT ON TABLE verification_history_entries IS 'Nhật ký vòng đời hồ sơ xác minh, bất biến (INSERT/SELECT). Chỉ giữ thời điểm, trạng thái, loại, lý do - không chép dữ liệu định danh (BR-28). Nguồn: CLASS-02';

CREATE TRIGGER trg_verification_history_entries_immutable
    BEFORE UPDATE OR DELETE ON verification_history_entries
    FOR EACH ROW EXECUTE FUNCTION fn_prevent_mutation();
CREATE TRIGGER trg_verification_history_entries_no_truncate
    BEFORE TRUNCATE ON verification_history_entries
    FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_mutation();

-- -----------------------------------------------------------------------------
-- 4. doctor_profiles
-- -----------------------------------------------------------------------------
CREATE TABLE doctor_profiles (
    id                   UUID          NOT NULL DEFAULT gen_random_uuid(),
    account_id           UUID          NOT NULL,
    license_number       VARCHAR(50)   NOT NULL,
    specialty            VARCHAR(100)  NOT NULL,
    professional_title   VARCHAR(100)  NOT NULL,
    workplace            VARCHAR(200)  NOT NULL,
    practice_start_year  SMALLINT      NOT NULL,
    hidden               BOOLEAN       NOT NULL DEFAULT false,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ,

    CONSTRAINT pk_doctor_profiles PRIMARY KEY (id),
    CONSTRAINT fk_doctor_profiles_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uq_doctor_profiles_account_id UNIQUE (account_id),
    CONSTRAINT chk_doctor_profiles_year CHECK (practice_start_year BETWEEN 1900 AND 2100),
    CONSTRAINT chk_doctor_profiles_text_not_blank CHECK (
        char_length(btrim(license_number)) >= 1 AND char_length(btrim(specialty)) >= 1
        AND char_length(btrim(professional_title)) >= 1 AND char_length(btrim(workplace)) >= 1
    )
);
-- Danh mục bác sĩ (không gồm hồ sơ đang ẩn - BR-32)
CREATE INDEX idx_doctor_profiles_visible ON doctor_profiles (created_at DESC, id DESC) WHERE hidden = false;

COMMENT ON TABLE  doctor_profiles IS 'Hồ sơ chuyên môn công khai, cập nhật khi một hồ sơ được APPROVE (NFR-06.9). Nguồn: CLASS-02, BR-32, FR-11';
COMMENT ON COLUMN doctor_profiles.hidden IS 'Bác sĩ tự ẩn (BR-32). Không tự đặt true khi REVOKED: SRS giữ Profile hiển thị kèm nhãn "Không còn được xác minh"';

CREATE TRIGGER trg_doctor_profiles_set_updated_at
    BEFORE UPDATE ON doctor_profiles
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

-- -----------------------------------------------------------------------------
-- 5. Khi tài khoản chuyển sang DELETED (BR-28)
--    Gắn vào bảng accounts của file 01; đặt ở đây vì phụ thuộc các bảng DV.
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_accounts_cleanup_doctor_data() RETURNS trigger AS $$
BEGIN
    -- (1) Hồ sơ PENDING -> CANCELLED, ghi lịch sử
    WITH cancelled AS (
        UPDATE doctor_verifications
           SET status = 'CANCELLED'
         WHERE account_id = NEW.id AND status = 'PENDING'
        RETURNING id
    )
    INSERT INTO verification_history_entries (verification_id, actor_id, action, from_status, to_status, reason)
    SELECT id, NULL, 'CANCELLED', 'PENDING', 'CANCELLED', 'ACCOUNT_DELETED' FROM cancelled;

    -- (2) Xóa dữ liệu định danh, hẹn purge ngay các tệp giấy phép (job BR-33 sẽ xóa tệp trong MinIO)
    UPDATE doctor_verifications
       SET license_number = NULL, specialty = NULL, professional_title = NULL,
           workplace = NULL, practice_start_year = NULL,
           identity_purged_at = now(),
           license_files_purge_at = now()
     WHERE account_id = NEW.id AND identity_purged_at IS NULL;

    -- (3) Gỡ Doctor Profile
    DELETE FROM doctor_profiles WHERE account_id = NEW.id;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_accounts_cleanup_doctor_data
    AFTER UPDATE OF status ON accounts
    FOR EACH ROW
    WHEN (NEW.status = 'DELETED' AND OLD.status IS DISTINCT FROM 'DELETED')
    EXECUTE FUNCTION fn_accounts_cleanup_doctor_data();

-- Nguồn: 03_content_image.sql
-- MediQ | PH4-04, Chặng 2 | Content & Media | PostgreSQL 16
-- Tác giả: Bình | Reviewer: Khoa
-- Chạy sau 01_identity_auth.sql để dùng accounts, các hàm chung, unaccent và pg_trgm.

CREATE TABLE questions (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_questions PRIMARY KEY,
    author_id UUID NOT NULL CONSTRAINT fk_questions_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    title VARCHAR(300) NOT NULL,
    body TEXT NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    delete_reason VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chk_questions_title CHECK (title ~ '[^[:space:]]'),
    CONSTRAINT chk_questions_body CHECK (char_length(body) <= 10000 AND body ~ '[^[:space:]]'),
    CONSTRAINT chk_questions_status CHECK (status IN ('ACTIVE', 'DELETED')),
    CONSTRAINT chk_questions_deleted CHECK (
        (status = 'DELETED') = (deleted_at IS NOT NULL)
        AND (status = 'DELETED') = (delete_reason IS NOT NULL)
        AND (delete_reason IS NULL OR delete_reason IN ('USER_DELETED', 'ADMIN_REMOVED'))
    )
);

CREATE TABLE articles (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_articles PRIMARY KEY,
    author_id UUID NOT NULL CONSTRAINT fk_articles_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    title VARCHAR(300) NOT NULL,
    body TEXT NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    delete_reason VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chk_articles_title CHECK (title ~ '[^[:space:]]'),
    CONSTRAINT chk_articles_body CHECK (char_length(body) <= 50000 AND body ~ '[^[:space:]]'),
    CONSTRAINT chk_articles_status CHECK (status IN ('ACTIVE', 'DELETED')),
    CONSTRAINT chk_articles_deleted CHECK (
        (status = 'DELETED') = (deleted_at IS NOT NULL)
        AND (status = 'DELETED') = (delete_reason IS NOT NULL)
        AND (delete_reason IS NULL OR delete_reason IN ('USER_DELETED', 'ADMIN_REMOVED'))
    )
);

-- Comment được thiết kế ở 04-Social-Notification.md và khai báo ở đây theo ERD tổng thể.
CREATE TABLE comments (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_comments PRIMARY KEY,
    author_id UUID NOT NULL CONSTRAINT fk_comments_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    question_id UUID CONSTRAINT fk_comments_questions REFERENCES questions (id) ON DELETE RESTRICT,
    article_id UUID CONSTRAINT fk_comments_articles REFERENCES articles (id) ON DELETE RESTRICT,
    parent_comment_id UUID,
    root_type VARCHAR(50) GENERATED ALWAYS AS (
        CASE WHEN question_id IS NOT NULL THEN 'QUESTION' ELSE 'ARTICLE' END
    ) STORED NOT NULL,
    root_id UUID GENERATED ALWAYS AS (coalesce(question_id, article_id)) STORED NOT NULL,
    content VARCHAR(2000) NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    delete_reason VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chk_comments_content CHECK (content ~ '[^[:space:]]'),
    CONSTRAINT chk_comments_root CHECK ((question_id IS NOT NULL) <> (article_id IS NOT NULL)),
    CONSTRAINT chk_comments_parent CHECK (parent_comment_id <> id),
    CONSTRAINT uq_comments_id_question_id UNIQUE (id, question_id),
    CONSTRAINT uq_comments_id_article_id UNIQUE (id, article_id),
    -- MATCH SIMPLE bỏ qua FK của loại root còn lại. FK phù hợp buộc parent cùng root.
    CONSTRAINT fk_comments_parent_question FOREIGN KEY (parent_comment_id, question_id)
        REFERENCES comments (id, question_id) ON DELETE RESTRICT,
    CONSTRAINT fk_comments_parent_article FOREIGN KEY (parent_comment_id, article_id)
        REFERENCES comments (id, article_id) ON DELETE RESTRICT,
    CONSTRAINT chk_comments_status CHECK (status IN ('ACTIVE', 'DELETED')),
    CONSTRAINT chk_comments_deleted CHECK (
        (status = 'DELETED') = (deleted_at IS NOT NULL)
        AND (status = 'DELETED') = (delete_reason IS NOT NULL)
        AND (delete_reason IS NULL
            OR delete_reason IN ('USER_DELETED', 'ADMIN_REMOVED', 'CASCADE_FROM_ROOT', 'CASCADE_FROM_PARENT'))
    )
);

CREATE TABLE tags (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_tags PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chk_tags_name CHECK (name ~ '[^[:space:]]' AND name = btrim(name))
);

CREATE TABLE question_tags (
    question_id UUID NOT NULL CONSTRAINT fk_question_tags_questions REFERENCES questions (id) ON DELETE CASCADE,
    tag_id UUID NOT NULL CONSTRAINT fk_question_tags_tags REFERENCES tags (id) ON DELETE RESTRICT,
    CONSTRAINT pk_question_tags PRIMARY KEY (question_id, tag_id)
);

CREATE TABLE article_tags (
    article_id UUID NOT NULL CONSTRAINT fk_article_tags_articles REFERENCES articles (id) ON DELETE CASCADE,
    tag_id UUID NOT NULL CONSTRAINT fk_article_tags_tags REFERENCES tags (id) ON DELETE RESTRICT,
    CONSTRAINT pk_article_tags PRIMARY KEY (article_id, tag_id)
);

CREATE TABLE revisions (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_revisions PRIMARY KEY,
    editor_id UUID NOT NULL CONSTRAINT fk_revisions_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    content_type VARCHAR(50) NOT NULL,
    content_id UUID NOT NULL,
    number INTEGER NOT NULL,
    title_snapshot VARCHAR(300),
    body_snapshot TEXT NOT NULL,
    image_ids UUID[] NOT NULL DEFAULT ARRAY[]::UUID[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_revisions_content_type_content_id_number UNIQUE (content_type, content_id, number),
    CONSTRAINT chk_revisions_content_type CHECK (content_type IN ('QUESTION', 'ARTICLE', 'COMMENT')),
    CONSTRAINT chk_revisions_number CHECK (number > 0),
    CONSTRAINT chk_revisions_title CHECK (
        (content_type = 'COMMENT' AND title_snapshot IS NULL)
        OR (content_type IN ('QUESTION', 'ARTICLE') AND title_snapshot IS NOT NULL AND title_snapshot ~ '[^[:space:]]')
    ),
    CONSTRAINT chk_revisions_body CHECK (
        body_snapshot ~ '[^[:space:]]'
        AND char_length(body_snapshot) <= CASE content_type
            WHEN 'QUESTION' THEN 10000 WHEN 'ARTICLE' THEN 50000 ELSE 2000 END
    ),
    CONSTRAINT chk_revisions_image_ids CHECK (
        CASE WHEN coalesce(array_ndims(image_ids), 1) = 1 THEN
            array_position(image_ids, NULL) IS NULL
            AND cardinality(image_ids) <= CASE content_type
                WHEN 'QUESTION' THEN 5 WHEN 'ARTICLE' THEN 20 ELSE 3 END
        ELSE FALSE END
    )
);

CREATE TABLE images (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_images PRIMARY KEY,
    uploader_id UUID NOT NULL CONSTRAINT fk_images_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    owner_type VARCHAR(50),
    owner_id UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    original_key VARCHAR(255) NOT NULL,
    display_key VARCHAR(255) NOT NULL,
    thumbnail_key VARCHAR(255) NOT NULL,
    mime_type VARCHAR(30) NOT NULL,
    size_bytes BIGINT NOT NULL,
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    detached_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chk_images_status CHECK (status IN ('PENDING', 'CONFIRMED', 'DETACHED', 'ORPHANED', 'SOFT_DELETED')),
    CONSTRAINT chk_images_owner CHECK (
        (owner_type IS NULL) = (owner_id IS NULL)
        AND (owner_type IN ('QUESTION', 'ARTICLE', 'COMMENT') OR owner_type IS NULL)
        AND (owner_id IS NOT NULL) = (status IN ('CONFIRMED', 'DETACHED', 'SOFT_DELETED'))
    ),
    CONSTRAINT chk_images_keys CHECK (
        original_key ~ '[^[:space:]]' AND display_key ~ '[^[:space:]]' AND thumbnail_key ~ '[^[:space:]]'
        AND original_key <> display_key AND original_key <> thumbnail_key AND display_key <> thumbnail_key
    ),
    CONSTRAINT chk_images_mime_type CHECK (mime_type IN ('image/jpeg', 'image/png', 'image/webp', 'image/gif')),
    CONSTRAINT chk_images_size_bytes CHECK (size_bytes BETWEEN 1 AND 10485760),
    CONSTRAINT chk_images_detached CHECK (
        (status = 'DETACHED' AND detached_at IS NOT NULL)
        OR status = 'SOFT_DELETED'
        OR (status IN ('PENDING', 'CONFIRMED', 'ORPHANED') AND detached_at IS NULL)
    ),
    CONSTRAINT chk_images_deleted CHECK ((status = 'SOFT_DELETED') = (deleted_at IS NOT NULL))
);

CREATE INDEX idx_questions_author_id ON questions (author_id);
CREATE INDEX idx_questions_feed ON questions (created_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_articles_author_id ON articles (author_id);
CREATE INDEX idx_articles_feed ON articles (created_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_comments_author_id ON comments (author_id);
CREATE INDEX idx_comments_question_id ON comments (question_id) WHERE question_id IS NOT NULL;
CREATE INDEX idx_comments_article_id ON comments (article_id) WHERE article_id IS NOT NULL;
CREATE INDEX idx_comments_parent_comment_id ON comments (parent_comment_id) WHERE parent_comment_id IS NOT NULL;
CREATE INDEX idx_comments_root_comment_feed ON comments (root_type, root_id, created_at DESC, id DESC)
    WHERE parent_comment_id IS NULL AND deleted_at IS NULL;
CREATE INDEX idx_comments_reply_feed ON comments (parent_comment_id, created_at DESC, id DESC)
    WHERE parent_comment_id IS NOT NULL AND deleted_at IS NULL;
CREATE UNIQUE INDEX uq_tags_name_active ON tags (lower(name)) WHERE deleted_at IS NULL;
CREATE INDEX idx_question_tags_tag_id ON question_tags (tag_id);
CREATE INDEX idx_article_tags_tag_id ON article_tags (tag_id);
CREATE INDEX idx_revisions_editor_id ON revisions (editor_id);
CREATE INDEX idx_images_uploader_id ON images (uploader_id);
CREATE INDEX idx_images_uploader_pending ON images (uploader_id) WHERE status = 'PENDING';
CREATE INDEX idx_images_status_uploaded_at ON images (status, uploaded_at, id)
    WHERE status IN ('PENDING', 'ORPHANED');
CREATE INDEX idx_images_owner_type_owner_id ON images (owner_type, owner_id);

-- Chỉ sửa nội dung mới ghi updated_at. Lưu cả trường văn bản khi chỉ thay tag/ảnh.
CREATE TRIGGER trg_questions_updated_at BEFORE UPDATE OF title, body ON questions
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();
CREATE TRIGGER trg_articles_updated_at BEFORE UPDATE OF title, body ON articles
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();
CREATE TRIGGER trg_comments_updated_at BEFORE UPDATE OF content ON comments
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_revisions_immutable BEFORE UPDATE OR DELETE ON revisions
    FOR EACH ROW EXECUTE FUNCTION fn_prevent_mutation();

CREATE FUNCTION fn_check_image_lifecycle() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status = 'PENDING' THEN
            RETURN NEW;
        END IF;
    ELSIF TG_OP = 'DELETE' THEN
        IF OLD.status = 'ORPHANED' THEN
            RETURN OLD;
        END IF;
    ELSIF (NEW.id, NEW.uploader_id, NEW.original_key, NEW.display_key, NEW.thumbnail_key,
            NEW.mime_type, NEW.size_bytes, NEW.uploaded_at)
        IS NOT DISTINCT FROM
        (OLD.id, OLD.uploader_id, OLD.original_key, OLD.display_key, OLD.thumbnail_key,
            OLD.mime_type, OLD.size_bytes, OLD.uploaded_at)
        AND (OLD.owner_id IS NULL OR (NEW.owner_type, NEW.owner_id) = (OLD.owner_type, OLD.owner_id))
        AND (OLD.detached_at IS NULL OR NEW.detached_at IS NOT DISTINCT FROM OLD.detached_at)
        AND (OLD.deleted_at IS NULL OR NEW.deleted_at IS NOT DISTINCT FROM OLD.deleted_at)
        AND (
            NEW.status = OLD.status
            OR (OLD.status = 'PENDING' AND NEW.status IN ('CONFIRMED', 'ORPHANED'))
            OR (OLD.status = 'CONFIRMED' AND NEW.status IN ('DETACHED', 'SOFT_DELETED'))
            OR (OLD.status = 'DETACHED' AND NEW.status = 'SOFT_DELETED')
        ) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Thao tác không hợp lệ trong vòng đời Image'
        USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER trg_images_lifecycle BEFORE INSERT OR UPDATE OR DELETE ON images
    FOR EACH ROW EXECUTE FUNCTION fn_check_image_lifecycle();

CREATE FUNCTION fn_check_content_lifecycle() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Nội dung chỉ được xóa mềm' USING ERRCODE = 'check_violation';
    ELSIF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' THEN
            RAISE EXCEPTION 'Nội dung phải được tạo ở trạng thái ACTIVE' USING ERRCODE = 'check_violation';
        END IF;
    ELSIF OLD.status = 'DELETED' THEN
        RAISE EXCEPTION 'Không thể sửa hoặc khôi phục nội dung đã xóa' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_questions_content_lifecycle BEFORE INSERT OR UPDATE OR DELETE ON questions
    FOR EACH ROW EXECUTE FUNCTION fn_check_content_lifecycle();
CREATE TRIGGER trg_articles_content_lifecycle BEFORE INSERT OR UPDATE OR DELETE ON articles
    FOR EACH ROW EXECUTE FUNCTION fn_check_content_lifecycle();
CREATE TRIGGER trg_comments_content_lifecycle BEFORE INSERT OR UPDATE OR DELETE ON comments
    FOR EACH ROW EXECUTE FUNCTION fn_check_content_lifecycle();

CREATE FUNCTION fn_check_comment_placement() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Không thể đổi root hoặc parent của Comment'
            USING ERRCODE = 'check_violation';
    END IF;

    IF NEW.question_id IS NOT NULL THEN
        PERFORM 1 FROM questions WHERE id = NEW.question_id AND deleted_at IS NULL FOR SHARE;
    ELSE
        PERFORM 1 FROM articles WHERE id = NEW.article_id AND deleted_at IS NULL FOR SHARE;
    END IF;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Root của Comment không còn hoạt động' USING ERRCODE = 'check_violation';
    END IF;

    -- Parent phải có trước khi INSERT, nên một lô INSERT không thể dựng chu trình.
    IF NEW.parent_comment_id IS NOT NULL THEN
        PERFORM 1 FROM comments WHERE id = NEW.parent_comment_id AND deleted_at IS NULL FOR SHARE;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Parent của Comment không còn hoạt động' USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_comments_check_root_and_parent BEFORE INSERT ON comments
    FOR EACH ROW EXECUTE FUNCTION fn_check_comment_placement();
CREATE TRIGGER trg_comments_keep_placement BEFORE UPDATE ON comments FOR EACH ROW
    WHEN (NEW.question_id IS DISTINCT FROM OLD.question_id
        OR NEW.article_id IS DISTINCT FROM OLD.article_id
        OR NEW.parent_comment_id IS DISTINCT FROM OLD.parent_comment_id)
    EXECUTE FUNCTION fn_check_comment_placement();

CREATE FUNCTION fn_cascade_root_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'questions' THEN
        UPDATE comments SET status = 'DELETED', deleted_at = NEW.deleted_at, delete_reason = 'CASCADE_FROM_ROOT'
        WHERE question_id = NEW.id AND deleted_at IS NULL;
    ELSE
        UPDATE comments SET status = 'DELETED', deleted_at = NEW.deleted_at, delete_reason = 'CASCADE_FROM_ROOT'
        WHERE article_id = NEW.id AND deleted_at IS NULL;
    END IF;

    UPDATE images SET status = 'SOFT_DELETED', deleted_at = NEW.deleted_at
    WHERE owner_type = TG_ARGV[0] AND owner_id = NEW.id AND status IN ('CONFIRMED', 'DETACHED');
    RETURN NULL;
END;
$$;

CREATE FUNCTION fn_cascade_comment_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    -- Root cascade đã xử lý cả cây. Comment cascade đã chọn toàn bộ hậu duệ.
    IF NEW.delete_reason IN ('USER_DELETED', 'ADMIN_REMOVED') THEN
        WITH RECURSIVE descendants (id) AS (
            SELECT id FROM comments WHERE parent_comment_id = NEW.id
            UNION ALL
            SELECT child.id FROM comments child JOIN descendants parent ON child.parent_comment_id = parent.id
        )
        UPDATE comments SET status = 'DELETED', deleted_at = NEW.deleted_at, delete_reason = 'CASCADE_FROM_PARENT'
        WHERE id IN (SELECT id FROM descendants) AND deleted_at IS NULL;
    END IF;

    UPDATE images SET status = 'SOFT_DELETED', deleted_at = NEW.deleted_at
    WHERE owner_type = 'COMMENT' AND owner_id = NEW.id AND status IN ('CONFIRMED', 'DETACHED');
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_questions_cascade_delete AFTER UPDATE OF deleted_at ON questions FOR EACH ROW
    WHEN (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
    EXECUTE FUNCTION fn_cascade_root_deletion('QUESTION');
CREATE TRIGGER trg_articles_cascade_delete AFTER UPDATE OF deleted_at ON articles FOR EACH ROW
    WHEN (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
    EXECUTE FUNCTION fn_cascade_root_deletion('ARTICLE');
CREATE TRIGGER trg_comments_cascade_delete AFTER UPDATE OF deleted_at ON comments FOR EACH ROW
    WHEN (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
    EXECUTE FUNCTION fn_cascade_comment_deletion();

COMMENT ON TABLE questions IS 'Câu hỏi y tế (CLASS-03 Question, REQ-SOC-001..004, STD-02). Không có biểu quyết trực tiếp.';
COMMENT ON TABLE articles IS 'Bài viết chuyên môn do bác sĩ đã xác minh đăng (CLASS-03 Article, REQ-SOC-005..008, STD-02).';
COMMENT ON COLUMN articles.score IS 'Số UPVOTE trừ số DOWNVOTE. Cập nhật cùng giao dịch ghi Vote.';
COMMENT ON TABLE comments IS 'Cây bình luận và trả lời với đúng một gốc (CLASS-03 Comment, REQ-SOC-009..012, BR-09, STD-02).';
COMMENT ON COLUMN comments.root_id IS 'ID gốc sinh từ question_id hoặc article_id.';
COMMENT ON COLUMN comments.score IS 'Số UPVOTE trừ số DOWNVOTE. Cập nhật cùng giao dịch ghi Vote.';
COMMENT ON TABLE tags IS 'Nhãn y tế (CLASS-03 Tag, REQ-SOC-019, BR-17). Xóa mềm giữ nguyên các liên kết đã có.';
COMMENT ON TABLE question_tags IS 'Liên kết Question và Tag (CLASS-03, REQ-SOC-001..002, BR-17).';
COMMENT ON TABLE article_tags IS 'Liên kết Article và Tag (CLASS-03, REQ-SOC-005..006, BR-17).';
COMMENT ON TABLE revisions IS 'Lịch sử bất biến của văn bản và ảnh theo từng phiên bản (CLASS-03 Revision, REQ-SOC-013, BR-16).';
COMMENT ON COLUMN revisions.image_ids IS 'Danh sách UUID ảnh theo thứ tự của bản chụp.';
COMMENT ON TABLE images IS 'Metadata ảnh cộng đồng (CLASS-03 Image, REQ-SOC-020..022, STD-05, CI-05, NFR-10). Binary lưu trên MinIO.';
COMMENT ON COLUMN images.owner_id IS 'ID nội dung sở hữu. Rỗng với ảnh PENDING hoặc ORPHANED.';
COMMENT ON COLUMN images.original_key IS 'Khóa nội bộ của ảnh gốc. URL do tầng phục vụ ảnh tạo.';

-- Full-Text Search tiếng Việt theo 02-Doctor-Verification-Search.md, mục B2.
-- Hàm fn_unaccent_immutable và hai extension được khai báo trong 01_identity_auth.sql.
ALTER TABLE questions ADD COLUMN search_vector tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('simple', fn_unaccent_immutable(coalesce(title, ''))), 'A') ||
    setweight(to_tsvector('simple', fn_unaccent_immutable(coalesce(body, ''))), 'B')
) STORED;
CREATE INDEX idx_questions_search_vector ON questions USING GIN (search_vector);
CREATE INDEX idx_questions_title_trgm ON questions USING GIN (fn_unaccent_immutable(lower(title)) gin_trgm_ops);

ALTER TABLE articles ADD COLUMN search_vector tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('simple', fn_unaccent_immutable(coalesce(title, ''))), 'A') ||
    setweight(to_tsvector('simple', fn_unaccent_immutable(coalesce(body, ''))), 'B')
) STORED;
CREATE INDEX idx_articles_search_vector ON articles USING GIN (search_vector);
CREATE INDEX idx_articles_title_trgm ON articles USING GIN (fn_unaccent_immutable(lower(title)) gin_trgm_ops);

CREATE INDEX idx_tags_name_trgm ON tags USING GIN (fn_unaccent_immutable(lower(name)) gin_trgm_ops);

COMMENT ON COLUMN questions.search_vector IS 'Vector tìm kiếm bỏ dấu, trọng số A cho tiêu đề và B cho nội dung.';
COMMENT ON COLUMN articles.search_vector IS 'Vector tìm kiếm bỏ dấu, trọng số A cho tiêu đề và B cho nội dung.';

-- Nguồn: 04_social_notification.sql
-- MediQ | PH4-04, Chặng 2 | Social & Notification | PostgreSQL 16
-- Tác giả: Bình | Reviewer: Khoa
-- Chạy sau 03_content_image.sql. Bảng comments được khai báo trong script 03.

CREATE TABLE votes (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_votes PRIMARY KEY,
    account_id UUID CONSTRAINT fk_votes_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    target_type VARCHAR(50) NOT NULL,
    target_id UUID NOT NULL,
    state VARCHAR(8) NOT NULL DEFAULT 'NONE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ,
    CONSTRAINT uq_votes_account_id_target_type_target_id UNIQUE (account_id, target_type, target_id),
    CONSTRAINT chk_votes_target_type CHECK (target_type IN ('ARTICLE', 'COMMENT')),
    CONSTRAINT chk_votes_state CHECK (state IN ('UPVOTE', 'DOWNVOTE', 'NONE'))
);

CREATE TABLE bookmarks (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_bookmarks PRIMARY KEY,
    account_id UUID NOT NULL CONSTRAINT fk_bookmarks_accounts REFERENCES accounts (id) ON DELETE RESTRICT,
    target_type VARCHAR(50) NOT NULL,
    target_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_bookmarks_account_id_target_type_target_id UNIQUE (account_id, target_type, target_id),
    CONSTRAINT chk_bookmarks_target_type CHECK (target_type IN ('QUESTION', 'ARTICLE'))
);

CREATE TABLE notifications (
    id UUID DEFAULT gen_random_uuid() CONSTRAINT pk_notifications PRIMARY KEY,
    recipient_id UUID NOT NULL CONSTRAINT fk_notifications_accounts_recipient REFERENCES accounts (id) ON DELETE RESTRICT,
    actor_id UUID CONSTRAINT fk_notifications_accounts_actor REFERENCES accounts (id) ON DELETE RESTRICT,
    event_id UUID NOT NULL,
    type VARCHAR(32) NOT NULL,
    title VARCHAR(200) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    related_type VARCHAR(50),
    related_id UUID,
    status VARCHAR(6) NOT NULL DEFAULT 'UNREAD',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at TIMESTAMPTZ,
    CONSTRAINT uq_notifications_event_id_recipient_id_type UNIQUE (event_id, recipient_id, type),
    CONSTRAINT chk_notifications_type CHECK (type IN (
        'COMMENT_ON_QUESTION', 'COMMENT_ON_ARTICLE', 'REPLY_TO_COMMENT',
        'VERIFICATION_APPROVED', 'VERIFICATION_REJECTED', 'VERIFICATION_REVOKED',
        'REPORT_CREATED', 'REPORT_RESOLVED', 'REPORT_REJECTED', 'REPORT_REOPENED', 'REPORT_AGAINST_YOU_RESOLVED'
    )),
    CONSTRAINT chk_notifications_title CHECK (title ~ '[^[:space:]]'),
    CONSTRAINT chk_notifications_summary CHECK (summary ~ '[^[:space:]]'),
    CONSTRAINT chk_notifications_related CHECK (
        (related_type IS NULL) = (related_id IS NULL)
        AND (related_type IN ('QUESTION', 'ARTICLE', 'COMMENT', 'DOCTOR_VERIFICATION', 'ACCOUNT') OR related_type IS NULL)
    ),
    CONSTRAINT chk_notifications_recipient CHECK (actor_id IS NULL OR actor_id <> recipient_id),
    CONSTRAINT chk_notifications_status CHECK (status IN ('UNREAD', 'READ')),
    CONSTRAINT chk_notifications_read CHECK ((status = 'READ') = (read_at IS NOT NULL))
);

-- Các UNIQUE bắt đầu bằng account_id đồng thời hỗ trợ FK và luồng xóa tài khoản.
CREATE INDEX idx_votes_target_type_target_id ON votes (target_type, target_id);
CREATE INDEX idx_votes_target_active_state ON votes (target_type, target_id, state) WHERE state <> 'NONE';
CREATE INDEX idx_bookmarks_target_type_target_id ON bookmarks (target_type, target_id);
CREATE INDEX idx_bookmarks_account_feed ON bookmarks (account_id, created_at DESC, id DESC);
CREATE INDEX idx_notifications_recipient_feed ON notifications (recipient_id, created_at DESC, id DESC);
CREATE INDEX idx_notifications_recipient_unread ON notifications (recipient_id, created_at DESC, id DESC)
    WHERE status = 'UNREAD';
CREATE INDEX idx_notifications_actor_id ON notifications (actor_id) WHERE actor_id IS NOT NULL;
CREATE INDEX idx_notifications_related_type_related_id ON notifications (related_type, related_id)
    WHERE related_type IS NOT NULL;

CREATE TRIGGER trg_votes_updated_at BEFORE UPDATE OF state ON votes FOR EACH ROW
    WHEN (OLD.state IS DISTINCT FROM NEW.state)
    EXECUTE FUNCTION fn_set_updated_at();

-- STD-06: Notification bắt đầu UNREAD và giữ thời điểm đọc lần đầu.
CREATE FUNCTION fn_check_notification_read_lifecycle() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'UNREAD' THEN
            RAISE EXCEPTION 'Thông báo mới phải ở trạng thái UNREAD' USING ERRCODE = 'check_violation';
        END IF;
    ELSIF OLD.status = 'READ'
        AND (NEW.status IS DISTINCT FROM OLD.status OR NEW.read_at IS DISTINCT FROM OLD.read_at) THEN
        RAISE EXCEPTION 'Không thể đổi trạng thái READ hoặc thời điểm đọc lần đầu'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_notifications_read_lifecycle
    BEFORE INSERT OR UPDATE OF status, read_at ON notifications
    FOR EACH ROW EXECUTE FUNCTION fn_check_notification_read_lifecycle();

-- BR-27: dọn dữ liệu Content/Social trong cùng giao dịch xóa tài khoản.
CREATE FUNCTION fn_accounts_cleanup_content_social() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE images SET status = 'ORPHANED' WHERE uploader_id = NEW.id AND status = 'PENDING';
    UPDATE votes SET account_id = NULL WHERE account_id = NEW.id;
    DELETE FROM bookmarks WHERE account_id = NEW.id;
    DELETE FROM notifications WHERE recipient_id = NEW.id;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_accounts_cleanup_content_social
    AFTER UPDATE OF status ON accounts
    FOR EACH ROW
    WHEN (NEW.status = 'DELETED' AND OLD.status IS DISTINCT FROM 'DELETED')
    EXECUTE FUNCTION fn_accounts_cleanup_content_social();

COMMENT ON TABLE votes IS 'Trạng thái bình chọn Article hoặc Comment (CLASS-03 Vote, REQ-SOC-014..015, BR-18, STD-07).';
COMMENT ON COLUMN votes.account_id IS 'Đặt NULL khi xóa tài khoản theo BR-27. Giữ nguyên đóng góp vào điểm.';
COMMENT ON COLUMN votes.state IS 'Rút bình chọn chuyển về NONE và giữ bản ghi.';
COMMENT ON TABLE bookmarks IS 'Nội dung do người dùng lưu riêng (CLASS-03 Bookmark, REQ-SOC-016..017, BR-27).';
COMMENT ON TABLE notifications IS 'Thông báo bền vững của một người nhận (CLASS-04 Notification, REQ-NTF-001..004, BR-19, STD-06).';
COMMENT ON COLUMN notifications.actor_id IS 'Tài khoản thực hiện sự kiện. NULL với thông báo của hệ thống.';
COMMENT ON COLUMN notifications.event_id IS 'Định danh ổn định của sự kiện nghiệp vụ để ghi lại an toàn khi retry.';
COMMENT ON COLUMN notifications.read_at IS 'Thời điểm chuyển từ UNREAD sang READ lần đầu.';

-- Nguồn: 05_governance.sql
-- =============================================================================
-- MediQ - Phase 4 - 05_governance.sql
-- Phân hệ Governance / Jobs: reports, audit_logs, email_outbox, job_runs, shedlock
-- Người viết: Đạt | PostgreSQL 16 | Chạy CUỐI trong schema.sql (sau 01..04)
-- Nguồn: CLASS-04, SRS (BR-20, BR-23, BR-25, BR-27, BR-29; NFR-07.1..3),
--        ADR-001 (#10, #18, #19). Thiết kế 4 job: xem 05-Governance-Jobs-Audit.md.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. reports
-- -----------------------------------------------------------------------------
CREATE TABLE reports (
    id               UUID          NOT NULL DEFAULT gen_random_uuid(),
    reporter_id      UUID          NOT NULL,
    handled_by       UUID,                                      -- Admin xử lý
    target_type      VARCHAR(20)   NOT NULL,                    -- đa hình, không FK (ADR #6)
    target_id        UUID          NOT NULL,
    reason           VARCHAR(1000) NOT NULL,
    status           VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    resolution_note  VARCHAR(1000),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    reviewed_at      TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ,

    CONSTRAINT pk_reports PRIMARY KEY (id),
    CONSTRAINT fk_reports_reporter FOREIGN KEY (reporter_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT fk_reports_handled_by FOREIGN KEY (handled_by)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_reports_target_type
        CHECK (target_type IN ('QUESTION', 'ARTICLE', 'COMMENT', 'ACCOUNT')),
    CONSTRAINT chk_reports_status
        CHECK (status IN ('PENDING', 'REVIEWING', 'RESOLVED', 'REJECTED')),
    CONSTRAINT chk_reports_reason_len CHECK (reason ~ '[^[:space:]]'),
    CONSTRAINT chk_reports_resolution_note_len
        CHECK (resolution_note IS NULL OR char_length(btrim(resolution_note)) >= 1),
    -- Ra khỏi PENDING thì phải có mốc reviewed_at (REOPEN: REJECTED → REVIEWING)
    CONSTRAINT chk_reports_reviewed CHECK (status = 'PENDING' OR reviewed_at IS NOT NULL)
);
-- Tìm Report đang mở khi nhận báo cáo mới (REQ-ADM-001). REOPEN có thể tạo thêm một Report mở (STD-04).
CREATE INDEX idx_reports_open_per_reporter_target
    ON reports (reporter_id, target_type, target_id) WHERE status IN ('PENDING', 'REVIEWING');
CREATE INDEX idx_reports_target         ON reports (target_type, target_id);
CREATE INDEX idx_reports_status_created ON reports (status, created_at DESC, id DESC);
CREATE INDEX idx_reports_reporter_id    ON reports (reporter_id);
CREATE INDEX idx_reports_handled_by     ON reports (handled_by) WHERE handled_by IS NOT NULL;

COMMENT ON TABLE  reports IS 'Báo cáo vi phạm (Question/Article/Comment/Account). Vòng đời theo STD-04, RESOLVED là cuối. Nguồn: CLASS-04, REQ-ADM-001, BR-20, NFR-06.8/13';
COMMENT ON COLUMN reports.target_id IS 'Không có FK cứng (ADR #6); Service kiểm tra tồn tại và chặn tự báo cáo (FR-08)';
COMMENT ON COLUMN reports.reporter_id IS 'Không bao giờ xuất ra DTO của bên bị báo cáo (ẩn danh người báo cáo)';

-- Khóa cùng Reporter cho SUBMIT và REOPEN. Chỉ SUBMIT áp dụng kiểm tra trùng.
CREATE OR REPLACE FUNCTION fn_reports_guard_open() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (OLD.status <> 'REJECTED' OR NEW.status <> 'REVIEWING') THEN
        RETURN NEW;
    END IF;

    PERFORM 1 FROM accounts WHERE id = NEW.reporter_id FOR NO KEY UPDATE;
    IF TG_OP = 'INSERT' AND EXISTS (
        SELECT 1 FROM reports
         WHERE reporter_id = NEW.reporter_id
           AND target_type = NEW.target_type AND target_id = NEW.target_id
           AND status IN ('PENDING', 'REVIEWING')
    ) THEN
        RAISE EXCEPTION 'REPORT_ALREADY_EXISTS: an open report already exists for this reporter and target'
            USING ERRCODE = 'unique_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_reports_guard_open
    BEFORE INSERT OR UPDATE OF status ON reports
    FOR EACH ROW EXECUTE FUNCTION fn_reports_guard_open();

CREATE TRIGGER trg_reports_set_updated_at
    BEFORE UPDATE ON reports
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

-- -----------------------------------------------------------------------------
-- 2. audit_logs (bất biến - NFR-07.3, BR-29)
-- -----------------------------------------------------------------------------
CREATE TABLE audit_logs (
    id           UUID          NOT NULL DEFAULT gen_random_uuid(),
    actor_id     UUID,                                          -- NULL = tác vụ hệ thống (job)
    action       VARCHAR(100)  NOT NULL,
    target_type  VARCHAR(50)   NOT NULL,                        -- tập mở, không CHECK cứng (mục 5)
    target_id    UUID          NOT NULL,
    metadata     JSONB         NOT NULL DEFAULT '{}'::jsonb,
    ip_address   VARCHAR(45),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_audit_logs PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_audit_logs_action_format CHECK (action ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT chk_audit_logs_target_type_format CHECK (target_type ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT chk_audit_logs_metadata_object CHECK (jsonb_typeof(metadata) = 'object')
);
CREATE INDEX idx_audit_logs_target   ON audit_logs (target_type, target_id, created_at DESC);
CREATE INDEX idx_audit_logs_actor    ON audit_logs (actor_id, created_at DESC) WHERE actor_id IS NOT NULL;
CREATE INDEX idx_audit_logs_occurred ON audit_logs (created_at DESC, id DESC);
CREATE INDEX idx_audit_logs_action   ON audit_logs (action, created_at DESC);

COMMENT ON TABLE  audit_logs IS 'Nhật ký kiểm toán bất biến: chỉ INSERT/SELECT (NFR-07.1..3). actor_id/target_id giữ nguyên UUID khi tài khoản bị xóa (BR-29). Nguồn: CLASS-04';
COMMENT ON COLUMN audit_logs.metadata IS 'Ảnh chụp trước/sau (diff) và ngữ cảnh; không chứa mật khẩu, token, dữ liệu định danh nhạy cảm';

CREATE TRIGGER trg_audit_logs_immutable
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION fn_prevent_mutation();
CREATE TRIGGER trg_audit_logs_no_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_mutation();

-- Lớp quyền thứ hai (ADR #19): role ứng dụng chỉ INSERT, SELECT. Tên role do Khoa/Bình chốt;
-- bỏ qua nếu role chưa tồn tại (môi trường dev dùng superuser).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mediq_app') THEN
        REVOKE ALL ON audit_logs FROM mediq_app;
        GRANT SELECT, INSERT ON audit_logs TO mediq_app;
    ELSE
        RAISE NOTICE 'role mediq_app not found: skip GRANT on audit_logs';
    END IF;
END $$;

-- -----------------------------------------------------------------------------
-- 3. email_outbox (ADR #18) - gửi email bất đồng bộ, có retry
-- -----------------------------------------------------------------------------
CREATE TABLE email_outbox (
    id               UUID          NOT NULL DEFAULT gen_random_uuid(),
    account_id       UUID,
    to_email         VARCHAR(254)  NOT NULL,
    template         VARCHAR(50)   NOT NULL,
    payload          JSONB         NOT NULL DEFAULT '{}'::jsonb, -- biến mẫu email; xóa sạch khi SENT
    status           VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    attempts         SMALLINT      NOT NULL DEFAULT 0,
    max_attempts     SMALLINT      NOT NULL DEFAULT 5,
    next_attempt_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at       TIMESTAMPTZ   NOT NULL,                     -- hết hạn của liên kết trong email
    last_error       VARCHAR(500),
    sent_at          TIMESTAMPTZ,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_email_outbox PRIMARY KEY (id),
    CONSTRAINT fk_email_outbox_accounts FOREIGN KEY (account_id)
        REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_email_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT chk_email_outbox_template
        CHECK (template IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),   -- FR-09: chỉ hai loại email
    CONSTRAINT chk_email_outbox_attempts CHECK (attempts >= 0 AND max_attempts >= 1 AND attempts <= max_attempts),
    CONSTRAINT chk_email_outbox_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    CONSTRAINT chk_email_outbox_completed_payload CHECK (status = 'PENDING' OR payload = '{}'::jsonb),
    CONSTRAINT chk_email_outbox_to_email_lower CHECK (to_email = lower(to_email)),
    CONSTRAINT chk_email_outbox_expiry CHECK (expires_at > created_at)
);
-- Job retry: chỉ quét các dòng còn chờ gửi
CREATE INDEX idx_email_outbox_due ON email_outbox (next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_email_outbox_account_id ON email_outbox (account_id) WHERE account_id IS NOT NULL;
CREATE INDEX idx_email_outbox_sent_at ON email_outbox (sent_at) WHERE status = 'SENT';

COMMENT ON TABLE  email_outbox IS 'Hàng đợi email (transactional outbox). PENDING = chờ gửi/chờ retry; SENT; FAILED = hết lượt hoặc hết hạn (kết thúc). Nguồn: ADR #18, FR-09, REQ-AUTH-001/002/006, NFR-04.7/8';
COMMENT ON COLUMN email_outbox.payload IS 'Có thể chứa liên kết kèm token thô cho đến khi SENT/FAILED; Service đặt lại {} ngay sau đó';
COMMENT ON COLUMN email_outbox.expires_at IS 'Không gửi lại sau mốc này (liên kết đã hết hạn: 24h xác minh, 10 phút đặt lại mật khẩu)';

-- BR-25c: xóa email người nhận khi tài khoản bị xóa
CREATE OR REPLACE FUNCTION fn_accounts_cleanup_email_outbox() RETURNS trigger AS $$
BEGIN
    DELETE FROM email_outbox WHERE account_id = NEW.id;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_accounts_cleanup_email_outbox
    AFTER UPDATE OF status ON accounts
    FOR EACH ROW
    WHEN (NEW.status = 'DELETED' AND OLD.status IS DISTINCT FROM 'DELETED')
    EXECUTE FUNCTION fn_accounts_cleanup_email_outbox();

-- -----------------------------------------------------------------------------
-- 4. job_runs - lịch sử chạy 4 Scheduled Jobs
-- -----------------------------------------------------------------------------
CREATE TABLE job_runs (
    id               UUID          NOT NULL DEFAULT gen_random_uuid(),
    job_name         VARCHAR(50)   NOT NULL,
    status           VARCHAR(20)   NOT NULL DEFAULT 'RUNNING',
    started_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ,
    processed_count  INTEGER       NOT NULL DEFAULT 0,
    error_message    VARCHAR(1000),
    instance_id      VARCHAR(100),                               -- node thực thi (locked_by)

    CONSTRAINT pk_job_runs PRIMARY KEY (id),
    CONSTRAINT chk_job_runs_job_name CHECK (job_name IN (
        'ORPHAN_IMAGE_CLEANUP', 'LICENSE_FILE_PURGE', 'ACCOUNT_AUTO_UNSUSPEND', 'EMAIL_OUTBOX_RETRY')),
    CONSTRAINT chk_job_runs_status CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED')),
    CONSTRAINT chk_job_runs_processed CHECK (processed_count >= 0),
    CONSTRAINT chk_job_runs_finished CHECK (
        (status = 'RUNNING' AND finished_at IS NULL)
        OR (status <> 'RUNNING' AND finished_at IS NOT NULL AND finished_at >= started_at)
    )
);
CREATE INDEX idx_job_runs_job_started ON job_runs (job_name, started_at DESC);
CREATE INDEX idx_job_runs_failed ON job_runs (started_at DESC) WHERE status = 'FAILED';

COMMENT ON TABLE  job_runs IS 'Nhật ký mỗi lần chạy Scheduled Job. SKIPPED = không lấy được khóa phân tán. Nguồn: ADR #10, ACT-07, FR-10/13, BR-33';

-- -----------------------------------------------------------------------------
-- 5. shedlock - khóa phân tán (thư viện ShedLock, JDBC provider)
--    Giữ nguyên lược đồ chuẩn của thư viện; dùng TIMESTAMP (UTC) thay vì TIMESTAMPTZ
--    vì thư viện ghi mốc thời gian UTC theo giờ DB (usingDbTime). Ngoại lệ mục 2.3.
-- -----------------------------------------------------------------------------
CREATE TABLE shedlock (
    name        VARCHAR(64)   NOT NULL,
    lock_until  TIMESTAMP(3)  NOT NULL,
    locked_at   TIMESTAMP(3)  NOT NULL,
    locked_by   VARCHAR(255)  NOT NULL,

    CONSTRAINT pk_shedlock PRIMARY KEY (name)
);

COMMENT ON TABLE shedlock IS 'Khóa phân tán ShedLock cho Scheduled Jobs; chỉ thư viện đọc/ghi. Thời gian là UTC (TIMESTAMP, không múi giờ). Nguồn: ACT-07, DDL PostgreSQL của ShedLock';
