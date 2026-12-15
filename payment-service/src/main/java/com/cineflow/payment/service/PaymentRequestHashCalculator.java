package com.cineflow.payment.service;

import com.cineflow.payment.dto.MockPaymentOutcome;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class PaymentRequestHashCalculator {

    public String computeHash(
            Long userId,
            UUID bookingId,
            BigDecimal amount,
            MockPaymentOutcome outcome,
            String normalizedFailureReason
    ) {
        String normalizedAmount = amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
        String reasonPart = normalizedFailureReason == null ? "" : normalizedFailureReason;
        String canonical = userId + "|" + bookingId + "|" + normalizedAmount + "|" + outcome.name() + "|" + reasonPart;
        return sha256Hex(canonical);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
