package com.cineflow.notification.unit;

import com.cineflow.notification.dto.NotificationRecord;
import com.cineflow.notification.dto.NotificationType;
import com.cineflow.notification.service.InMemoryNotificationStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryNotificationStoreTest {

    @Test
    void deduplicatesByEventIdAndReturnsNewestFirstWithFilters() {
        InMemoryNotificationStore store = new InMemoryNotificationStore();
        UUID bookingA = UUID.randomUUID();
        UUID bookingB = UUID.randomUUID();
        UUID sharedEventId = UUID.randomUUID();

        NotificationRecord first = new NotificationRecord(
                sharedEventId, NotificationType.TICKET_ISSUED, bookingA, 10L, "CINEFLOW-" + bookingA, "Issued A", Instant.now()
        );
        NotificationRecord duplicate = new NotificationRecord(
                sharedEventId, NotificationType.TICKET_ISSUED, bookingA, 10L, "CINEFLOW-" + bookingA, "Issued A dup", Instant.now()
        );
        NotificationRecord second = new NotificationRecord(
                UUID.randomUUID(), NotificationType.BOOKING_CANCELLED, bookingB, 20L, null, "Cancelled B", Instant.now()
        );

        assertThat(store.add(first)).isTrue();
        assertThat(store.add(duplicate)).isFalse();
        assertThat(store.add(second)).isTrue();

        List<NotificationRecord> all = store.find(null, null);
        assertThat(all).hasSize(2);
        assertThat(all.get(0).eventId()).isEqualTo(second.eventId());
        assertThat(all.get(1).eventId()).isEqualTo(first.eventId());

        assertThat(store.find(bookingA, null))
                .singleElement()
                .extracting(NotificationRecord::eventId)
                .isEqualTo(first.eventId());

        assertThat(store.find(null, 20L))
                .singleElement()
                .extracting(NotificationRecord::eventId)
                .isEqualTo(second.eventId());

        assertThat(store.find(bookingA, 20L)).isEmpty();
    }

    @Test
    void evictsOldestNotificationsBeyond100CapacityBound() {
        InMemoryNotificationStore store = new InMemoryNotificationStore();
        UUID oldestEventId = null;
        UUID newestEventId = null;

        for (int i = 0; i < 105; i++) {
            UUID eventId = UUID.randomUUID();
            if (i == 0) {
                oldestEventId = eventId;
            }
            if (i == 104) {
                newestEventId = eventId;
            }
            store.add(new NotificationRecord(
                    eventId,
                    NotificationType.PAYMENT_REFUNDED,
                    UUID.randomUUID(),
                    (long) i,
                    null,
                    "Refund #" + i,
                    Instant.now()
            ));
        }

        List<NotificationRecord> all = store.find(null, null);
        assertThat(all).hasSize(100);
        assertThat(all.get(0).eventId()).isEqualTo(newestEventId);
        assertThat(all).extracting(NotificationRecord::eventId).doesNotContain(oldestEventId);
    }
}
