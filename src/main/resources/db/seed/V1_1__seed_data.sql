-- MediQ-Backend | V1_1__seed_data.sql | Dữ liệu mẫu cho môi trường dev/demo
-- Nguồn nội dung: MediQ-Prototype/src/mock/seed.ts (bác sĩ, tag, câu hỏi, bài viết, bình luận).
-- Mật khẩu chung của 3 tài khoản mẫu: MediQ@1234 (BCrypt cost 12, hash bên dưới; không lưu bản rõ).
-- CẢNH BÁO: tài khoản mẫu có mật khẩu công khai. KHÔNG chạy migration này trên production;
--           File nằm ở db/seed, chỉ chạy khi đặt thêm classpath:db/seed vào spring.flyway.locations (dev/demo).
-- Thời gian dùng now() - interval để dữ liệu luôn 'mới' tương đối, giống ago() trong seed.ts.
-- ID cố định để Postman/test tham chiếu được (00000000-0000-4000-8xxx-...).

-- 1. accounts: Admin (BR-02: duy nhất một ADMIN), bác sĩ đã xác minh, người dùng thường
INSERT INTO accounts (id, email, username, display_name, bio, password_hash, role, status, email_verified, created_at) VALUES
  ('00000000-0000-4000-8000-000000000001', 'admin@mediq.health', 'admin', 'Quản trị viên MediQ', NULL, '$2a$12$ai8Xeo2yM8HLANkDiANoD.oUGmtk/YCRSZzdFaV29jDN2ih7JZ9QS', 'ADMIN', 'ACTIVE', true, now() - interval '60 days'),
  ('00000000-0000-4000-8000-000000000002', 'bs.nguyenvana@mediq.health', 'bs.nguyenvana', 'BS.CKII Nguyễn Văn An', 'Bác sĩ nội tiết, nhiều năm kinh nghiệm điều trị đái tháo đường và rối loạn chuyển hoá.', '$2a$12$ai8Xeo2yM8HLANkDiANoD.oUGmtk/YCRSZzdFaV29jDN2ih7JZ9QS', 'VERIFIED_DOCTOR', 'ACTIVE', true, now() - interval '60 days'),
  ('00000000-0000-4000-8000-000000000003', 'user1@gmail.com', 'user1', 'Nguyễn Thị Lan', 'Quan tâm sức khoẻ gia đình và dinh dưỡng.', '$2a$12$ai8Xeo2yM8HLANkDiANoD.oUGmtk/YCRSZzdFaV29jDN2ih7JZ9QS', 'NORMAL_USER', 'ACTIVE', true, now() - interval '60 days');

-- 2. tags (danh mục chuyên khoa)
INSERT INTO tags (id, name, created_at) VALUES
  ('00000000-0000-4000-8100-000000000001', 'Tim mạch', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000002', 'Nhi khoa', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000003', 'Dinh dưỡng', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000004', 'Da liễu', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000005', 'Dược lý', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000006', 'Nội tiết', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000007', 'Hô hấp', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000008', 'Thần kinh', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000009', 'Tiêu hóa', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000010', 'Sức khỏe tâm thần', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000011', 'Tai mũi họng', now() - interval '45 days'),
  ('00000000-0000-4000-8100-000000000012', 'Cơ xương khớp', now() - interval '45 days');

-- 3. Hồ sơ bác sĩ: huy hiệu = role VERIFIED_DOCTOR AND verification APPROVED (BR-05)
INSERT INTO doctor_verifications (id, account_id, type, status, license_number, specialty, professional_title, workplace,
                                  practice_start_year, consented_at, consent_version, submitted_at, decided_at)
VALUES ('00000000-0000-4000-8400-000000000001', '00000000-0000-4000-8000-000000000002', 'NEW', 'APPROVED', '008723456/HCM-CCHN', 'Nội tiết', 'Bác sĩ Chuyên khoa II',
        'Bệnh viện Chợ Rẫy, TP.HCM', 2012, now() - interval '50 days', 'v1', now() - interval '50 days', now() - interval '49 days');

-- Trigger trg_doctor_verifications_require_files (deferred) yêu cầu tối thiểu một tệp minh chứng.
INSERT INTO license_files (id, verification_id, object_key, original_filename, mime_type, size_bytes, uploaded_at)
VALUES ('00000000-0000-4000-8500-000000000001', '00000000-0000-4000-8400-000000000001', 'seed/license/cchn-nguyenvana-front.png', 'cchn-mat-truoc.png', 'image/png', 204800, now() - interval '50 days');

