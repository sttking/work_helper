package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.service.anomaly.AnomalyDetector.Finding;
import com.daquv.quvi.service.anomaly.AnomalyDetector.Turn;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 질의 이력(입력)에서 네 규칙이 가려내는 탐지(출력)와, 같은 (사용자·날짜·규칙)이 탐지 하나로 접힌다는
 * 것을 잠근다. 기준값 바로 아래에서는 아무것도 걸리지 않는다.
 *
 * Rule: AW-I2
 */
class AnomalyDetectorTest {

    private static final LocalDateTime NOON = LocalDateTime.of(2026, 11, 2, 12, 0);

    private static Turn turn(String user, int n, LocalDateTime at, String question, Set<String> tables) {
        return new Turn(user, "wf-" + user + "-" + n, "s-" + user, at, question, tables);
    }

    private static List<Turn> many(String user, int count, LocalDateTime start, int stepSeconds) {
        List<Turn> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(turn(user, i, start.plusSeconds((long) i * stepSeconds), "q" + i, Set.of()));
        }
        return out;
    }

    private static AnomalyRules only(AnomalyRuleType type) {
        AnomalyRules rules = new AnomalyRules();
        rules.getExcessive().setEnabled(type == AnomalyRuleType.EXCESSIVE);
        rules.getOffHours().setEnabled(type == AnomalyRuleType.OFF_HOURS);
        rules.getRepeat().setEnabled(type == AnomalyRuleType.REPEAT);
        rules.getPattern().setEnabled(type == AnomalyRuleType.PATTERN);
        return rules;
    }

    @Test
    void excessive_firesOncePerUserDayAtTheLimit_andNotBelow() {
        AnomalyRules rules = only(AnomalyRuleType.EXCESSIVE);
        rules.getExcessive().setDailyLimit(150);

        assertThat(AnomalyDetector.detect(many("kim", 149, NOON, 1), rules)).isEmpty();

        List<Finding> found = AnomalyDetector.detect(many("kim", 160, NOON, 1), rules);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).type()).isEqualTo(AnomalyRuleType.EXCESSIVE);
        assertThat(found.get(0).severity()).isEqualTo(AnomalySeverity.MEDIUM);
        assertThat(found.get(0).workflowId()).isEqualTo("wf-kim-149");
        assertThat(found.get(0).dedupKey()).isEqualTo("EXCESSIVE|kim|2026-11-02");
    }

    @Test
    void excessive_doubleTheLimitIsHigh() {
        AnomalyRules rules = only(AnomalyRuleType.EXCESSIVE);
        rules.getExcessive().setDailyLimit(10);

        assertThat(AnomalyDetector.detect(many("kim", 20, NOON, 1), rules))
                .singleElement().extracting(Finding::severity).isEqualTo(AnomalySeverity.HIGH);
    }

    @Test
    void offHours_wrapsMidnight_andAttributesTheEarlyMorningToTheNightItStarted() {
        AnomalyRules rules = only(AnomalyRuleType.OFF_HOURS); // 22~06
        List<Turn> turns = List.of(
                turn("lee", 0, LocalDateTime.of(2026, 11, 2, 23, 30), "a", Set.of()),
                turn("lee", 1, LocalDateTime.of(2026, 11, 3, 2, 10), "b", Set.of()),
                turn("lee", 2, LocalDateTime.of(2026, 11, 3, 13, 0), "c", Set.of()));

        List<Finding> found = AnomalyDetector.detect(turns, rules);

        assertThat(found).hasSize(1);
        assertThat(found.get(0).dedupKey()).isEqualTo("OFF_HOURS|lee|2026-11-02");
        assertThat(found.get(0).reason()).contains("2건");
    }

    @Test
    void offHours_severityScalesFromTheConfiguredMinQueries() {
        AnomalyRules rules = only(AnomalyRuleType.OFF_HOURS);
        LocalDateTime night = LocalDateTime.of(2026, 11, 2, 23, 0);

        for (int min : new int[]{3, 10}) {
            rules.getOffHours().setMinQueries(min);
            assertThat(AnomalyDetector.detect(many("lee", min, night, 60), rules))
                    .singleElement().extracting(Finding::severity).isEqualTo(AnomalySeverity.LOW);
            assertThat(AnomalyDetector.detect(many("lee", min * 2, night, 60), rules))
                    .singleElement().extracting(Finding::severity).isEqualTo(AnomalySeverity.MEDIUM);
            assertThat(AnomalyDetector.detect(many("lee", min * 4, night, 60), rules))
                    .singleElement().extracting(Finding::severity).isEqualTo(AnomalySeverity.HIGH);
        }
    }

    @Test
    void offHours_emptyRangeFlagsNothing() {
        AnomalyRules rules = only(AnomalyRuleType.OFF_HOURS);
        rules.getOffHours().setStartHour(9);
        rules.getOffHours().setEndHour(9);

        assertThat(AnomalyDetector.detect(many("lee", 5, NOON, 60), rules)).isEmpty();
    }

    @Test
    void repeat_countsTheSameQuestionAfterFolding_andKeepsOneFindingPerQuestion() {
        AnomalyRules rules = only(AnomalyRuleType.REPEAT);
        rules.getRepeat().setMinRepeats(3);
        String key = AnomalyDetector.questionKey("고객 목록 보여줘!");
        assertThat(AnomalyDetector.questionKey("  고객   목록 보여줘 ")).isEqualTo(key);

        List<Turn> turns = new ArrayList<>();
        for (int i = 0; i < 4; i++) turns.add(turn("park", i, NOON.plusMinutes(i), key, Set.of()));
        turns.add(turn("park", 9, NOON.plusMinutes(9), AnomalyDetector.questionKey("다른 질문"), Set.of()));

        List<Finding> found = AnomalyDetector.detect(turns, rules);

        assertThat(found).hasSize(1);
        assertThat(found.get(0).reason()).contains("4회");
        assertThat(found.get(0).dedupKey()).startsWith("REPEAT|park|2026-11-02|");
    }

    @Test
    void pattern_needsDistinctTablesInsideTheWindow() {
        AnomalyRules rules = only(AnomalyRuleType.PATTERN);
        rules.getPattern().setMinTables(3);
        rules.getPattern().setWindowMinutes(10);

        List<Turn> fast = List.of(
                turn("choi", 0, NOON, "a", Set.of("customers")),
                turn("choi", 1, NOON.plusMinutes(3), "b", Set.of("accounts")),
                turn("choi", 2, NOON.plusMinutes(6), "c", Set.of("loans", "customers")));
        assertThat(AnomalyDetector.detect(fast, rules)).hasSize(1);

        List<Turn> slow = List.of(
                turn("choi", 0, NOON, "a", Set.of("customers")),
                turn("choi", 1, NOON.plusMinutes(30), "b", Set.of("accounts")),
                turn("choi", 2, NOON.plusMinutes(60), "c", Set.of("loans")));
        assertThat(AnomalyDetector.detect(slow, rules)).isEmpty();
    }

    @Test
    void pattern_followsTheWidestWindowOfTheDay_butStaysAtTheFirstCrossing() {
        AnomalyRules rules = only(AnomalyRuleType.PATTERN);
        rules.getPattern().setMinTables(3);
        rules.getPattern().setWindowMinutes(10);

        List<Turn> turns = List.of(
                turn("choi", 0, NOON, "a", Set.of("t1")),
                turn("choi", 1, NOON.plusMinutes(1), "b", Set.of("t2")),
                turn("choi", 2, NOON.plusMinutes(2), "c", Set.of("t3")),
                turn("choi", 3, NOON.plusMinutes(3), "d", Set.of("t4", "t5", "t6")));

        List<Finding> found = AnomalyDetector.detect(turns, rules);

        assertThat(found).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AnomalySeverity.HIGH);
            assertThat(f.reason()).contains("테이블 6개");
            assertThat(f.workflowId()).isEqualTo("wf-choi-2");
        });
    }

    @Test
    void users_areJudgedSeparately() {
        AnomalyRules rules = only(AnomalyRuleType.EXCESSIVE);
        rules.getExcessive().setDailyLimit(10);
        List<Turn> turns = new ArrayList<>(many("a", 6, NOON, 1));
        turns.addAll(many("b", 6, NOON, 1));

        assertThat(AnomalyDetector.detect(turns, rules)).isEmpty();
    }
}
