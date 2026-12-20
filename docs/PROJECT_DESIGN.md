# CineFlow Microservices — Tài liệu Thiết kế & Lộ trình Dự án

> **Mục tiêu dự án:** Xây dựng hệ thống đặt vé xem phim theo kiến trúc **Event-Driven Microservices** bằng Java & Spring Boot, tập trung giải quyết các bài toán thực tế của hệ thống phân tán: **High Concurrency (tranh chấp ghế)**, **Distributed Transactions (Saga Pattern + Outbox)**, **Late Payment Compensation**, **Idempotency** và **Observability**.

---

## 1. Kiến trúc Hệ thống (System Architecture)

Hệ thống được chia thành **1 API Gateway** và **5 Core Microservices** độc lập (mỗi service sở hữu Database riêng theo nguyên tắc *Database per Service*).

```mermaid
flowchart LR
    Client["Client (Web / Postman / Swagger)"] --> GW["API Gateway\n(Spring Cloud Gateway)\nAuth JWT + Rate Limit"]

    GW --> Auth["Auth Service\n(User & JWT)"]
    GW --> Showtime["Cinema / Showtime Service\n(Phim, Suất chiếu, Sơ đồ ghế)"]
    GW --> Booking["Booking Service\n(Giữ ghế & Quản lý đơn)"]
    GW --> Payment["Payment Service\n(Mock Thanh toán & Hoàn tiền)"]

    Booking -->|"Sync Internal REST\nHold ghế (@Version)"| Showtime

    Showtime -.-> Redis[("Redis\nCache (Metadata tĩnh)")]
    Booking -.-> Redis2[("Redis\nShort-lived Distributed Lock")]
    Payment -.-> Redis2

    Booking <-->|"Kafka Events\n(Outbox + Saga)"| Kafka[["Apache Kafka"]]
    Payment <-->|"Kafka Events\n(Outbox + Saga)"| Kafka
    Kafka -->|"booking.confirmed / cancelled / expired"| Showtime
    Kafka -->|"booking.confirmed / cancelled"| Noti["Notification Service\n(Gửi vé / Email Log)"]

    Auth --> DB_Auth[("PostgreSQL\nauth_db")]
    Showtime --> DB_Show[("PostgreSQL\nshowtime_db")]
    Booking --> DB_Book[("PostgreSQL\nbooking_db")]
    Payment --> DB_Pay[("PostgreSQL\npayment_db")]
```

### Vai trò từng thành phần

| Thành phần | Trách nhiệm chính | Công nghệ nổi bật |
| :--- | :--- | :--- |
| **API Gateway** | Điểm vào duy nhất, định tuyến request, xác thực JWT, giới hạn tần suất request (chống spam đặt vé). | Spring Cloud Gateway, Redis Rate Limiter |
| **Auth Service** | Đăng ký, đăng nhập, cấp phát & xác thực JWT Token. | Spring Security, JWT, PostgreSQL |
| **Showtime Service** | Quản lý Phim, Rạp, Phòng chiếu, Suất chiếu và trạng thái ghế theo suất (`SHOWTIME_SEATS`). Cung cấp API nội bộ giữ ghế (`@Version`) và consume Kafka event để chốt (`BOOKED`) hoặc nhả ghế (`AVAILABLE`). | Spring Boot, Optimistic Lock (`@Version`), Redis Cache (chỉ cho dữ liệu tĩnh), Kafka Consumer |
| **Booking Service** | Trái tim hệ thống: acquire lock ngắn hạn chống race condition, gọi Showtime giữ ghế 10 phút, tạo đơn `PENDING`, quét đơn quá hạn (`EXPIRED`), điều phối Saga và xử lý thanh toán đến muộn (Late Payment). | Redisson (Short-lived MultiLock), OpenFeign + Resilience4j, Kafka, Outbox Pattern |
| **Payment Service** | Nhận yêu cầu thanh toán từ Client (`POST /payments`), giả lập `SUCCESS` / `FAILED`, đảm bảo lũy đẳng (`Idempotency-Key`), bắn kết quả qua Outbox và xử lý hoàn tiền (`REFUNDED`) khi có sự kiện Late Payment. | Idempotency Key (DB Unique / Redis), Outbox Pattern, Kafka |
| **Notification Service** | Lắng nghe sự kiện `booking.confirmed` / `booking.cancelled` để gửi thông báo và mã vé (QR giả lập), đảm bảo chỉ xuất vé khi đơn thực sự được chốt thành công. | Kafka Consumer |

