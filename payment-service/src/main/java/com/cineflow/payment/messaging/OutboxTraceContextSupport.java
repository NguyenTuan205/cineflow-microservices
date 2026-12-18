package com.cineflow.payment.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * Captures and restores W3C traceparent context across the Transactional Outbox boundary (ADR-0008).
 */
@Component
@RequiredArgsConstructor
public class OutboxTraceContextSupport {

    private static final String TRACEPARENT_HEADER = "traceparent";

    private final ObjectProvider<Tracer> tracerProvider;
    private final ObjectProvider<Propagator> propagatorProvider;

    public String captureCurrentTraceparent() {
        Tracer tracer = tracerProvider.getIfAvailable();
        Propagator propagator = propagatorProvider.getIfAvailable();
        if (tracer == null || propagator == null || tracer.currentSpan() == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(tracer.currentSpan().context(), carrier, Map::put);
        return carrier.get(TRACEPARENT_HEADER);
    }

    public void runWithTraceparent(String traceparent, String spanName, ThrowingRunnable action) throws Exception {
        Tracer tracer = tracerProvider.getIfAvailable();
        Propagator propagator = propagatorProvider.getIfAvailable();
        if (!StringUtils.hasText(traceparent) || tracer == null || propagator == null) {
            action.run();
            return;
        }

        Map<String, String> carrier = Map.of(TRACEPARENT_HEADER, traceparent);
        Span span = propagator.extract(carrier, Map::get)
                .name(spanName)
                .start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            action.run();
        } catch (Exception ex) {
            span.error(ex);
            throw ex;
        } finally {
            span.end();
        }
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
