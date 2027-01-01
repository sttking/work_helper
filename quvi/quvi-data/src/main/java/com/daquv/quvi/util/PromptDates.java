package com.daquv.quvi.util;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 프롬프트의 {@code {today}} 와 gold SQL 날짜 template 이 함께 보는 "오늘". 존은 JVM 기본 존이 아니라 {@link ProductZone} 이다.
 */
public final class PromptDates {

    private static final ZoneId ZONE = ProductZone.ZONE;
    private static final DateTimeFormatter YYYYMMDD = DateTimeFormatter.ofPattern("yyyyMMdd");

    private PromptDates() {}

    public static ZoneId zone() {
        return ZONE;
    }

    public static String todayStr() {
        return LocalDate.now(ZONE).format(YYYYMMDD);
    }
}
