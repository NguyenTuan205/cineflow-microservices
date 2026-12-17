package com.cineflow.auth.dto;

import com.cineflow.auth.entity.Role;
import com.cineflow.auth.entity.User;

import java.time.Instant;

public record UserProfileResponse(
        Long id,
        String email,
        String fullName,
        Role role,
        Instant createdAt
) {
    public static UserProfileResponse from(User user) {
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getCreatedAt()
        );
    }
}
