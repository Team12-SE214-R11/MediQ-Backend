<!-- ============================================================================== -->
<!-- MediQ-Backend Pull Request Template                                            -->
<!-- HƯỚNG DẪN CHUNG:                                                               -->
<!-- 1. Điền đầy đủ các mục [BẮT BUỘC].                                             -->
<!-- 2. Các mục đánh dấu [TÙY CHỌN] có thể giữ lại điền hoặc xóa bỏ nếu PR không    -->
<!--    liên quan (ví dụ: PR chỉ sửa lỗi nhỏ không có DB Migration hoặc State Machine)-->
<!-- 3. Đọc kỹ các comment Hướng dẫn trong từng mục trước khi điền.                   -->
<!-- ============================================================================== -->

# [Loại PR]: #{MÃ_ISSUE} - {Tiêu đề ngắn gọn mô tả tính năng hoặc thay đổi backend}

<!--
Hướng dẫn đặt tiêu đề PR:
- Cú pháp: [loại-thay-đổi]: #issue - Tiêu đề
- Tiền tố loại thay đổi:
  + feat: Tính năng API mới, service mới, business logic mới
  + fix: Sửa lỗi logic, sửa lỗi truy vấn DB, vá lỗi bảo mật
  + refactor: Tái cấu trúc mã nguồn (không làm thay đổi contract API/behavior)
  + perf: Tối ưu hiệu năng truy vấn SQL, bộ nhớ đệm (cache), chỉ mục (index)
  + chore: Cập nhật thư viện, Flyway migration, Docker, cấu hình build
-->

