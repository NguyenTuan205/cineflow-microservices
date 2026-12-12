# CineFlow Microservices

Hệ thống đặt vé xem phim theo kiến trúc **Event-Driven Microservices** xây dựng bằng **Java 21 & Spring Boot 3**, tập trung giải quyết các bài toán thực tế của hệ thống phân tán:

* **High Concurrency (Chống Double-Booking & Deadlock):** Defense in Depth với Short-lived Redis `RedissonMultiLock` (sort `seatIds` tăng dần) kết hợp Optimistic Locking (`@Version`) dưới PostgreSQL.
* **Distributed Transaction (Saga Choreography + Transactional Outbox 2 chiều):** Đảm bảo nhất quán dữ liệu giữa `booking_db`, `payment_db` và `showtime_db` không mất event.
* **Late Payment Compensation:** Tự động hoàn tiền giả lập (`REFUNDED`) khi thanh toán về sau lúc đơn đã quá hạn (`EXPIRED`).
* **Idempotency & Resilience:** Chống trừ tiền 2 lần với `Idempotency-Key`, Circuit Breaker & Timeout với Resilience4j.

> Tài liệu kiến trúc chi tiết, sơ đồ ER, Sequence Diagram và lộ trình triển khai: **[docs/PROJECT_DESIGN.md](docs/PROJECT_DESIGN.md)**

---

## Cấu trúc dự án

```text
cineflow-microservices/
├── docs/                   # Tài liệu thiết kế & ảnh/GIF demo
├── infra/                  # Script khởi tạo 4 PostgreSQL databases
├── common-events/          # Kafka Event DTOs & ApiError chuẩn
├── api-gateway/            # Spring Cloud Gateway (JWT + Rate Limit)
├── auth-service/           # Đăng ký, đăng nhập, cấp phát JWT (auth_db)
├── showtime-service/       # Phim, Rạp, Suất chiếu, SHOWTIME_SEATS (showtime_db)
├── booking-service/        # Giữ ghế 10p, Đơn hàng, Outbox, Saga (booking_db)
├── payment-service/        # Mock Thanh toán, Idempotency, Hoàn tiền (payment_db)
├── notification-service/   # Kafka Consumer xuất vé QR / gửi thông báo
├── frontend/               # UI demo sơ đồ ghế 3 màu (2 tab tranh ghế)
└── docker-compose.yml      # PostgreSQL, Redis, Apache Kafka (KRaft), Zipkin
```

## Khởi chạy hạ tầng (Local)

```bash
docker compose up -d
```

Sau khi container chạy, hệ thống cung cấp sẵn:
* **PostgreSQL:** `localhost:5432` (tự động tạo sẵn 4 DB: `auth_db`, `showtime_db`, `booking_db`, `payment_db`)
* **Redis:** `localhost:6379`
* **Apache Kafka (KRaft):** `localhost:9092`
* **Zipkin UI:** `http://localhost:9411`
