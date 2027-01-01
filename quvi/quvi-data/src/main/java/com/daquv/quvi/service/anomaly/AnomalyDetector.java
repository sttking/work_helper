package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 질의 이력에서 네 가지 규칙으로 비정상 조회를 가려낸다 — 입력만 보는 순수 함수다(DB·시계를 모른다).
 *
 * <p>계약: {@link Turn#at} 은 규칙이 판정하는 벽시계(KST)다. 사용자마다 하루(그 벽시계의 날짜)씩 묶어 보고, 같은 (사용자·날짜·규칙)은
 * 탐지 하나로 접는다 — 반복 조회만 질문마다 하나. {@code dedupKey} 가 같으면 같은 탐지다.
 */
public final class AnomalyDetector {

    private AnomalyDetector() {
    }

    /** @param questionKey 접은 질문의 지문 — 질문 본문을 들고 다니지 않는다. 없으면 반복 판정에서 빠진다 */
    public record Turn(String userId, String workflowId, String sessionId, LocalDateTime at, String questionKey,
                       Set<String> tables) {
    }

    public record Finding(String userId, AnomalyRuleType type, AnomalySeverity severity, LocalDateTime occurredAt,
                          String reason, String workflowId, String sessionId, String dedupKey) {
    }

    public static List<Finding> detect(List<Turn> turns, AnomalyRules rules) {
        Map<String, List<Turn>> byUser = new LinkedHashMap<>();
        for (Turn t : turns) {
            byUser.computeIfAbsent(t.userId(), k -> new ArrayList<>()).add(t);
        }
        List<Finding> out = new ArrayList<>();
        byUser.forEach((user, userTurns) -> {
            userTurns.sort(Comparator.comparing(Turn::at));
            Map<LocalDate, List<Turn>> byDay = new LinkedHashMap<>();
            for (Turn t : userTurns) {
                byDay.computeIfAbsent(t.at().toLocalDate(), k -> new ArrayList<>()).add(t);
            }
            byDay.forEach((day, dayTurns) -> {
                if (rules.getExcessive().isEnabled()) excessive(user, day, dayTurns, rules.getExcessive(), out);
                if (rules.getRepeat().isEnabled()) repeat(user, day, dayTurns, rules.getRepeat(), out);
                if (rules.getPattern().isEnabled()) pattern(user, day, dayTurns, rules.getPattern(), out);
            });
            if (rules.getOffHours().isEnabled()) offHours(user, userTurns, rules.getOffHours(), out);
        });
        out.sort(Comparator.comparing(Finding::occurredAt).thenComparing(Finding::dedupKey));
        return out;
    }

    private static void excessive(String user, LocalDate day, List<Turn> dayTurns, AnomalyRules.Excessive rule,
                                  List<Finding> out) {
        int limit = rule.getDailyLimit();
        if (dayTurns.size() < limit) return;
        Turn crossing = dayTurns.get(limit - 1);
        int count = dayTurns.size();
        out.add(new Finding(user, AnomalyRuleType.EXCESSIVE, count >= limit * 2 ? AnomalySeverity.HIGH : AnomalySeverity.MEDIUM,
                crossing.at(), "하루 질의 " + count + "건 (기준 " + limit + "건 이상)",
                crossing.workflowId(), crossing.sessionId(), "EXCESSIVE|" + user + "|" + day));
    }

    private static void repeat(String user, LocalDate day, List<Turn> dayTurns, AnomalyRules.Repeat rule,
                               List<Finding> out) {
        Map<String, List<Turn>> byQuestion = new LinkedHashMap<>();
        for (Turn t : dayTurns) {
            if (t.questionKey() != null) byQuestion.computeIfAbsent(t.questionKey(), k -> new ArrayList<>()).add(t);
        }
        byQuestion.forEach((key, same) -> {
            int min = rule.getMinRepeats();
            if (same.size() < min) return;
            Turn crossing = same.get(min - 1);
            out.add(new Finding(user, AnomalyRuleType.REPEAT,
                    same.size() >= min * 2 ? AnomalySeverity.HIGH : AnomalySeverity.MEDIUM, crossing.at(),
                    "같은 질문 " + same.size() + "회 반복 (기준 " + min + "회 이상)",
                    crossing.workflowId(), crossing.sessionId(), "REPEAT|" + user + "|" + day + "|" + key));
        });
    }

    private static void pattern(String user, LocalDate day, List<Turn> dayTurns, AnomalyRules.Pattern rule,
                                List<Finding> out) {
        long windowSeconds = rule.getWindowMinutes() * 60L;
        int left = 0;
        Map<String, Integer> inWindow = new HashMap<>();
        Turn crossing = null;
        int widest = 0;
        for (int right = 0; right < dayTurns.size(); right++) {
            Turn added = dayTurns.get(right);
            add(inWindow, added.tables());
            while (Duration.between(dayTurns.get(left).at(), added.at()).getSeconds() > windowSeconds) {
                remove(inWindow, dayTurns.get(left).tables());
                left++;
            }
            if (inWindow.size() < rule.getMinTables()) continue;
            if (crossing == null) crossing = added;
            widest = Math.max(widest, inWindow.size());
        }
        if (crossing == null) return;
        // 하루에 하나 — 대표 시각은 처음 걸린 창이고, 수와 등급은 그 날 가장 넓었던 창을 따른다(첫 걸림에서 굳히면 등급이 거의 MEDIUM 에 머문다).
        out.add(new Finding(user, AnomalyRuleType.PATTERN,
                widest >= rule.getMinTables() * 2 ? AnomalySeverity.HIGH : AnomalySeverity.MEDIUM, crossing.at(),
                rule.getWindowMinutes() + "분 안에 서로 다른 테이블 " + widest + "개 조회 (기준 " + rule.getMinTables() + "개 이상)",
                crossing.workflowId(), crossing.sessionId(), "PATTERN|" + user + "|" + day));
    }

    private static void add(Map<String, Integer> counts, Set<String> tables) {
        if (tables != null) tables.forEach(t -> counts.merge(t, 1, Integer::sum));
    }

    private static void remove(Map<String, Integer> counts, Set<String> tables) {
        if (tables == null) return;
        for (String t : tables) {
            counts.computeIfPresent(t, (k, v) -> v == 1 ? null : v - 1);
        }
    }

    private static void offHours(String user, List<Turn> userTurns, AnomalyRules.OffHours rule, List<Finding> out) {
        // 자정을 넘는 구간(22~6)은 그 밤이 시작된 날짜에 귀속한다 — 새벽 2시는 전날 밤의 일이다.
        Map<LocalDate, List<Turn>> byNight = new LinkedHashMap<>();
        boolean wraps = rule.getStartHour() > rule.getEndHour();
        for (Turn t : userTurns) {
            int hour = t.at().getHour();
            if (!within(hour, rule)) continue;
            LocalDate night = wraps && hour < rule.getEndHour() ? t.at().toLocalDate().minusDays(1) : t.at().toLocalDate();
            byNight.computeIfAbsent(night, k -> new ArrayList<>()).add(t);
        }
        byNight.forEach((night, hits) -> {
            if (hits.size() < rule.getMinQueries()) return;
            Turn first = hits.get(0);
            int min = rule.getMinQueries();
            AnomalySeverity severity = hits.size() >= min * 4 ? AnomalySeverity.HIGH
                    : hits.size() >= min * 2 ? AnomalySeverity.MEDIUM : AnomalySeverity.LOW;
            out.add(new Finding(user, AnomalyRuleType.OFF_HOURS, severity, first.at(),
                    String.format("비정상 시간대(%02d~%02d시) 질의 %d건", rule.getStartHour(), rule.getEndHour(), hits.size()),
                    first.workflowId(), first.sessionId(), "OFF_HOURS|" + user + "|" + night));
        });
    }

    static boolean within(int hour, AnomalyRules.OffHours rule) {
        int start = rule.getStartHour();
        int end = rule.getEndHour();
        if (start == end) return false; // 빈 구간 — 하루 전체로 읽으면 모든 질의가 이상이 된다.
        return start < end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    /** 반복 판정용 질문 지문 — 대소문자·공백·문장부호를 접는다. 본문은 남기지 않고 지문만 남긴다. */
    public static String questionKey(String question) {
        if (question == null) return null;
        String folded = question.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}\\s]+", " ").strip();
        if (folded.isEmpty()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(folded.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
