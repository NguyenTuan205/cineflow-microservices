package com.cineflow.booking.repository;

import com.cineflow.booking.entity.BookingItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface BookingItemRepository extends JpaRepository<BookingItem, Long> {

    List<BookingItem> findByBookingIdIn(Collection<UUID> bookingIds);
}
