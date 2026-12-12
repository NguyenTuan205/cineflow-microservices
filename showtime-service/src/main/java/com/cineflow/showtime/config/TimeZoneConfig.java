package com.cineflow.showtime.config;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public final class TimeZoneConfig {

    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private TimeZoneConfig() {
    }

    public static OffsetDateTime toVietnamTime(Instant instant) {
        return instant == null ? null : instant.atZone(VIETNAM_ZONE).toOffsetDateTime();
    }
}
