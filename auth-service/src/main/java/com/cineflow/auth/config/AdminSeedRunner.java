package com.cineflow.auth.config;

import com.cineflow.auth.entity.Role;
import com.cineflow.auth.service.AuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminSeedRunner implements ApplicationRunner {

    private final AdminSeedProperties properties;
    private final AuthService authService;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.enabled()) {
            return;
        }
        if (authService.seedUserIfAbsent(properties.email(), properties.password(), properties.fullName(), Role.ADMIN)) {
            log.info("Seeded default ADMIN user: {}", properties.email());
        }
    }
}
