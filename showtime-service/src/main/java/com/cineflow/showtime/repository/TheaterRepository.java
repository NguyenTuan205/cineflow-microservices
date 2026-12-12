package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.Theater;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TheaterRepository extends JpaRepository<Theater, Long> {
}
