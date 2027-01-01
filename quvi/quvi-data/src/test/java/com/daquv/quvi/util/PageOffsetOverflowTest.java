package com.daquv.quvi.util;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository.Condition;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-12-31 (#11889) 목록의 쪽 번호에 상한이 없어, 건너뛸 행 수(쪽 × 크기)가 int 를 넘으면 500 이 되거나
 * 넘친 값이 가리키는 엉뚱한 쪽이 나왔다. 넘는 쪽은 400 으로 거절하고, 넘지 않는 마지막 쪽까지는 끝을 지난 빈 쪽으로 답한다.
 *
 * <p>쪽을 나누는 길 셋(Spring Data · 직접 짠 질의 · 읽어 둔 목록 자르기)을 하나씩 부른다.
 */
class PageOffsetOverflowTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 990_889L;
    private static final int SIZE = 20;
    private static final int LAST_READABLE = Integer.MAX_VALUE / SIZE;
    /** 쪽 × 크기가 int 를 한 바퀴 돌아 4 가 되는 쪽 — 음수가 아니라서 오류 없이 첫 쪽 언저리를 읽는다. */
    private static final int WRAPS_TO_THE_FRONT = 214_748_365;

    @Autowired private EvalRunComparisonService evalRuns;
    @Autowired private AnalysisEvidenceQueryRepository evidence;
    @Autowired private SuggestionReviewService suggestions;

    private Map<String, IntConsumer> lists() {
        Map<String, IntConsumer> lists = new LinkedHashMap<>();
        lists.put("Spring Data", page -> evalRuns.runPage(UNIVERSE, null, null, page, SIZE));
        lists.put("직접 짠 질의", page -> evidence.findWorkflows(
                new Condition(List.of(), null, null, false, null, null, null, null), page, SIZE));
        lists.put("읽어 둔 목록", page -> suggestions.list(UNIVERSE,
                new SuggestionReviewService.Filter(null, null, null, null, null),
                SuggestionReviewService.Grouping.ANY, SuggestionReviewService.Sort.RECENT, page, SIZE));
        return lists;
    }

    @Test
    @DisplayName("건너뛸 행 수가 int 를 넘는 쪽은 400 으로 거절한다")
    void aPageWhoseOffsetOverflowsIsRefused() {
        lists().forEach((name, read) -> {
            for (int page : new int[]{LAST_READABLE + 1, WRAPS_TO_THE_FRONT, Integer.MAX_VALUE}) {
                assertThatThrownBy(() -> read.accept(page)).as("%s, page=%d", name, page)
                        .isInstanceOfSatisfying(BusinessException.class, e ->
                                assertThat(e.getHttpStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
            }
        });
    }

    @Test
    @DisplayName("넘지 않는 쪽은 끝을 지났어도 거절하지 않는다")
    void aPagePastTheEndStillAnswers() {
        lists().forEach((name, read) -> {
            for (int page : new int[]{0, 1, LAST_READABLE}) {
                assertThatCode(() -> read.accept(page)).as("%s, page=%d", name, page).doesNotThrowAnyException();
            }
        });
    }
}
