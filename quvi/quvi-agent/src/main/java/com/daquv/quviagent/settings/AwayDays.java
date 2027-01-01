package com.daquv.quviagent.settings;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.identity.PersonKey;

/**
 * 사람이 자리를 비운다고 한 날들 — {@link UserSettingService#AWAY} 의 값을 읽는다. 값은 {@code 2027-01-04~2027-01-08} 을 쉼표로 이은
 * 것이고 끝에 시간대가 붙을 수 있다. 첫날과 끝날을 모두 든다.
 */
@Component
public class AwayDays {

    private static final String RANGE = "\\d{4}-\\d{2}-\\d{2}~\\d{4}-\\d{2}-\\d{2}";
    private static final Pattern VALUE = Pattern.compile("(" + RANGE + "(?:, ?" + RANGE + ")*)(?: (\\S+))?");

    // 설정 줄의 칸 길이.
    private static final int MAX_LENGTH = 255;

    private final UserSettingService settings;

    AwayDays(UserSettingService settings) {
        this.settings = settings;
    }

    /** 값에 시간대가 없으면 그 사람이 고른 시간대, 그것도 없으면 제품 시간대로 센다. */
    public boolean covers(String person, Instant at) {
        Map<String, String> chosen = settings.chosen(new PersonKey(person));
        String value = chosen.get(UserSettingService.AWAY);
        String zone = chosen.get(UserSettingService.TIME_ZONE);
        return value != null && covers(value, zone == null ? UserSettingService.PRODUCT_ZONE : ZoneId.of(zone), at);
    }

    static boolean valid(String value) {
        Matcher m = VALUE.matcher(value);
        if (value.length() > MAX_LENGTH || !m.matches() || m.group(2) != null && !ZoneId.getAvailableZoneIds().contains(m.group(2))) {
            return false;
        }
        try {
            for (String range : m.group(1).split(", ?")) {
                String[] days = range.split("~");
                if (LocalDate.parse(days[1]).isBefore(LocalDate.parse(days[0]))) {
                    return false;
                }
            }
            return true;
        } catch (DateTimeException e) {
            return false;
        }
    }

    static boolean covers(String value, ZoneId fallback, Instant at) {
        Matcher m = VALUE.matcher(value);
        if (!valid(value) || !m.matches()) {
            return false;
        }
        LocalDate day = at.atZone(m.group(2) == null ? fallback : ZoneId.of(m.group(2))).toLocalDate();
        for (String range : m.group(1).split(", ?")) {
            String[] days = range.split("~");
            if (!day.isBefore(LocalDate.parse(days[0])) && !day.isAfter(LocalDate.parse(days[1]))) {
                return true;
            }
        }
        return false;
    }
}
