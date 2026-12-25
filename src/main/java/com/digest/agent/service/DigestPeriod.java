package com.digest.agent.service;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** Обе границы list_updates включены в период. */
public record DigestPeriod(Instant from, Instant to) {
    public DigestPeriod {
        if (!from.isBefore(to)) {
            throw new DateTimeException("Начало периода должно быть раньше конца.");
        }
    }

    public static DigestPeriod lastHours(int hours, Instant now) {
        return new DigestPeriod(now.minus(Duration.ofHours(hours)), now);
    }

    public static DigestPeriod resolve(Integer lastHours, String from, String to, ZoneId zone, Instant now) {
        if (from == null && to == null) {
            return lastHours(lastHours == null ? 24 : lastHours, now);
        }
        if (lastHours != null || from == null) {
            throw new DateTimeException("Укажите длительность или границы периода с датой начала.");
        }
        return new DigestPeriod(boundary(from, zone, false), to == null ? now : boundary(to, zone, true));
    }

    private static Instant boundary(String value, ZoneId zone, boolean end) {
        if (value.length() == 10) {
            LocalDate date = LocalDate.parse(value);
            return end ? date.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1)
                    : date.atStartOfDay(zone).toInstant();
        }
        return ZonedDateTime.parse(value, DateTimeFormatter.ISO_DATE_TIME.withZone(zone)).toInstant();
    }
}
