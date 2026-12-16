package com.cineflow.notification.service;

import com.cineflow.notification.dto.NotificationRecord;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class InMemoryNotificationStore {

    public static final int DEFAULT_CAPACITY = 100;

    private final int maxCapacity;
    private final Deque<NotificationRecord> records;
    private final Set<UUID> seenEventIds;

    public InMemoryNotificationStore() {
        this(DEFAULT_CAPACITY);
    }

    public InMemoryNotificationStore(int maxCapacity) {
        if (maxCapacity <= 0) {
            throw new IllegalArgumentException("maxCapacity must be positive");
        }
        this.maxCapacity = maxCapacity;
        this.records = new ArrayDeque<>(maxCapacity);
        this.seenEventIds = new HashSet<>(maxCapacity);
    }

    public synchronized boolean add(NotificationRecord record) {
        if (record == null) {
            return false;
        }
        if (record.eventId() != null && !seenEventIds.add(record.eventId())) {
            return false;
        }
        if (records.size() >= maxCapacity) {
            NotificationRecord evicted = records.removeLast();
            if (evicted.eventId() != null) {
                seenEventIds.remove(evicted.eventId());
            }
        }
        records.addFirst(record);
        return true;
    }

    public synchronized List<NotificationRecord> find(UUID bookingId, Long userId) {
        return records.stream()
                .filter(r -> bookingId == null || bookingId.equals(r.bookingId()))
                .filter(r -> userId == null || userId.equals(r.userId()))
                .toList();
    }

    public synchronized void clear() {
        records.clear();
        seenEventIds.clear();
    }
}
