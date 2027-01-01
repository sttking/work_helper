package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.entity.EvalRunStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 Eval Case 의 뒤집힘은 맨 끝 run 과 같은 version 에서, 끝난 앞 run 넷과 그 run 이 이루는 다섯 run
 *          안에서 판정이 두 번 이상 바뀐 경우다. 판정 없는 결과는 건너뛰고, 한 번만 바뀐 것은 뒤집힘이 아니다.
 *
 * <p>이 규칙이 화면(run 비교)과 어긋나면 같은 케이스를 화면은 흔들림, agent 는 회귀로 읽는다.
 *
 * Rule: TI-I83
 */
class CaseHistoryFlipsTest {

    @Test
    void goingAndComingBackWithinFiveRunsIsAFlip() {
        assertThat(flips(history(Bucket.PASS, Bucket.FAIL, Bucket.PASS))).isTrue();
    }

    @Test
    void aSingleChangeIsARegressionCandidateNotAFlip() {
        assertThat(flips(history(Bucket.PASS, Bucket.PASS, Bucket.FAIL))).isFalse();
    }

    @Test
    void resultsWithoutAVerdictAreSkippedNotCountedAsAChange() {
        assertThat(flips(
                history(Bucket.PASS, Bucket.NOT_JUDGED, Bucket.PASS, Bucket.NOT_JUDGED, Bucket.PASS))).isFalse();
    }

    @Test
    void onlyTheLastFiveRunsCount() {
        // 가장 오래된 두 번의 뒤집힘은 창 밖이다
        assertThat(flips(history(
                Bucket.PASS, Bucket.FAIL, Bucket.PASS, Bucket.PASS, Bucket.PASS, Bucket.PASS, Bucket.PASS))).isFalse();
    }

    @Test
    void runsOfAnEarlierVersionDoNotCount() {
        List<EvalCaseHistoryEntryDto> history = List.of(
                entry(1L, 4L, Bucket.PASS), entry(2L, 4L, Bucket.FAIL),
                entry(3L, 5L, Bucket.PASS), entry(4L, 5L, Bucket.PASS));

        assertThat(flips(history)).isFalse();
    }

    @Test
    void noHistoryIsNoFlip() {
        assertThat(flips(List.of())).isFalse();
    }

    /** 케이스를 건너뛴 run 도 창에 든다 — 창은 version 의 가장 최근 완료 run 다섯이고 케이스의 마지막 결과 다섯이 아니다. */
    @Test
    void aRunThatSkippedTheCaseStillCountsTowardTheFive() {
        // 이 케이스의 결과는 run 1~3 뿐이고 version 의 최근 다섯은 run 3~7 — 창 안의 결과는 run 3 하나라 바뀐 적이 없다
        List<EvalCaseHistoryEntryDto> history = List.of(
                entry(1L, 5L, Bucket.PASS), entry(2L, 5L, Bucket.FAIL), entry(3L, 5L, Bucket.PASS));

        assertThat(EvalRunComparisonService.flipsIn(history, Set.of(3L, 4L, 5L, 6L, 7L))).isFalse();
        assertThat(EvalRunComparisonService.flipsIn(history, Set.of(1L, 2L, 3L, 4L, 5L))).isTrue();
    }

    /** 이력의 끝 version 의 run 다섯을 창으로 본다 — 앞 version 의 결과는 창 밖이다. */
    private static boolean flips(List<EvalCaseHistoryEntryDto> history) {
        if (history.isEmpty()) return false;
        Long version = history.get(history.size() - 1).getVersionId();
        Set<Long> window = new java.util.LinkedHashSet<>();
        for (int i = history.size() - 1; i >= 0 && window.size() < 5; i--) {
            EvalCaseHistoryEntryDto e = history.get(i);
            if (java.util.Objects.equals(e.getVersionId(), version) && e.getRunStatus() == EvalRunStatus.COMPLETED) {
                window.add(e.getRunId());
            }
        }
        return EvalRunComparisonService.flipsIn(history, window);
    }

    private static List<EvalCaseHistoryEntryDto> history(Bucket... buckets) {
        long id = 0;
        List<EvalCaseHistoryEntryDto> out = new ArrayList<>();
        for (Bucket b : buckets) out.add(entry(++id, 5L, b));
        return out;
    }

    private static EvalCaseHistoryEntryDto entry(Long runId, Long versionId, Bucket bucket) {
        return EvalCaseHistoryEntryDto.builder().runId(runId).versionId(versionId)
                .runStatus(EvalRunStatus.COMPLETED).bucket(bucket).build();
    }
}