---

## 2. Các bài toán kỹ thuật nâng cao cần giải quyết

### Bài toán 1: Tranh chấp ghế đồng thời (Race Condition / Double Booking & Deadlock)
* **Tình huống:** 100 người cùng nhìn thấy ghế `A1` còn trống và bấm "Đặt ghế" trong cùng 1 mili-giây; hoặc User A đặt `[A1, A2]` và User B đặt `[A2, A1]` cùng lúc gây deadlock.
* **Giải pháp 2 lớp (Defense in Depth) — Tách biệt Lock ngắn hạn và Seat Hold nghiệp vụ:**
  1. **Lớp 1 — Short-lived Redis Distributed Lock (Tốc độ cao trên RAM):**
     * Trước khi acquire lock, `Booking Service` luôn **sort danh sách `seatIds` tăng dần** (tránh deadlock khi đặt nhiều ghế) rồi dùng `RedissonMultiLock` cho các key `lock:showtime:{showtimeId}:seat:{seatId}` với **TTL ngắn (~5–10 giây)**.
     * Lock **chỉ tồn tại trong vài trăm mili-giây** trong lúc kiểm tra và ghi nhận giữ ghế, sau đó được **nhả ngay trong khối `finally`** của chính thread HTTP đó (tránh lỗi `IllegalMonitorStateException` khi unlock khác thread).
     * Request đến sau không lấy được lock $\rightarrow$ từ chối ngay (`409 Conflict: Ghế đang có người thao tác`).
  2. **Lớp 2 — Database Optimistic Locking (Chốt chặn cuối cùng):**
     * Trong lúc đang giữ Redis Lock, `Booking Service` gọi API nội bộ `POST /internal/showtimes/{id}/seats/hold` sang `Showtime Service`.
     * `Showtime Service` cập nhật trạng thái ghế trong `showtime_seats` từ `AVAILABLE` $\rightarrow$ `LOCKED` (kèm `locked_by_user_id`, `lock_expires_at = now() + 10 phút`) bằng **Optimistic Locking (`@Version`)** kết hợp ràng buộc `UNIQUE(showtime_id, seat_id)`. Dù Redis gặp sự cố, DB vẫn đảm bảo không bao giờ có 2 đơn giữ cùng 1 ghế.

### Bài toán 2: Giữ ghế 10 phút & Tự động nhả ghế (Seat Hold / Timeout)
* **Tình huống:** User A giữ ghế `A1` thành công nhưng tắt trình duyệt, không thanh toán.
* **Giải pháp (Business Lease thay vì giữ Distributed Lock):**
  * Việc giữ ghế 10 phút được mô hình hóa thành **trạng thái nghiệp vụ (Lease)**: đơn trong `booking_db` có `status = PENDING`, `expires_at = now() + 10 phút`; ghế trong `showtime_db` có `status = LOCKED`, `lock_expires_at = now() + 10 phút`.
  * `Booking Service` chạy **Scheduled Job** (quét theo batch mỗi 30 giây các đơn `PENDING` có `expires_at < now()`): chuyển đơn sang `EXPIRED` + ghi sự kiện `booking.expired` vào `outbox_events` trong cùng 1 transaction.
  * `Showtime Service` consume `booking.expired` để cập nhật ghế từ `LOCKED` về `AVAILABLE` (có kiểm tra điều kiện `locked_by_user_id` / `booking_id` để không nhả nhầm ghế người khác).

