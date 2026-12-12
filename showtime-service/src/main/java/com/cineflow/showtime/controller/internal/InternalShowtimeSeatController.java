package com.cineflow.showtime.controller.internal;

import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
import com.cineflow.showtime.service.ShowtimeSeatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/showtimes")
@RequiredArgsConstructor
public class InternalShowtimeSeatController {

    private final ShowtimeSeatService showtimeSeatService;

    @PostMapping("/{showtimeId}/seats/hold")
    public HoldSeatsResponse holdSeats(
            @PathVariable Long showtimeId,
            @Valid @RequestBody HoldSeatsRequest request
    ) {
        return showtimeSeatService.holdSeats(showtimeId, request);
    }
}
