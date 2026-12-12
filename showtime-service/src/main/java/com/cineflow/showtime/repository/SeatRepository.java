package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.Seat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByRoomIdOrderByIdAsc(Long roomId);
}
