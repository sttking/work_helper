package com.daquv.quviagent.settings;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.identity.PersonKey;

/**
 * 사람이 아무것도 울리지 말라고 한, 날마다 돌아오는 시간 — {@link UserSettingService#QUIET_HOURS} 의 값을 읽는다. 값은
 * {@code 22:00-08:00} 이나 {@code 22:00-08:00 Asia/Seoul} 이고, 끝이 시작보다 이르면 다음 날에 끝난다. 시작은 들고 끝은 들지 않는다.
 */
@Component
public class QuietHours {

    private static final Pattern VALUE = Pattern.compile(
            "((?:[01][0-9]|2[0-3]):[0-5][0-9])-((?:[01][0-9]|2[0-3]):[0-5][0-9])(?: (\\S+))?");

    /** 하루치 — 지금 그 안이거나 다음에 올 것이다. */
    public record Window(Instant from, Instant to, ZoneId zone) {

        public boolean covers(Instant at) {
            return !at.isBefore(from) && at.isBefore(to);
        }
    }

    private final UserSettingService settings;

    QuietHours(UserSettingService settings) {
        this.settings = settings;
    }

    /** 그 사람이 정하지 않았으면 없다. 값에 시간대가 없으면 그 사람이 고른 시간대, 그것도 없으면 제품 시간대로 센다. */
    public Optional<Window> of(String person, Instant now) {
        Map<String, String> chosen = settings.chosen(new PersonKey(person));
        String value = chosen.get(UserSettingService.QUIET_HOURS);
        String zone = chosen.get(UserSettingService.TIME_ZONE);
        return value == null ? Optional.empty()
                : window(value, zone == null ? UserSettingService.PRODUCT_ZONE : ZoneId.of(zone), now);
    }

    static boolean valid(String value) {
        Matcher m = VALUE.matcher(value);
        return m.matches() && !m.group(1).equals(m.group(2))
                && (m.group(3) == null || ZoneId.getAvailableZoneIds().contains(m.group(3)));
    }

    static Optional<Window> window(String value, ZoneId fallback, Instant now) {
        Matcher m = VALUE.matcher(value);
        if (!valid(value) || !m.matches()) {
            return Optional.empty();
        }
        LocalTime from = LocalTime.parse(m.group(1));
        LocalTime to = LocalTime.parse(m.group(2));
        ZoneId zone = m.group(3) == null ? fallback : ZoneId.of(m.group(3));
        LocalDate today = now.atZone(zone).toLocalDate();
        // 어제 시작한 밤이 아직 이어질 수 있다. 여름 시간으로 건너뛴 시각에만 걸린 하루치는 비어 있어 다음 날로 넘어간다.
        for (LocalDate day = today.minusDays(1); !day.isAfter(today.plusDays(2)); day = day.plusDays(1)) {
            Instant start = day.atTime(from).atZone(zone).toInstant();
            Instant end = (to.isAfter(from) ? day : day.plusDays(1)).atTime(to).atZone(zone).toInstant();
            if (start.isBefore(end) && now.isBefore(end)) {
                return Optional.of(new Window(start, end, zone));
            }
        }
        return Optional.empty();
    }
}