INSERT INTO verification_history_entries (verification_id, actor_id, action, from_status, to_status, reason, occurred_at) VALUES
  ('00000000-0000-4000-8400-000000000001', '00000000-0000-4000-8000-000000000002', 'SUBMITTED', NULL, 'PENDING', NULL, now() - interval '50 days'),
  ('00000000-0000-4000-8400-000000000001', '00000000-0000-4000-8000-000000000001', 'APPROVED', 'PENDING', 'APPROVED', NULL, now() - interval '49 days');

INSERT INTO doctor_profiles (account_id, license_number, specialty, professional_title, workplace, practice_start_year, created_at)
VALUES ('00000000-0000-4000-8000-000000000002', '008723456/HCM-CCHN', 'Nội tiết', 'Bác sĩ Chuyên khoa II', 'Bệnh viện Chợ Rẫy, TP.HCM', 2012, now() - interval '49 days');

-- 4. questions (người dùng thường)
INSERT INTO questions (id, author_id, title, body, created_at) VALUES
  ('00000000-0000-4000-8200-000000000001', '00000000-0000-4000-8000-000000000003', $t$Bé 3 tuổi bị phát ban đỏ sau khi sốt 2 ngày, có nguy hiểm không?$t$, $md$Bé nhà em sốt 38,5 độ từ hôm kia, uống hạ sốt thì đỡ. Sáng nay hết sốt nhưng **nổi các nốt đỏ nhỏ ở ngực và lưng**, không ngứa, bé vẫn chơi và ăn được.

Em có chụp lại ảnh vùng da và kết quả xét nghiệm máu hôm qua. Em nên theo dõi tại nhà hay cần đưa bé đi khám ngay ạ?$md$, now() - interval '5 hours'),
  ('00000000-0000-4000-8200-000000000002', '00000000-0000-4000-8000-000000000003', $t$Đau đầu kéo dài sau khi ngủ dậy, có cần đi khám không?$t$, $md$Khoảng hai tuần nay sáng nào ngủ dậy em cũng đau âm ỉ vùng sau gáy, đến trưa thì giảm. Em ngủ khoảng 6 tiếng mỗi đêm và dùng máy tính nhiều.

Triệu chứng này có đáng lo không và nên khám chuyên khoa nào?$md$, now() - interval '2 days'),
  ('00000000-0000-4000-8200-000000000003', '00000000-0000-4000-8000-000000000003', $t$Chỉ số đường huyết lúc đói 6,4 mmol/L có phải tiền đái tháo đường?$t$, $md$Mẹ em 58 tuổi, khám sức khoẻ định kỳ có đường huyết lúc đói 6,4 mmol/L, HbA1c 6,1%. Bác sĩ dặn theo dõi thêm. Gia đình nên điều chỉnh chế độ ăn thế nào?$md$, now() - interval '3 days'),
  ('00000000-0000-4000-8200-000000000004', '00000000-0000-4000-8000-000000000003', $t$Trẻ 18 tháng ho về đêm kéo dài hơn một tuần$t$, $md$Con em ho nhiều về đêm, không sốt, ban ngày gần như bình thường. Đã uống siro ho 5 ngày chưa đỡ. Có nên cho bé đi chụp phổi không ạ?$md$, now() - interval '5 days'),
  ('00000000-0000-4000-8200-000000000005', '00000000-0000-4000-8000-000000000003', $t$Người lớn tuổi hay chóng mặt khi đứng dậy đột ngột$t$, $md$Bố em 67 tuổi, đang dùng thuốc huyết áp, thỉnh thoảng chóng mặt khi đứng dậy nhanh. Có phải do thuốc không?$md$, now() - interval '12 days');

-- 5. articles (bác sĩ) — nội dung Markdown
INSERT INTO articles (id, author_id, title, body, created_at) VALUES
  ('00000000-0000-4000-8300-000000000001', '00000000-0000-4000-8000-000000000002', $t$Chế độ ăn cho người bệnh đái tháo đường type 2$t$, $md$Chế độ ăn là nền tảng của điều trị đái tháo đường type 2, song song với vận động và thuốc.

## Nguyên tắc chung

- Chia nhỏ bữa ăn, ăn đúng giờ.
- Ưu tiên tinh bột hấp thu chậm: gạo lứt, yến mạch, khoai lang.
- Tăng rau xanh và chất xơ ở mỗi bữa.

## Thực phẩm nên hạn chế

- Nước ngọt, bánh kẹo, nước ép trái cây đóng chai.
- Mỡ động vật, đồ chiên rán nhiều lần.

> Mỗi người bệnh cần phác đồ dinh dưỡng riêng. Hãy trao đổi với bác sĩ điều trị trước khi thay đổi chế độ ăn.

## Theo dõi

Đo đường huyết theo lịch bác sĩ hướng dẫn và ghi lại để điều chỉnh khẩu phần.$md$, now() - interval '20 days'),
  ('00000000-0000-4000-8300-000000000002', '00000000-0000-4000-8000-000000000002', $t$Nhận biết sớm dấu hiệu hạ đường huyết$t$, $md$Hạ đường huyết có thể xảy ra ở người đang dùng insulin hoặc thuốc hạ đường huyết.

## Triệu chứng

- Run tay, vã mồ hôi, đói cồn cào.
- Hoa mắt, lú lẫn, nói khó.

## Xử trí

Dùng ngay 15 g đường hấp thu nhanh, đo lại sau 15 phút.$md$, now() - interval '30 days');

