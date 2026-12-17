package com.cineflow.auth.config;

import com.cineflow.auth.entity.Role;
import com.cineflow.auth.entity.User;
import com.cineflow.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminSeedRunner implements ApplicationRunner {

    private final AdminSeedProperties properties;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!properties.enabled()) {
            return;
        }
        String normalizedEmail = properties.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(normalizedEmail)) {
            return;
        }
        User admin = User.builder()
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(properties.password()))
                .fullName(properties.fullName().trim())
                .role(Role.ADMIN)
                .build();
        userRepository.save(admin);
        log.info("Seeded default ADMIN user: {}", normalizedEmail);
    }
}
