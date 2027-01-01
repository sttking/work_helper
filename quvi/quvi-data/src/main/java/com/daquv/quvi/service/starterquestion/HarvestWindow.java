package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Window;
import com.daquv.quvi.util.ProductZone;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 수확 시간의 판정(SQ-I38). 요일은 그 시간대가 <b>시작하는</b> 날이다 — 19:00~07:00 이 "금" 이면 토요일 06:00 도 안이다.
 * 시간대 기준은 배포의 시간대(KST)다.
 */
final class HarvestWindow {

    static final ZoneId ZONE = ProductZone.ZONE;

    private HarvestWindow() {
    }

    static LocalDateTime nowInZone() {
        return LocalDateTime.now(ZONE);
    }

    static boolean contains(List<Window> windows, LocalDateTime at) {
        if (windows == null) {
            return false;
        }
        int today = at.getDayOfWeek().getValue();
        int yesterday = at.minusDays(1).getDayOfWeek().getValue();
        LocalTime t = at.toLocalTime();
        for (Window w : windows) {
            int from = minutes(w.from());
            int to = minutes(w.to());
            if (from < 0 || to < 0 || from == to) {
                continue;
            }
            int now = t.getHour() * 60 + t.getMinute();
            if (from < to) {
                if (w.days().contains(today) && now >= from && now < to) return true;
            } else {
                // 자정을 넘긴다: 시작한 날의 from 이후, 또는 시작한 다음 날의 to 이전
                if (w.days().contains(today) && now >= from) return true;
                if (w.days().contains(yesterday) && now < to) return true;
            }
        }
        return false;
    }

    /** {@code HH:mm}, 끝에만 {@code 24:00} 을 받는다. 읽지 못하면 -1. */
    static int minutes(String hhmm) {
        if (hhmm == null) return -1;
        try {
            String[] p = hhmm.trim().split(":");
            int h = Integer.parseInt(p[0]);
            int m = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            if (h < 0 || h > 24 || m < 0 || m > 59 || (h == 24 && m != 0)) return -1;
            return h * 60 + m;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    static String dayName(int d) {
        return DayOfWeek.of(d).name();
    }
}
