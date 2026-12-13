-- MediQ-Backend | V1_2__seed_tags.sql | Danh mục chuyên khoa (tags) mặc định cho môi trường production.
-- Chỉ chạy khi bật profile "prod" (application-prod.yml thêm classpath:db/seed-prod).
-- Không chứa tài khoản hay dữ liệu mẫu. ON CONFLICT DO NOTHING để an toàn nếu tag đã tồn tại.

INSERT INTO tags (id, name, created_at) VALUES
  ('00000000-0000-4000-8100-000000000001', 'Tim mạch', now()),
  ('00000000-0000-4000-8100-000000000002', 'Nhi khoa', now()),
  ('00000000-0000-4000-8100-000000000003', 'Dinh dưỡng', now()),
  ('00000000-0000-4000-8100-000000000004', 'Da liễu', now()),
  ('00000000-0000-4000-8100-000000000005', 'Dược lý', now()),
  ('00000000-0000-4000-8100-000000000006', 'Nội tiết', now()),
  ('00000000-0000-4000-8100-000000000007', 'Hô hấp', now()),
  ('00000000-0000-4000-8100-000000000008', 'Thần kinh', now()),
  ('00000000-0000-4000-8100-000000000009', 'Tiêu hóa', now()),
  ('00000000-0000-4000-8100-000000000010', 'Sức khỏe tâm thần', now()),
  ('00000000-0000-4000-8100-000000000011', 'Tai mũi họng', now()),
  ('00000000-0000-4000-8100-000000000012', 'Cơ xương khớp', now())
ON CONFLICT DO NOTHING;
