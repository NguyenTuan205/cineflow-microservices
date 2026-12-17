package com.cineflow.auth.service;

import com.cineflow.auth.dto.AuthResponse;
import com.cineflow.auth.dto.LoginRequest;
import com.cineflow.auth.dto.RegisterRequest;
import com.cineflow.auth.dto.UserResponse;
import com.cineflow.auth.dto.UserSummary;
import com.cineflow.auth.entity.Role;
import com.cineflow.auth.entity.User;
import com.cineflow.auth.exception.DuplicateEmailException;
import com.cineflow.auth.exception.InvalidCredentialsException;
import com.cineflow.auth.exception.UserNotFoundException;
import com.cineflow.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateEmailException(normalizedEmail);
        }

        User saved = saveNewUser(normalizedEmail, request.password(), request.fullName(), Role.CUSTOMER);
        return issueAuthResponse(saved);
    }

    @Transactional
    public boolean seedUserIfAbsent(String email, String rawPassword, String fullName, Role role) {
        String normalizedEmail = normalizeEmail(email);
        if (userRepository.existsByEmail(normalizedEmail)) {
            return false;
        }
        saveNewUser(normalizedEmail, rawPassword, fullName, role);
        return true;
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        User user = userRepository.findByEmail(normalizedEmail)
                .filter(u -> passwordEncoder.matches(request.password(), u.getPasswordHash()))
                .orElseThrow(InvalidCredentialsException::new);

        return issueAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public UserResponse getUser(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException(userId));
        return UserResponse.from(user);
    }

    private User saveNewUser(String normalizedEmail, String rawPassword, String fullName, Role role) {
        User user = User.builder()
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .fullName(fullName.trim())
                .role(role)
                .build();
        return userRepository.save(user);
    }

    private AuthResponse issueAuthResponse(User user) {
        String token = jwtService.generateToken(user);
        return AuthResponse.bearer(token, jwtService.getExpirationSeconds(), UserSummary.from(user));
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
