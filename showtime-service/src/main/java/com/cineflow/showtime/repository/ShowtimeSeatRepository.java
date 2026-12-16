package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.ShowtimeSeat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ShowtimeSeatRepository extends JpaRepository<ShowtimeSeat, Long> {

    List<ShowtimeSeat> findByShowtimeIdOrderBySeatIdAsc(Long showtimeId);

    List<ShowtimeSeat> findByShowtimeIdAndSeatIdIn(Long showtimeId, Collection<Long> seatIds);

    List<ShowtimeSeat> findByShowtimeIdAndIdIn(Long showtimeId, Collection<Long> ids);
}
