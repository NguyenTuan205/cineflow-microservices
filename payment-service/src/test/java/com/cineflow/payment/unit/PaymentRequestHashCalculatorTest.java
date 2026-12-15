package com.cineflow.payment.unit;

import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.service.PaymentRequestHashCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentRequestHashCalculatorTest {

    private final PaymentRequestHashCalculator calculator = new PaymentRequestHashCalculator();

    @Test
    void shouldProduceSameHashForNumericallyEquivalentAmounts() {
        UUID bookingId = UUID.fromString("11111111-1111-1111-1111-111111111111");

        String hash1 = calculator.computeHash(42L, bookingId, new BigDecimal("100"), MockPaymentOutcome.SUCCESS, null);
        String hash2 = calculator.computeHash(42L, bookingId, new BigDecimal("100.0"), MockPaymentOutcome.SUCCESS, null);
        String hash3 = calculator.computeHash(42L, bookingId, new BigDecimal("100.00"), MockPaymentOutcome.SUCCESS, null);

        assertThat(hash1).hasSize(64);
        assertThat(hash1).isEqualTo(hash2).isEqualTo(hash3);
    }

    @Test
    void shouldProduceDistinctHashesWhenAnyCanonicalFieldDiffers() {
        UUID bookingId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID otherBookingId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        String baseline = calculator.computeHash(
                42L, bookingId, new BigDecimal("150000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED"
        );

        assertThat(calculator.computeHash(43L, bookingId, new BigDecimal("150000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED"))
                .isNotEqualTo(baseline);
        assertThat(calculator.computeHash(42L, otherBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED"))
                .isNotEqualTo(baseline);
        assertThat(calculator.computeHash(42L, bookingId, new BigDecimal("150000.01"), MockPaymentOutcome.FAILED, "CARD_DECLINED"))
                .isNotEqualTo(baseline);
        assertThat(calculator.computeHash(42L, bookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS, null))
                .isNotEqualTo(baseline);
        assertThat(calculator.computeHash(42L, bookingId, new BigDecimal("150000.00"), MockPaymentOutcome.FAILED, "INSUFFICIENT_FUNDS"))
                .isNotEqualTo(baseline);
    }
}
