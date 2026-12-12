package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.Showtime;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    List<Showtime> findByMovieIdOrderByStartTimeAsc(Long movieId);

    List<Showtime> findAllByOrderByStartTimeAsc();
}
