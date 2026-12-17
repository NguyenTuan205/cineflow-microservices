package com.cineflow.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "auth.admin-seed")
public record AdminSeedProperties(
        boolean enabled,
        String email,
        String password,
        String fullName
) {
}
