package com.cineflow.showtime.controller;

import com.cineflow.showtime.dto.ScreenRoomRequest;
import com.cineflow.showtime.dto.ScreenRoomResponse;
import com.cineflow.showtime.dto.TheaterRequest;
import com.cineflow.showtime.dto.TheaterResponse;
import com.cineflow.showtime.service.ScreenRoomService;
import com.cineflow.showtime.service.TheaterService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/theaters")
@RequiredArgsConstructor
public class TheaterController {

    private final TheaterService theaterService;
    private final ScreenRoomService screenRoomService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TheaterResponse createTheater(@Valid @RequestBody TheaterRequest request) {
        return theaterService.create(request);
    }

    @GetMapping
    public List<TheaterResponse> listTheaters() {
        return theaterService.getAll();
    }

    @GetMapping("/{theaterId}")
    public TheaterResponse getTheater(@PathVariable Long theaterId) {
        return theaterService.getById(theaterId);
    }

    @PutMapping("/{theaterId}")
    public TheaterResponse updateTheater(@PathVariable Long theaterId, @Valid @RequestBody TheaterRequest request) {
        return theaterService.update(theaterId, request);
    }

    @DeleteMapping("/{theaterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTheater(@PathVariable Long theaterId) {
        theaterService.delete(theaterId);
    }

    @PostMapping("/{theaterId}/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public ScreenRoomResponse createScreenRoom(
            @PathVariable Long theaterId,
            @Valid @RequestBody ScreenRoomRequest request
    ) {
        return screenRoomService.createRoom(theaterId, request);
    }

    @GetMapping("/{theaterId}/rooms")
    public List<ScreenRoomResponse> listScreenRooms(@PathVariable Long theaterId) {
        return screenRoomService.getRoomsByTheater(theaterId);
    }
}