### Bài toán 3: Giao dịch phân tán, Outbox 2 chiều & Thanh toán đến muộn (Saga Pattern)
* **Tình huống:** `Booking`, `Payment` và `Showtime` dùng 3 DB tách biệt, không thể dùng `@Transactional` chung. Ngoài ra, có thể xảy ra trường hợp **Late Payment**: User giữ ghế lúc 10:00 (hết hạn 10:10), bấm thanh toán lúc 10:09:59 nhưng 10:10:01 `payment.succeeded` mới tới Booking — đúng lúc Scheduled Job vừa chuyển đơn sang `EXPIRED` và nhả ghế.
* **Giải pháp (Choreography Saga + Transactional Outbox ở cả Booking & Payment):**
  * **Outbox Pattern cho cả 2 phía:**
    * `Payment Service` lưu `PAYMENTS` + ghi `outbox_events` (`payment.succeeded` / `payment.failed`) trong **cùng 1 local transaction**.
    * `Booking Service` cập nhật trạng thái đơn + ghi `outbox_events` (`booking.confirmed` / `booking.cancelled` / `booking.expired` / `payment.refund_requested`) trong **cùng 1 local transaction**.
    * Relay/Scheduler đẩy event từ `outbox_events` lên Kafka, loại bỏ hoàn toàn lỗi Dual-Write.
  * **Chốt/Nhả ghế bất đồng bộ (không gọi sync trong Saga):** `Showtime Service` lắng nghe trực tiếp các event `booking.confirmed` ($\rightarrow$ `BOOKED`), `booking.cancelled` / `booking.expired` ($\rightarrow$ `AVAILABLE`). Nếu `Showtime` tạm thời downtime, Kafka sẽ retry/lưu message cho đến khi xử lý thành công.
  * **Xử lý Late Payment (Compensating Transaction):** Khi `Booking Service` nhận `payment.succeeded` nhưng đơn đã ở trạng thái `EXPIRED` hoặc `CANCELLED` $\rightarrow$ không confirm đơn mà ghi Outbox bắn sự kiện `payment.refund_requested`. `Payment Service` consume sự kiện này để thực hiện hoàn tiền giả lập và chuyển giao dịch sang `REFUNDED`.
  * **Xuất vé an toàn:** `Notification Service` consume `booking.confirmed` (thay vì `payment.succeeded`) để đảm bảo chỉ gửi vé QR khi ghế thực sự đã được xác nhận.

### Bài toán 4: Tránh trừ tiền 2 lần khi mạng lag (Idempotency)
* **Tình huống:** Client gọi `POST /payments` bị timeout mạng nên tự động retry gửi lại request y hệt; hoặc Kafka giao lại message (At-Least-Once delivery).
* **Giải pháp:**
  * Client gửi kèm header `Idempotency-Key` (UUID của lượt thanh toán) khi gọi `POST /payments`.
  * `Payment Service` kiểm tra key này trên Redis / ràng buộc `UNIQUE(idempotency_key)` dưới `payment_db` trước khi xử lý; nếu đã tồn tại thì trả về kết quả giao dịch cũ mà không trừ tiền lần 2.
  * Các Kafka Consumer (`Booking`, `Showtime`, `Notification`) kiểm tra trạng thái hiện tại của aggregate (hoặc `processed_events`) để đảm bảo xử lý message nhiều lần vẫn cho kết quả như nhau.

### Bài toán 5: Chiến lược Caching & Tránh dữ liệu ghế bị cũ (Stale Seat Data)
* **Nguyên tắc:**
  * **Chỉ dùng `@Cacheable` (Cache-Aside) trên Redis cho dữ liệu tĩnh / ít thay đổi:** danh sách phim đang chiếu, thông tin rạp, phòng chiếu, metadata suất chiếu (TTL 5–15 phút, xóa cache khi admin cập nhật).
  * **Không cache trạng thái ghế (`SHOWTIME_SEATS`) bằng `@Cacheable` TTL dài** — truy vấn trực tiếp DB (có index theo `showtime_id`) hoặc cập nhật/xóa cache ngay lập tức mỗi khi trạng thái ghế đổi. Điều này tránh tình trạng người dùng thấy ghế màu xanh (`AVAILABLE`) trên cache nhưng bấm vào liên tục nhận `409 Conflict`.

---

## 3. Thiết kế Database (Database per Service)

> Lưu ý: Các service **không join bảng chéo DB** và **không dùng Foreign Key sang DB của service khác**, chỉ lưu ID tham chiếu. Trong sơ đồ dưới đây, `BOOKING_OUTBOX_EVENTS` và `PAYMENT_OUTBOX_EVENTS` đều có tên bảng thực tế là `outbox_events` nằm riêng trong từng database.