-- 6. gắn tag
INSERT INTO question_tags (question_id, tag_id) VALUES
  ('00000000-0000-4000-8200-000000000001', '00000000-0000-4000-8100-000000000002'),
  ('00000000-0000-4000-8200-000000000001', '00000000-0000-4000-8100-000000000004'),
  ('00000000-0000-4000-8200-000000000002', '00000000-0000-4000-8100-000000000008'),
  ('00000000-0000-4000-8200-000000000003', '00000000-0000-4000-8100-000000000006'),
  ('00000000-0000-4000-8200-000000000003', '00000000-0000-4000-8100-000000000003'),
  ('00000000-0000-4000-8200-000000000004', '00000000-0000-4000-8100-000000000002'),
  ('00000000-0000-4000-8200-000000000004', '00000000-0000-4000-8100-000000000007'),
  ('00000000-0000-4000-8200-000000000005', '00000000-0000-4000-8100-000000000001');

INSERT INTO article_tags (article_id, tag_id) VALUES
  ('00000000-0000-4000-8300-000000000001', '00000000-0000-4000-8100-000000000006'),
  ('00000000-0000-4000-8300-000000000001', '00000000-0000-4000-8100-000000000003'),
  ('00000000-0000-4000-8300-000000000002', '00000000-0000-4000-8100-000000000006');

-- 7. comments (cây trả lời: cha phải được chèn trước con)
INSERT INTO comments (id, author_id, question_id, parent_comment_id, content, created_at)
VALUES ('00000000-0000-4000-8600-000000000001', '00000000-0000-4000-8000-000000000002', '00000000-0000-4000-8200-000000000003', NULL, $md$Với đường huyết đói 6,4 mmol/L và HbA1c 6,1%, cô thuộc nhóm **tiền đái tháo đường**. Giai đoạn này có thể đảo ngược bằng điều chỉnh ăn uống và vận động 150 phút mỗi tuần. Nên xét nghiệm lại sau 3–6 tháng.$md$, now() - interval '3 days');
INSERT INTO comments (id, author_id, question_id, parent_comment_id, content, created_at)
VALUES ('00000000-0000-4000-8600-000000000002', '00000000-0000-4000-8000-000000000003', '00000000-0000-4000-8200-000000000003', '00000000-0000-4000-8600-000000000001', $md$Dạ em cảm ơn bác sĩ. Gia đình em nên bắt đầu giảm tinh bột từ bữa nào trước ạ?$md$, now() - interval '2 days 20 hours');
INSERT INTO comments (id, author_id, question_id, parent_comment_id, content, created_at)
VALUES ('00000000-0000-4000-8600-000000000003', '00000000-0000-4000-8000-000000000002', '00000000-0000-4000-8200-000000000003', '00000000-0000-4000-8600-000000000002', $md$Chị giảm lượng cơm trắng ở bữa tối trước, thay một phần bằng gạo lứt và tăng rau xanh. Sau đó theo dõi đường huyết như đã hẹn.$md$, now() - interval '2 days 18 hours');
INSERT INTO comments (id, author_id, article_id, parent_comment_id, content, created_at)
VALUES ('00000000-0000-4000-8600-000000000004', '00000000-0000-4000-8000-000000000003', '00000000-0000-4000-8300-000000000001', NULL, $md$Bài viết rất dễ hiểu, em đã lưu lại để áp dụng cho mẹ. Cảm ơn bác sĩ.$md$, now() - interval '6 days');

-- 8. revisions: phiên bản 1 cho mọi nội dung (prototype cũng tạo v1 khi đăng)
INSERT INTO revisions (editor_id, content_type, content_id, number, title_snapshot, body_snapshot, created_at)
SELECT author_id, 'QUESTION', id, 1, title, body, created_at FROM questions
UNION ALL SELECT author_id, 'ARTICLE', id, 1, title, body, created_at FROM articles
UNION ALL SELECT author_id, 'COMMENT', id, 1, NULL, content, created_at FROM comments;
