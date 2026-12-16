package com.cineflow.booking.repository;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") UUID id);

    @EntityGraph(attributePaths = "items")
    Optional<Booking> findWithItemsById(UUID id);

    @EntityGraph(attributePaths = "items")
    List<Booking> findByUserIdOrderByCreatedAtDesc(Long userId);

    @EntityGraph(attributePaths = "items")
    List<Booking> findByUserIdAndStatusOrderByCreatedAtDesc(Long userId, BookingStatus status);

    @Query(
            value = """
                    SELECT * FROM bookings
                    WHERE status = 'PENDING' AND expires_at < :now
                    ORDER BY expires_at ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """,
            nativeQuery = true
    )
    List<Booking> findExpiredPendingBookingsForUpdate(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Query("""
            SELECT COUNT(b) AS expiredCount, MAX(b.expiresAt) AS latestExpiresAt
            FROM Booking b
            WHERE b.userId = :userId
              AND b.showtimeId = :showtimeId
              AND b.status = com.cineflow.booking.entity.BookingStatus.EXPIRED
            """)
    ExpiredBookingStats findExpiredBookingStats(@Param("userId") Long userId, @Param("showtimeId") Long showtimeId);

    interface ExpiredBookingStats {
        long getExpiredCount();

        Instant getLatestExpiresAt();
    }
}