```mermaid
erDiagram
    %% showtime_db
    MOVIES ||--o{ SHOWTIMES : "has"
    THEATERS ||--o{ SCREEN_ROOMS : "contains"
    SCREEN_ROOMS ||--o{ SEATS : "has layout"
    SCREEN_ROOMS ||--o{ SHOWTIMES : "hosts"
    SHOWTIMES ||--o{ SHOWTIME_SEATS : "generates"
    SEATS ||--o{ SHOWTIME_SEATS : "maps to"

    MOVIES {
        bigint id PK
        string title
        int duration_minutes
        string genre
        date release_date
        string poster_url "Nullable (2:3 poster)"
        string backdrop_url "Nullable (16:9 banner)"
    }

    SHOWTIMES {
        bigint id PK
        bigint movie_id FK
        bigint room_id FK
        datetime start_time
        decimal base_price
    }

    SHOWTIME_SEATS {
        bigint id PK
        bigint showtime_id FK "UK(showtime_id, seat_id)"
        bigint seat_id FK
        string seat_code "VD: A1, B5"
        string status "AVAILABLE | LOCKED | BOOKED"
        uuid locked_by_booking_id
        bigint locked_by_user_id
        datetime lock_expires_at
        int version "Optimistic Lock"
    }

    %% booking_db
    BOOKINGS ||--|{ BOOKING_ITEMS : "contains"

    BOOKINGS {
        uuid id PK
        bigint user_id
        bigint showtime_id
        decimal total_amount
        string status "PENDING | CONFIRMED | CANCELLED | EXPIRED"
        datetime expires_at
        datetime created_at
    }

    BOOKING_ITEMS {
        bigint id PK
        uuid booking_id FK
        bigint showtime_seat_id
        string seat_code
        decimal price
    }

    BOOKING_OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type "BOOKING"
        string aggregate_id
        string event_type "BOOKING_CONFIRMED | CANCELLED | EXPIRED | REFUND_REQUESTED"
        jsonb payload
        string status "NEW | SENT"
        datetime created_at
    }

    %% payment_db
    PAYMENTS {
        uuid id PK
        uuid booking_id
        string idempotency_key UK
        decimal amount
        string status "SUCCESS | FAILED | REFUNDED"
        string failure_reason
        datetime created_at
    }

    PAYMENT_OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type "PAYMENT"
        string aggregate_id
        string event_type "PAYMENT_SUCCEEDED | PAYMENT_FAILED | PAYMENT_REFUNDED"
        jsonb payload
        string status "NEW | SENT"
        datetime created_at
    }
```

---

## 4. Luồng dữ liệu chi tiết (Data Flow)

### Luồng cốt lõi: Chọn & Giữ ghế (10 phút) $\rightarrow$ Thanh toán $\rightarrow$ Saga Chốt ghế / Hoàn tiền

