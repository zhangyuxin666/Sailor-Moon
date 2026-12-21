package com.activityassistant.support;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

public final class Times {
    private Times() {}

    public static Instant instant(String value, String timezone) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            // Older records use a local wall time without an offset.
            var local = LocalDateTime.parse(value);
            var zone = ZoneId.of(timezone);
            var offsets = zone.getRules().getValidOffsets(local);
            if (offsets.isEmpty()) {
                throw new DateTimeException("Nonexistent local time in " + zone);
            }
            return local.toInstant(offsets.getFirst());
        }
    }

    public static String ics(String value, String timezone) {
        return DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                .withZone(ZoneOffset.UTC).format(instant(value, timezone));
    }

    public static String escapeIcs(String value) {
        return value.replace("\\", "\\\\").replace("\r\n", "\n").replace("\r", "\n")
                .replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;");
    }
}
