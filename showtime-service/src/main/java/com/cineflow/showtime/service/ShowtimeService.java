package com.cineflow.showtime.service;

import com.cineflow.showtime.config.RedisCacheConfig;
import com.cineflow.showtime.dto.ShowtimeRequest;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.cineflow.showtime.entity.Movie;
import com.cineflow.showtime.entity.ScreenRoom;
import com.cineflow.showtime.entity.Seat;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.Showtime;
import com.cineflow.showtime.entity.ShowtimeSeat;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.repository.MovieRepository;
import com.cineflow.showtime.repository.ScreenRoomRepository;
import com.cineflow.showtime.repository.SeatRepository;
import com.cineflow.showtime.repository.ShowtimeRepository;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ShowtimeService {

    private final ShowtimeRepository showtimeRepository;
    private final MovieRepository movieRepository;
    private final ScreenRoomRepository screenRoomRepository;
    private final SeatRepository seatRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;

    @Transactional
    @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, allEntries = true)
    public ShowtimeResponse create(ShowtimeRequest request) {
        Movie movie = movieRepository.findById(request.movieId())
                .orElseThrow(() -> new ResourceNotFoundException("Movie not found with id: " + request.movieId()));

        ScreenRoom room = screenRoomRepository.findById(request.roomId())
                .orElseThrow(() -> new ResourceNotFoundException("Screen room not found with id: " + request.roomId()));

        Showtime showtime = showtimeRepository.save(Showtime.builder()
                .movie(movie)
                .room(room)
                .startTime(request.startTime().toInstant())
                .basePrice(request.basePrice())
                .build());

        List<Seat> roomSeats = seatRepository.findByRoomIdOrderByIdAsc(room.getId());
        List<ShowtimeSeat> showtimeSeats = roomSeats.stream()
                .map(seat -> ShowtimeSeat.builder()
                        .showtime(showtime)
                        .seat(seat)
                        .seatCode(seat.getSeatCode())
                        .status(SeatStatus.AVAILABLE)
                        .build())
                .toList();
        showtimeSeatRepository.saveAll(showtimeSeats);

        return ShowtimeResponse.from(showtime);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, key = "#movieId != null ? 'movie:' + #movieId : 'all'")
    public List<ShowtimeResponse> getShowtimes(Long movieId) {
        List<Showtime> showtimes = (movieId != null)
                ? showtimeRepository.findByMovieIdOrderByStartTimeAsc(movieId)
                : showtimeRepository.findAllByOrderByStartTimeAsc();
        return showtimes.stream()
                .map(ShowtimeResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.CACHE_SHOWTIME, key = "#id")
    public ShowtimeResponse getById(Long id) {
        return ShowtimeResponse.from(findShowtimeOrThrow(id));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIME, key = "#id")
    })
    public ShowtimeResponse update(Long id, ShowtimeRequest request) {
        Showtime showtime = findShowtimeOrThrow(id);
        Movie movie = movieRepository.findById(request.movieId())
                .orElseThrow(() -> new ResourceNotFoundException("Movie not found with id: " + request.movieId()));

        showtime.setMovie(movie);
        showtime.setStartTime(request.startTime().toInstant());
        showtime.setBasePrice(request.basePrice());

        return ShowtimeResponse.from(showtimeRepository.save(showtime));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIME, key = "#id")
    })
    public void delete(Long id) {
        Showtime showtime = findShowtimeOrThrow(id);
        showtimeRepository.delete(showtime);
    }

    private Showtime findShowtimeOrThrow(Long id) {
        return showtimeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Showtime not found with id: " + id));
    }
}