```mermaid
sequenceDiagram
    actor U as User
    participant GW as API Gateway
    participant R as Redis
    participant B as Booking Service
    participant S as Showtime Service
    participant P as Payment Service
    participant K as Kafka
    participant N as Notification Service

    %% GIAI ĐOẠN 1: GIỮ GHẾ
    Note over U,S: Giai đoạn 1: Chọn & Giữ ghế (Lease 10 phút)
    U->>GW: 1. POST /bookings (showtimeId, seatIds)
    GW->>GW: Verify JWT & Rate Limit
    GW->>B: Forward request (userId)

    B->>B: Sort seatIds tăng dần (chống Deadlock)
    B->>R: 2. Acquire MultiLock (TTL 5s)
    alt Không lấy được Lock
        R-->>B: Lock Failed
        B-->>U: 409 Conflict (Ghế đang có người thao tác)
    else Lấy Lock thành công
        R-->>B: Lock Acquired
        B->>S: 3. POST /internal/showtimes/{id}/seats/hold (bookingId, seatIds)
        S->>S: Update SHOWTIME_SEATS (AVAILABLE -> LOCKED, @Version)
        S-->>B: 200 OK (Seat prices & lock_expires_at)
        B->>B: 4. Lưu BOOKINGS (PENDING, expires_at = +10m)
        B->>R: 5. Nhả MultiLock ngay lập tức (finally)
        B-->>U: 201 Created (bookingId, totalAmount, expiresAt)
    end

    %% GIAI ĐOẠN 2: THANH TOÁN
    Note over U,K: Giai đoạn 2: Client xác nhận thanh toán (Idempotent)
    U->>GW: 6. POST /payments (bookingId, Idempotency-Key)
    GW->>P: Forward request
    P->>P: 7. Check Idempotency-Key & Xử lý thanh toán (Mock)
    P->>P: Lưu PAYMENTS + Outbox Event (Local TX)
    P-->>U: 202 Accepted / 200 OK (paymentStatus)

    %% GIAI ĐOẠN 3: SAGA BẤT ĐỒNG BỘ
    Note over B,N: Giai đoạn 3: Saga Choreography (Bất đồng bộ qua Outbox -> Kafka)
    alt Thanh toán Thành công
        P->>K: 8a. Publish "payment.succeeded"
        K->>B: Consume "payment.succeeded"
        alt Đơn vẫn còn PENDING & chưa quá hạn
            B->>B: Update Booking -> CONFIRMED + Outbox
            B->>K: 9a. Publish "booking.confirmed"
            K->>S: Consume "booking.confirmed" -> Chốt ghế BOOKED
            K->>N: Consume "booking.confirmed" -> Gửi vé (Email / Log + QR)
        else Late Payment (Đơn đã EXPIRED / CANCELLED)
            B->>B: Giữ nguyên EXPIRED + Ghi Outbox hoàn tiền
            B->>K: 9b. Publish "payment.refund_requested"
            K->>P: Consume "payment.refund_requested" -> Đổi status REFUNDED
        end
    else Thanh toán Thất bại
        P->>K: 8b. Publish "payment.failed"
        K->>B: Consume "payment.failed"
        B->>B: Giữ nguyên PENDING (ADR-0004: cho phép retry trong 10p hold)
        Note over U,B: User có thể bấm New Payment Attempt hoặc Cancel Booking thủ công
    end
```

> **Luồng Quá hạn (Timeout):** Nếu sau 10 phút user không gọi `POST /payments`, Scheduled Job của `Booking Service` sẽ quét các đơn `PENDING` quá `expires_at`, cập nhật sang `EXPIRED` + ghi Outbox bắn `booking.expired` lên Kafka $\rightarrow$ `Showtime Service` consume để trả ghế về `AVAILABLE`.

---

## 5. Lộ trình triển khai theo từng giai đoạn (Phân mức P0 / P1)

> Quy ước ưu tiên: **[P0]** là lõi bắt buộc để dự án hoàn chỉnh, chạy end-to-end và có bằng chứng kỹ thuật mạnh cho CV; **[P1]** là hạng mục nâng cao để cộng thêm điểm khi còn thời gian.

### Giai đoạn 1: Hạ tầng & Catalog Service (Tuần 1)
* **Mục tiêu:** Chạy được Docker nền tảng và quản lý phim, suất chiếu, sơ đồ ghế.
* **Công việc:**
  * **[P0]** Tạo `docker-compose.yml` gồm: PostgreSQL (nhiều DB), Redis, Kafka (KRaft mode).
  * **[P0]** Xây dựng **Showtime Service**:
    * CRUD Phim, Phòng chiếu, Suất chiếu; tự động sinh 50 ghế (`A1`..`E10`) khi tạo suất chiếu mới.
    * API nội bộ `POST /internal/showtimes/{id}/seats/hold` có **Optimistic Locking (`@Version`)**.
  * **[P1]** Tích hợp **Redis Cache (`@Cacheable`)** cho API danh sách phim và thông tin suất chiếu (không cache trạng thái ghế).

