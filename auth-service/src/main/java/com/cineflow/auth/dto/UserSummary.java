package com.cineflow.auth.dto;

import com.cineflow.auth.entity.Role;
import com.cineflow.auth.entity.User;

public record UserSummary(
        Long id,
        String email,
        String fullName,
        Role role
) {
    public static UserSummary from(User user) {
        return new UserSummary(user.getId(), user.getEmail(), user.getFullName(), user.getRole());
    }
}
