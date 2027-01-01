package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.AnomalyRuleType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 배포 전체의 감사 하한 — System Admin 이 정한다. Universe 의 규칙은 이 아래로 내려가지 못한다. Anomaly Watch 를 켤지는 하한이 아니라 Universe
 * 가 정한다({@link AnomalyRules#isEnabled}) — 하한은 켜진 Universe 의 규칙 내용만 묶는다.
 *
 * <p>계약: 하한은 <b>저장 때 거절</b>하고 <b>읽을 때도 다시 걸어</b> 적용한다. 하한을 올리기 전에 저장된 규칙이 남아 있어도 그 규칙이
 * 그대로 도는 일이 없어야 해서다. 기준값 상한 0 은 "상한 없음" 이다.
 */
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class AnomalyFloor {

    /** true 면 Detection 읽기를 끌 수 없다. */
    private boolean reviewRequired = true;
    /** 끌 수 없는 규칙의 갈래. 기본은 넷 모두. */
    private Set<AnomalyRuleType> requiredRules = EnumSet.allOf(AnomalyRuleType.class);
    private int maxDailyLimit;
    private int maxMinQueries;
    private int maxMinRepeats;
    private int maxMinTables;
    /** 이상 질의 패턴 시간 창의 최소 길이(분). 기준값 상한과 반대 방향이다 — 창이 짧을수록 덜 걸린다. 0 은 하한 없음. */
    private int minWindowMinutes;
    /** false 면 탐지에서 빼는 계정을 둘 수 없다. */
    private boolean allowExclusions = true;
    private String savedBy;

    public void normalize() {
        maxDailyLimit = Math.max(0, maxDailyLimit);
        maxMinQueries = Math.max(0, maxMinQueries);
        minWindowMinutes = Math.min(1440, Math.max(0, minWindowMinutes));
        // 0 은 상한 없음이라 그대로 두고, 0 보다 크면 규칙 저장이 접는 하한(2)까지만 내린다 — 1 이면 읽을 때 기준값이 1 로 끌려 내려온다.
        maxMinRepeats = maxMinRepeats > 0 ? Math.max(2, maxMinRepeats) : 0;
        maxMinTables = maxMinTables > 0 ? Math.max(2, maxMinTables) : 0;
        requiredRules = requiredRules == null || requiredRules.isEmpty()
                ? EnumSet.noneOf(AnomalyRuleType.class) : EnumSet.copyOf(requiredRules);
    }

    /** 규칙이 이 하한 아래로 내려간 곳. 비면 통과다. */
    public List<String> violations(AnomalyRules rules) {
        List<String> out = new ArrayList<>();
        if (reviewRequired && !rules.getReview().isEnabled()) out.add("Prospector 의 Detection 읽기는 끌 수 없습니다.");
        if (requiredRules.contains(AnomalyRuleType.EXCESSIVE) && !rules.getExcessive().isEnabled()) out.add("과도한 조회 규칙은 끌 수 없습니다.");
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS) && !rules.getOffHours().isEnabled()) out.add("비정상 시간대 규칙은 끌 수 없습니다.");
        // 시작과 끝이 같은 구간은 아무 질의도 걸지 않는다 — 켜 둔 채 끈 것과 같다.
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS) && emptyInterval(rules.getOffHours()))
            out.add("비정상 시간대 규칙의 시작 시각과 끝 시각은 같을 수 없습니다.");
        if (requiredRules.contains(AnomalyRuleType.REPEAT) && !rules.getRepeat().isEnabled()) out.add("반복 조회 규칙은 끌 수 없습니다.");
        if (requiredRules.contains(AnomalyRuleType.PATTERN) && !rules.getPattern().isEnabled()) out.add("이상 질의 패턴 규칙은 끌 수 없습니다.");
        if (maxDailyLimit > 0 && rules.getExcessive().getDailyLimit() > maxDailyLimit)
            out.add("하루 질의 수 기준은 " + maxDailyLimit + " 이하여야 합니다.");
        if (maxMinQueries > 0 && rules.getOffHours().getMinQueries() > maxMinQueries)
            out.add("비정상 시간대 질의 수 기준은 " + maxMinQueries + " 이하여야 합니다.");
        if (maxMinRepeats > 0 && rules.getRepeat().getMinRepeats() > maxMinRepeats)
            out.add("반복 횟수 기준은 " + maxMinRepeats + " 이하여야 합니다.");
        if (maxMinTables > 0 && rules.getPattern().getMinTables() > maxMinTables)
            out.add("테이블 수 기준은 " + maxMinTables + " 이하여야 합니다.");
        if (minWindowMinutes > 0 && rules.getPattern().getWindowMinutes() < minWindowMinutes)
            out.add("이상 질의 패턴의 시간 창은 " + minWindowMinutes + "분 이상이어야 합니다.");
        if (!allowExclusions && !rules.getExclusions().isEmpty()) out.add("이 배포에서는 탐지에서 빼는 계정을 둘 수 없습니다.");
        return out;
    }

    /** 읽을 때 걸어 적용한다 — 하한 아래로 저장돼 있던 값을 하한까지 끌어올린다. */
    public AnomalyRules apply(AnomalyRules rules) {
        if (reviewRequired) rules.getReview().setEnabled(true);
        if (requiredRules.contains(AnomalyRuleType.EXCESSIVE)) rules.getExcessive().setEnabled(true);
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS)) rules.getOffHours().setEnabled(true);
        if (requiredRules.contains(AnomalyRuleType.REPEAT)) rules.getRepeat().setEnabled(true);
        if (requiredRules.contains(AnomalyRuleType.PATTERN)) rules.getPattern().setEnabled(true);
        // 어느 구간이 비정상인지는 하한이 고를 수 없어 기본 구간으로 되돌린다.
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS) && emptyInterval(rules.getOffHours())) {
            AnomalyRules.OffHours standard = new AnomalyRules.OffHours();
            rules.getOffHours().setStartHour(standard.getStartHour());
            rules.getOffHours().setEndHour(standard.getEndHour());
        }
        if (maxDailyLimit > 0) rules.getExcessive().setDailyLimit(Math.min(rules.getExcessive().getDailyLimit(), maxDailyLimit));
        if (maxMinQueries > 0) rules.getOffHours().setMinQueries(Math.min(rules.getOffHours().getMinQueries(), maxMinQueries));
        if (maxMinRepeats > 0) rules.getRepeat().setMinRepeats(Math.min(rules.getRepeat().getMinRepeats(), maxMinRepeats));
        if (maxMinTables > 0) rules.getPattern().setMinTables(Math.min(rules.getPattern().getMinTables(), maxMinTables));
        if (minWindowMinutes > 0) rules.getPattern().setWindowMinutes(Math.max(rules.getPattern().getWindowMinutes(), minWindowMinutes));
        if (!allowExclusions) rules.setExclusions(new ArrayList<>());
        return rules;
    }

    /**
     * {@link #apply} 가 저장된 값을 덮어 보여 준 칸을 요청이 보인 그대로 돌려보냈으면 저장된 값으로 되돌린다. {@link #violations} 를 통과한
     * 요청에만 건다 — 되돌린 값은 하한 아래일 수 있다.
     */
    public void keepStored(AnomalyRules request, AnomalyRules stored) {
        // 화면과 확인 카드는 하한을 건 값을 받아 통째로 보낸다. 그대로 저장하면 하한이 끌어올린 기준값과 비워 보인 제외 대상이
        // Universe 의 값을 덮어, 하한을 풀어도 돌아오지 않는다 — 제외 대상은 등록한 사람 기록까지 사라진다.
        if (reviewRequired && request.getReview().isEnabled()) request.getReview().setEnabled(stored.getReview().isEnabled());
        if (requiredRules.contains(AnomalyRuleType.EXCESSIVE) && request.getExcessive().isEnabled())
            request.getExcessive().setEnabled(stored.getExcessive().isEnabled());
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS) && request.getOffHours().isEnabled())
            request.getOffHours().setEnabled(stored.getOffHours().isEnabled());
        if (requiredRules.contains(AnomalyRuleType.REPEAT) && request.getRepeat().isEnabled())
            request.getRepeat().setEnabled(stored.getRepeat().isEnabled());
        if (requiredRules.contains(AnomalyRuleType.PATTERN) && request.getPattern().isEnabled())
            request.getPattern().setEnabled(stored.getPattern().isEnabled());
        AnomalyRules.OffHours standard = new AnomalyRules.OffHours();
        if (requiredRules.contains(AnomalyRuleType.OFF_HOURS) && emptyInterval(stored.getOffHours())
                && request.getOffHours().getStartHour() == standard.getStartHour()
                && request.getOffHours().getEndHour() == standard.getEndHour()) {
            request.getOffHours().setStartHour(stored.getOffHours().getStartHour());
            request.getOffHours().setEndHour(stored.getOffHours().getEndHour());
        }
        if (maxDailyLimit > 0 && stored.getExcessive().getDailyLimit() > maxDailyLimit
                && request.getExcessive().getDailyLimit() == maxDailyLimit)
            request.getExcessive().setDailyLimit(stored.getExcessive().getDailyLimit());
        if (maxMinQueries > 0 && stored.getOffHours().getMinQueries() > maxMinQueries
                && request.getOffHours().getMinQueries() == maxMinQueries)
            request.getOffHours().setMinQueries(stored.getOffHours().getMinQueries());
        if (maxMinRepeats > 0 && stored.getRepeat().getMinRepeats() > maxMinRepeats
                && request.getRepeat().getMinRepeats() == maxMinRepeats)
            request.getRepeat().setMinRepeats(stored.getRepeat().getMinRepeats());
        if (maxMinTables > 0 && stored.getPattern().getMinTables() > maxMinTables
                && request.getPattern().getMinTables() == maxMinTables)
            request.getPattern().setMinTables(stored.getPattern().getMinTables());
        if (minWindowMinutes > 0 && stored.getPattern().getWindowMinutes() < minWindowMinutes
                && request.getPattern().getWindowMinutes() == minWindowMinutes)
            request.getPattern().setWindowMinutes(stored.getPattern().getWindowMinutes());
        if (!allowExclusions && request.getExclusions().isEmpty()) request.setExclusions(stored.getExclusions());
    }

    private static boolean emptyInterval(AnomalyRules.OffHours offHours) {
        return offHours.getStartHour() == offHours.getEndHour();
    }
}