### Giai đoạn 2: Trái tim Booking & Concurrency (Tuần 2)
* **Mục tiêu:** Giải quyết triệt để bài toán đặt trùng ghế, deadlock nhiều ghế và tự động nhả ghế quá hạn.
* **Công việc:**
  * **[P0]** Xây dựng **Booking Service** + tích hợp **Redisson** (`RedissonMultiLock` ngắn hạn TTL 5s, sort `seatIds` tăng dần trước khi lock).
  * **[P0]** Gọi `Showtime Service` qua OpenFeign (kèm **Resilience4j** Circuit Breaker / Timeout) để hold ghế 10 phút và lưu đơn `PENDING`.
  * **[P0]** **Kiểm thử tải (Quan trọng nhất cho CV):** Viết Integration Test đa luồng (dùng `ExecutorService` + `CountDownLatch` giả lập 50 luồng cùng đặt 1 ghế `A1` và test đặt chéo `[A1, A2]` vs `[A2, A1]`) $\rightarrow$ xác minh chỉ **1 luồng thành công**, 49 luồng nhận `409 Conflict`, không deadlock.
  * **[P0]** Viết Scheduled Job tự động chuyển đơn `PENDING` quá hạn 10 phút sang `EXPIRED` và ghi Outbox `booking.expired`.

### Giai đoạn 3: Event-Driven Saga, Payment & Late Payment (Tuần 3)
* **Mục tiêu:** Nối luồng bất đồng bộ hoàn chỉnh giữa Booking, Payment, Showtime và Notification.
* **Công việc:**
  * **[P0]** Xây dựng **Payment Service (Mock)** với `POST /payments` hỗ trợ giả lập `SUCCESS` / `FAILED`, kiểm tra `Idempotency-Key` và lưu Outbox Event.
  * **[P0]** Áp dụng **Outbox Pattern** ở cả `Booking Service` và `Payment Service` (Relay/Scheduler đọc `outbox_events` đẩy sang Kafka).
  * **[P0]** Nối Consumer cho `Showtime Service` (chốt `BOOKED` / nhả `AVAILABLE`), `Booking Service` (bao gồm nhánh **Late Payment** bắn `payment.refund_requested`), `Payment Service` (hoàn tiền `REFUNDED`) và **Notification Service** (xuất vé từ `booking.confirmed`).
  * **[P1]** Cấu hình **Dead Letter Queue (DLQ)** & Retry cho Kafka Consumer khi gặp lỗi xử lý message.

### Giai đoạn 4: Bảo mật, Observability & Hoàn thiện CV (Tuần 4)
* **Mục tiêu:** Đóng gói chuyên nghiệp, dễ chạy chỉ với 1 lệnh và dễ trình diễn khi phỏng vấn.
* **Công việc:**
  * **[P0]** Xây dựng **Auth Service** + **API Gateway** (Spring Cloud Gateway định tuyến & xác thực JWT).
  * **[P0]** Viết Integration Test end-to-end bằng **Testcontainers** (chạy Postgres, Redis, Kafka thật trong Docker khi test).
  * **[P0]** Hoàn thiện `README.md` có sơ đồ kiến trúc, kết quả benchmark/test concurrency và hướng dẫn chạy `docker-compose up`.
  * **[P1]** Bật **Redis Rate Limiter** trên API Gateway.
  * **[P1]** Tích hợp **Micrometer Tracing + Zipkin** (thêm Zipkin vào `docker-compose.yml`) để truy vết `traceId` xuyên suốt Gateway $\rightarrow$ Booking $\rightarrow$ Payment $\rightarrow$ Kafka $\rightarrow$ Showtime/Notification.
  * **[P1]** Làm 1 trang UI demo tối giản (sơ đồ ghế 3 màu: Trống / Đang giữ / Đã bán) để quay video/GIF demo 2 tab trình duyệt cùng tranh 1 ghế gắn vào `README.md`.

---

## 6. Bộ Tech Stack đề xuất

* **Language & Framework:** Java 21 (hoặc Java 17), Spring Boot 3.x, Spring Cloud (Gateway, OpenFeign)
* **Database & Cache:** PostgreSQL, Redis (Redisson + Spring Data Redis)
* **Message Broker:** Apache Kafka (Spring Kafka)
* **Resilience:** Resilience4j (Circuit Breaker, Timeout, Retry khi gọi đồng bộ giữa các service)
* **Observability:** Spring Boot Actuator, Micrometer Tracing, Zipkin
* **Testing:** JUnit 5, Mockito, Testcontainers
* **Frontend:** React 19, TypeScript, Vite, Tailwind CSS v4, Three.js (procedural 3D hero), Vitest, Nginx
* **DevOps:** Docker, Docker Compose (`develop.watch` + `docker-compose.dev.yml` HMR), Flyway, Swagger / OpenAPI 3
