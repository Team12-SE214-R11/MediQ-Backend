-- #PH5-DAT-S3 — đo các truy vấn nóng bằng EXPLAIN (ANALYZE, BUFFERS) trên dữ liệu đủ lớn.
-- Cách chạy (database dev đã migrate V1, V1_1, V2):
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f docs/db-tuning/explain-analyze.sql > explain-result.txt
-- Nạp ~50.000 câu hỏi, ~20.000 bài viết, ~200.000 thông báo vào một transaction rồi ROLLBACK,
-- nên không để lại dữ liệu rác. Kết quả mong đợi: không dòng nào có "Seq Scan on" ở các bảng lớn
-- (questions, articles, notifications, audit_logs, doctor_verifications, accounts). Dán kết quả vào PR.

BEGIN;

INSERT INTO accounts (id, email, username, display_name, password_hash, email_verified, role)
SELECT gen_random_uuid(), 'perf' || g || '@example.test', 'perf' || g, 'Bác sĩ Hiệu Năng ' || g, 'x', true,
       'NORMAL_USER'
FROM generate_series(1, 5000) g;

CREATE TEMP TABLE perf_acc AS SELECT id, row_number() OVER () AS n FROM accounts WHERE username LIKE 'perf%';

INSERT INTO questions (id, author_id, title, body, created_at, updated_at)
SELECT gen_random_uuid(), a.id, 'Đau đầu kéo dài số ' || g, 'Tôi bị đau đầu và chóng mặt nhiều ngày ' || g,
       now() - (g || ' seconds')::interval, now() - (g || ' seconds')::interval
FROM generate_series(1, 50000) g JOIN perf_acc a ON a.n = 1 + (g % 5000);

INSERT INTO questions (id, author_id, title, body)
SELECT gen_random_uuid(), a.id, 'Bệnh tim mạch số ' || g, 'Câu hỏi hiếm gặp ' || g
FROM generate_series(1, 50) g JOIN perf_acc a ON a.n = g;

INSERT INTO articles (id, author_id, title, body, created_at)
SELECT gen_random_uuid(), a.id, 'Bài viết sức khỏe ' || g, 'Nội dung ' || g, now() - (g || ' seconds')::interval
FROM generate_series(1, 20000) g JOIN perf_acc a ON a.n = 1 + (g % 200);

INSERT INTO notifications (recipient_id, event_id, type, title, summary, created_at)
SELECT a.id, gen_random_uuid(), 'COMMENT_ON_QUESTION', 'Thông báo ' || g, 'Tóm tắt ' || g,
       now() - (g || ' seconds')::interval
FROM generate_series(1, 200000) g JOIN perf_acc a ON a.n = 1 + (g % 1000);

INSERT INTO doctor_verifications (account_id, type, license_number, specialty, professional_title, workplace,
                                  practice_start_year, consented_at, consent_version, submitted_at)
SELECT id, 'NEW', 'PERF-' || n, 'Nội khoa', 'Bác sĩ', 'BV Thử', 2015, now(), 'v1.0', now() - (n || ' seconds')::interval
FROM perf_acc;

INSERT INTO audit_logs (action, target_type, target_id)
SELECT 'PERF_TEST', 'DOCTOR_VERIFICATION', gen_random_uuid() FROM generate_series(1, 50000) g;

ANALYZE accounts;
ANALYZE questions;
ANALYZE articles;
ANALYZE notifications;
ANALYZE doctor_verifications;
ANALYZE audit_logs;

\echo === 1. Feed câu hỏi, phân trang cursor (created_at, id)
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM questions
WHERE deleted_at IS NULL AND (created_at, id) < (now() - interval '1 hour', 'ffffffff-ffff-4fff-bfff-ffffffffffff')
ORDER BY created_at DESC, id DESC LIMIT 21;

\echo === 2. Tìm kiếm FTS tiếng Việt không dấu
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM questions
WHERE deleted_at IS NULL AND search_vector @@ websearch_to_tsquery('simple', fn_unaccent_immutable('tim mach'))
LIMIT 20;

\echo === 3. Tìm theo tên tác giả (idx_accounts_*_trgm của V2)
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM accounts
WHERE deleted_at IS NULL AND fn_unaccent_immutable(lower(display_name)) LIKE '%hieu nang 42%';

\echo === 4. Hàng đợi thẩm định của Admin
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM doctor_verifications WHERE status = 'PENDING' ORDER BY submitted_at DESC, id DESC LIMIT 20;

\echo === 5. Feed bài viết của một bác sĩ (idx_articles_author_feed của V2)
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM articles
WHERE author_id = (SELECT id FROM perf_acc LIMIT 1) AND deleted_at IS NULL
  AND (created_at, id) < (now(), 'ffffffff-ffff-4fff-bfff-ffffffffffff')
ORDER BY created_at DESC, id DESC LIMIT 21;

\echo === 6. Thông báo của một người nhận
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM notifications
WHERE recipient_id = (SELECT id FROM perf_acc LIMIT 1)
  AND (created_at, id) < (now(), 'ffffffff-ffff-4fff-bfff-ffffffffffff')
ORDER BY created_at DESC, id DESC LIMIT 21;

\echo === 7. Nhật ký kiểm toán theo đối tượng đa hình (target_type, target_id)
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM audit_logs WHERE target_type = 'DOCTOR_VERIFICATION'
  AND target_id = 'ffffffff-ffff-4fff-bfff-ffffffffffff' ORDER BY created_at DESC LIMIT 20;

ROLLBACK;
