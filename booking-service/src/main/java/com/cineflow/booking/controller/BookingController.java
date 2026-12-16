package com.cineflow.booking.controller;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.service.BookingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/bookings")
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BookingResponse createBooking(
            @RequestHeader("X-User-Id") Long userId,
            @Valid @RequestBody CreateBookingRequest request
    ) {
        return bookingService.createBooking(userId, request);
    }

    @GetMapping("/{bookingId}")
    public BookingResponse getBooking(
            @RequestHeader("X-User-Id") Long userId,
            @PathVariable UUID bookingId
    ) {
        return bookingService.getBookingById(userId, bookingId);
    }

    @GetMapping
    public List<BookingResponse> listBookings(
            @RequestHeader("X-User-Id") Long userId,
            @RequestParam(required = false) BookingStatus status
    ) {
        return bookingService.getUserBookings(userId, status);
    }

    @PostMapping("/{bookingId}/cancel")
    public BookingResponse cancelBooking(
            @RequestHeader("X-User-Id") Long userId,
            @PathVariable UUID bookingId
    ) {
        return bookingService.cancelBooking(userId, bookingId);
    }
}
