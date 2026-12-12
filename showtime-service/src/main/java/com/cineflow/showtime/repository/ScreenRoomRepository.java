package com.cineflow.showtime.repository;

import com.cineflow.showtime.entity.ScreenRoom;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScreenRoomRepository extends JpaRepository<ScreenRoom, Long> {

    List<ScreenRoom> findByTheaterIdOrderByIdAsc(Long theaterId);

    boolean existsByTheaterIdAndNameIgnoreCase(Long theaterId, String name);
}
