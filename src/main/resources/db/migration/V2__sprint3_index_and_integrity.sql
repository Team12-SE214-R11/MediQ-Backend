-- #PH5-DAT-S3: chỉ mục và ràng buộc toàn vẹn sau đợt rà soát bằng EXPLAIN ANALYZE.

-- Bài viết của một bác sĩ (GET /doctors/{userId}/articles): lọc theo tác giả, phân trang cursor.
-- idx_articles_author_id chỉ lọc được tác giả, còn lại phải đọc hết bài của họ rồi sắp xếp.
CREATE INDEX idx_articles_author_feed ON articles (author_id, created_at DESC, id DESC)
    WHERE deleted_at IS NULL;

-- audit_logs và verification_history_entries đã chặn TRUNCATE, riêng revisions còn thiếu.
CREATE TRIGGER trg_revisions_no_truncate
    BEFORE TRUNCATE ON revisions
    FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_mutation();

-- Tìm kiếm bài viết theo tên tác giả (nhánh UNION trong ArticleRepository.search): LIKE '%x%' trên
-- display_name và username chưa có index nên phải quét toàn bộ accounts. Cùng biểu thức với truy vấn.
CREATE INDEX idx_accounts_display_name_trgm ON accounts
    USING GIN (fn_unaccent_immutable(lower(display_name)) gin_trgm_ops) WHERE deleted_at IS NULL;
CREATE INDEX idx_accounts_username_trgm ON accounts
    USING GIN (fn_unaccent_immutable(lower(username)) gin_trgm_ops) WHERE deleted_at IS NULL;
