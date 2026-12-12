package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.Movie;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MovieRepository extends JpaRepository<Movie, Long> {
}