| Thông tin | Chi tiết |
|---|---|
| **Dự án** | `MediQ-Backend` (Spring Boot / Java / Database) |
| **Nhánh làm việc** | `{feature|fix|refactor}/{tên-nhánh}` |
| **Nhánh đích (Target)** | `main` / `develop` / `staging` |
| **Mã Issue / Ticket** | `#{MÃ_ISSUE}` *(Ví dụ: #45, TICKET-101)* |
| **Tài liệu đặc tả** | PRD / API Spec / RFC / User Story: `{Link hoặc mã đặc tả}` |
| **Quy mô thay đổi** | `{X} commits`, `{Y} files changed` (`+{A}` / `−{B}` dòng) |
| **Kiểm thử tự động** | `{Pass}/{Total}` test pass (0 failures). Unit / Integration Tests |
| **Tác giả & Reviewer** | Tác giả: `@author` · Reviewer: `@reviewer_1`, `@reviewer_2` |

---

## 1. 📋 Tóm tắt tổng quan (Executive Summary) [BẮT BUỘC]

<!--
Hướng dẫn mục 1:
- Trình bày súc tích trong 1-2 đoạn văn: Vấn đề kỹ thuật/nghiệp vụ nào được giải quyết?
- Thay đổi này cung cấp khả năng mới nào hoặc khắc phục hạn chế gì của hệ thống?
-->
{Tóm tắt mục đích chính và giá trị kỹ thuật/nghiệp vụ của Pull Request}

### Danh sách các hạng mục bàn giao:
<!-- Liệt kê các endpoint, service hoặc tác vụ ngầm được thêm mới hoặc chỉnh sửa chính trong PR -->
| Hạng mục / Chức năng | Phân loại | Trạng thái | Điểm truy cập chính / Endpoint |
|---|---|---|---|
| {Tính năng A} | REST API | Hoàn thành | `POST /api/v1/{resource}` |
| {Tính năng B} | Service / Worker | Hoàn thành | `{Service / Scheduled Task}` |
| {Hạng mục phase sau} | Tùy chọn | Tạm hoãn | Chuyển sang Issue #{ID_tiếp_theo} |

---

## 2. 🔌 Hợp đồng Kỹ thuật & Đặc tả API (API Contract) [BẮT BUỘC VỚI PR CÓ API]

<!--
Hướng dẫn mục 2:
- Nếu PR có thay đổi hoặc tạo mới endpoint, điền bảng bên dưới.
- Nếu PR là nội bộ (internal refactor, migration, cronjob), có thể ghi 'Không thay đổi API contract'.
-->
- **Quy ước định tuyến:** Base path: `/api/v1/...`, Định dạng payload: JSON, Xác thực: Bearer JWT Token.
- **Header đặc thù (nếu có):** `{Ví dụ: Idempotency-Key, X-Client-Version...}`

### Bảng danh sách Endpoint:
| Method & Route | Mô tả chức năng | Quyền truy cập (Role/Scope) | Mã HTTP & Mã lỗi trả về |
|---|---|---|---|
| `GET /api/v1/{resources}` | Danh sách/Tra cứu dữ liệu | `USER` / `ADMIN` / `{ROLE_NAME}` | `200 OK`, `401`, `403` |
| `POST /api/v1/{resources}` | Tạo mới / Xử lý nghiệp vụ | `{ROLE_NAME}` yêu cầu | `201 Created`, `400 {ERR_CODE}`, `409` |
| `PUT/PATCH /api/v1/{resources}/{id}` | Cập nhật thông tin | `{ROLE_NAME}` yêu cầu | `200 OK`, `404 {ERR_CODE}`, `409` |
| `DELETE /api/v1/{resources}/{id}` | Xóa / Hủy bản ghi | `ADMIN` / Scope quản trị | `204 No Content`, `403`, `404` |

- **Thứ tự kiểm tra nghiệp vụ (Validation Sequence):**
  <!-- Mô tả chuỗi kiểm tra logic tuần tự trước khi persist dữ liệu -->
  1. Xác thực danh tính & Kiểm tra quyền người gọi (401 Unauthorized / 403 Forbidden).
  2. Kiểm tra tính hợp lệ của DTO đầu vào (`@Valid`, `jakarta.validation`) (400 Bad Request / 422 Unprocessable).
  3. Kiểm tra điều kiện tiên quyết và xung đột nghiệp vụ (409 Conflict / 404 Not Found).
  4. Thực thi transaction trong Service layer & Lưu vết kiểm toán (Audit log nếu có).

---

## 3. 🏛️ Quyết định Kiến trúc & Đảm bảo Toàn vẹn Dữ liệu (ADR) [BẮT BUỘC]

<!--
Hướng dẫn mục 3:
- Giúp Reviewer hiểu rõ LÝ DO đằng sau cách bạn thiết kế mã nguồn.
- Nêu rõ các giải pháp về Concurrency, Transaction, Caching và Bảo vệ thông tin nhạy cảm.
-->

| # | Vấn đề kỹ thuật / Điểm rẽ nhánh | Giải pháp lựa chọn | Căn cứ & Đánh đổi (Trade-off) |
|---|---|---|---|
| 1 | **Ranh giới Transaction** | `@Transactional` cấp Service | Đảm bảo tính nhất quán dữ liệu ACID giữa các bảng liên quan |
| 2 | **Xử lý Concurrency / Tranh chấp** | `{Pessimistic Lock / Optimistic Lock / DB Unique Index / Distributed Lock}` | Ngăn chặn hành vi thực hiện trùng lặp (duplicate actions) khi nhiều luồng gửi đồng thời |
| 3 | **Chiến lược Caching (nếu có)** | `{Cache-Aside / Redis TTL X phút / Không dùng cache}` | Cân bằng giữa tốc độ đọc dữ liệu và độ tươi mới (freshness) của dữ liệu |
| 4 | **Bảo mật Dữ liệu Nhạy cảm (PII/Secret)** | `{Mã hóa at-rest / Hash blind-index / Masking hiển thị}` | Không log mật khẩu, token, thông tin định danh cá nhân (PII) ra console/log file |

---

## 4. 🔄 Concurrency, Idempotency & Vòng đời Trạng thái [TÙY CHỌN]

<!--
Hướng dẫn mục 4:
- Dành cho các tính năng có xử lý thanh toán, đặt chỗ/tạo đơn, hoặc chuyển đổi trạng thái (workflow/state machine).
- Xóa mục này nếu PR không xử lý các thao tác đổi trạng thái phức tạp.
-->

### 4.1. Cơ chế gọi lại an toàn (Idempotency Retry Policy)
- **Cơ chế định danh:** Header `Idempotency-Key: {UUID}` hoặc Khóa tự nhiên duy nhất.
- **Quy tắc phản hồi khi retry:**
  - **Cùng Key, cùng Payload:** Trả lại kết quả bản ghi đã tạo ban đầu (`200 OK` hoặc `201 Created` kèm header `Idempotent-Replayed: true`), không thực hiện side-effects lần 2.
  - **Cùng Key, khác Payload:** Bị từ chối với `409 Conflict` hoặc `422 Unprocessable`.
  - **Requests gửi đồng thời (Race condition):** Khóa duy nhất (Unique Index/Distributed Lock) đảm bảo chỉ đúng 1 request được xử lý.

### 4.2. Đối chiếu Vòng đời Trạng thái (State Machine)
<!-- Bảng mô tả trạng thái chuyển đổi hợp lệ để tránh chuyển trạng thái sai quy trình -->
| Trạng thái nguồn | Sự kiện kích hoạt (Event) | Trạng thái đích | Điều kiện ràng buộc / Guard Conditions |
|---|---|---|---|
| `{STATUS_INITIAL}` | `{Action_Submit}` | `{STATUS_PROCESSING}` | Phải điền đầy đủ các trường bắt buộc |
| `{STATUS_PROCESSING}` | `{Action_Approve}` | `{STATUS_COMPLETED}` | Chỉ người có thẩm quyền / Đủ điều kiện tiên quyết |
| `{STATUS_*}` | `{Action_Cancel}` | `{STATUS_CANCELLED}` | Chỉ được hủy khi chưa chuyển sang `{STATUS_COMPLETED}` |

---

## 5. 📦 Tác động Hệ thống & Cơ sở Dữ liệu [TÙY CHỌN]

<!--
Hướng dẫn mục 5:
- Điền nếu PR có thêm file migration cơ sở dữ liệu, thêm biến môi trường hoặc thư viện mới.
-->
- **Database Migrations:**
  - Công cụ & Tên file: `{Ví dụ: Flyway: V2026xxxx__ten_migration.sql / Liquibase}`
  - Thay đổi cấu trúc: `{Thêm bảng mới / Thêm cột / Thêm chỉ mục INDEX / Ràng buộc FOREIGN KEY}`
  - Đảm bảo tương thích: `{Có tương thích ngược (Zero-downtime) với phiên bản code hiện tại không?}`
- **Biến môi trường & Cấu hình mới (`.env.example` / `application.yml`):**
  ```properties
  # Ghi rõ các biến cấu hình mới cần thiết để khởi chạy ứng dụng:
  APP_FEATURE_CONFIG_KEY=sample_value
  ```
- **Thư viện bên ngoài mới (`pom.xml` / `build.gradle`):**
  - `{Tên thư viện @ phiên bản}`: Lý do cần bổ sung.

---

## 6. 🧪 Kiểm thử & Đảm bảo Chất lượng (Testing) [BẮT BUỘC]

<!--
Hướng dẫn mục 6:
- Cung cấp số lượng test và kết quả chạy test tự động.
- Liệt kê các ca kiểm thử then chốt mà bạn đã bao phủ trong mã nguồn.
-->
- **Thống kê kiểm thử:**
  - Unit tests: `{A}` tests pass
  - Integration tests: `{B}` tests pass (Chạy với database thật qua Docker / Testcontainers)
  - Tình trạng: `100% test pass` trên môi trường local / CI.
- **Các ca kiểm thử quan trọng đã bao phủ:**
  - [x] **Happy Path:** Quy trình chính xử lý thành công với dữ liệu hợp lệ.
  - [x] **Validation & Error Handling:** Dữ liệu đầu vào sai, thiếu trường bắt buộc nhận đúng `400/422`.
  - [x] **Phân quyền (RBAC):** Token không hợp lệ trả `401`, role không đủ quyền trả `403`.
  - [x] **Bảo vệ Concurrency / Race Condition:** Thử nghiệm nhiều request đồng thời không làm sai lệch số liệu hay tạo bản ghi trùng lặp.
  - [x] **Dữ liệu biên (Edge cases):** Giá trị rỗng, giá trị cực đại, định dạng ký tự đặc biệt, timezone UTC.

---

## 7. 🤝 Hướng dẫn Tích hợp Liên nhóm (Handoff Notes) [TÙY CHỌN]

<!--
Hướng dẫn mục 7:
- Ghi chú các thông tin cần thiết cho team Frontend / Mobile hoặc DevOps khi tiếp nhận API này.
-->
### 7.1. Dành cho Frontend / Mobile / Client Teams
- **Headers bắt buộc khi gọi:** `Authorization: Bearer <token>`, `{Idempotency-Key nếu có}`
- **Thay đổi cấu trúc DTO / Response:** `{Mô tả các field mới hoặc field bị thay đổi}`
- **Danh mục mã lỗi nghiệp vụ cần hiển thị giao diện:**
  - `{ERR_ALREADY_EXISTS}`: Bản ghi/tài nguyên đã tồn tại trong hệ thống.
  - `{ERR_RESOURCE_LOCKED}`: Bản ghi đang bị khóa hoặc đã hoàn tất, không thể chỉnh sửa.
  - `{ERR_INVALID_STATE}`: Thao tác không hợp lệ với trạng thái hiện tại của bản ghi.

### 7.2. Dành cho DevOps / Release Engineers
- **Thứ tự triển khai:** `{Ví dụ: Chạy migration DB trước khi deploy container Backend}`
- **Yêu cầu hạ tầng / Tài nguyên:** `{Ví dụ: Cần mở kết nối Redis, cấp quyền IAM S3 bucket...}`
- **Kế hoạch Rollback:** Nếu lỗi xảy ra, revert PR và chạy script rollback DB `{down_script.sql}`.

---

## 8. ✅ Checklist trước khi gửi PR (Pre-flight Checklist) [BẮT BUỘC]

<!-- Tự kiểm tra và đánh dấu tick [x] vào các ô trước khi chuyển trạng thái PR sang Ready for Review -->
- [ ] Mã nguồn biên dịch thành công không có lỗi: `./mvnw clean compile`.
- [ ] Toàn bộ bộ test tự động đều pass: `./mvnw test`.
- [ ] Không in log chứa dữ liệu nhạy cảm (mật khẩu, token xác thực, thông tin cá nhân PII).
- [ ] Tuyệt đối không trả trực tiếp JPA Entity ra Controller (đã dùng DTO / Record).
- [ ] Đã thêm đầy đủ validation (`@Valid`, annotations) trên các DTO Request.
- [ ] Đã cập nhật file migration và file `.env.example` (nếu có cấu hình mới).

---

## 9. 🔗 Liên kết Issue (Issue Linking) [BẮT BUỘC]

<!-- Sử dụng cú pháp Closes #id để GitHub tự động đóng issue liên quan khi PR được merge -->
Closes #{MÃ_ISSUE}
