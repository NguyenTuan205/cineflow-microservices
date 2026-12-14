package com.cineflow.booking.service.client;

import com.cineflow.booking.config.ShowtimeFeignConfig;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(
        name = "showtime-service",
        url = "${clients.showtime.url}",
        configuration = ShowtimeFeignConfig.class
)
public interface ShowtimeFeignClient {

    @PostMapping("/internal/showtimes/{showtimeId}/seats/hold")
    HoldSeatsResponse holdSeats(@PathVariable("showtimeId") Long showtimeId, @RequestBody HoldSeatsRequest request);
}
