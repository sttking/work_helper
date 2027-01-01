package com.daquv.quvi.migration.boot;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** 보고서의 옛 text_store 칸의 짧은 값을 읽는다 — 읽지 못하면 null 이고, 부르는 보정은 그 값을 없는 것으로 친다. */
final class ReportLegacyValues {

    private ReportLegacyValues() {
    }

    static Long parseLong(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** epoch millis 를 UTC 시각으로. */
    static LocalDateTime epochMillisUtc(String raw) {
        Long millis = parseLong(raw);
        return millis == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }
}
