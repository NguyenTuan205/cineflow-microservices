package com.cineflow.common.event;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NonRetryableEventExceptionTest {

    @Test
    void constructsUncheckedExceptionWithMessageOnly() {
        NonRetryableEventException exception = new NonRetryableEventException("Missing bookingId");

        assertThat(exception)
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Missing bookingId")
                .hasNoCause();
    }

    @Test
    void constructsUncheckedExceptionWithMessageAndCause() {
        IllegalStateException cause = new IllegalStateException("Malformed JSON");
        NonRetryableEventException exception = new NonRetryableEventException("Failed to deserialize payload", cause);

        assertThat(exception)
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Failed to deserialize payload")
                .hasCause(cause);
    }
}
