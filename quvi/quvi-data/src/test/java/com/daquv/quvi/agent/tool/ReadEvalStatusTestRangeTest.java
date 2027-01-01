package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: incident — 2026-11-01 고객 배포의 agent 가 57개 번호를 하나씩 나열해 보냈다가 "50개까지" 거절을 받고
 *          51·52·51개로 되풀이했다. 연속 번호는 구간 한 줄({@code evalCaseRange})로 말할 수 있어야 하고, 그 구간이 한도 안에서
 *          {@code evalCaseIds} 와 같은 케이스를 고른다.
 */
@ExtendWith(MockitoExtension.class)
class ReadEvalStatusTestRangeTest {

    @Test
    void parse_expandsRangesAndSinglesInOrder() {
        assertThat(EvalNoRange.parse("1-3,7, 9-10")).containsExactly(1, 2, 3, 7, 9, 10);
        assertThat(EvalNoRange.parse("27-28,40,46")).containsExactly(27, 28, 40, 46);
        assertThat(EvalNoRange.parse("  ")).isEmpty();
    }

    @Test
    void parse_rejectsWhatItCannotRead_withTheFormatInTheMessage() {
        assertThatThrownBy(() -> EvalNoRange.parse("1~5")).hasMessageContaining("'1-50'");
        assertThatThrownBy(() -> EvalNoRange.parse("0-5")).hasMessageContaining("1 이상");
        assertThatThrownBy(() -> EvalNoRange.parse("9-3")).hasMessageContaining("'3-9'");
        assertThatThrownBy(() -> EvalNoRange.parse("1-99999999")).hasMessageContaining("너무 큽니다");
    }

    @Test
    void parse_aRangeEndingAtIntegerMaxValueTerminates_andManyRangesShareOneCap() {
        // int 루프 변수는 MAX_VALUE 에서 되감겨 끝나지 않고 메모리를 다 먹었다.
        assertThat(EvalNoRange.parse("2147483640-2147483647")).hasSize(8).endsWith(Integer.MAX_VALUE);
        // 구간마다 상한을 걸면 "1-10000,1-10000,…" 로 전체 크기가 끝이 없다.
        assertThatThrownBy(() -> EvalNoRange.parse("1-10000,1-10000")).hasMessageContaining("너무 큽니다");
        assertThat(EvalNoRange.parse("1-10000")).hasSize(10_000);
    }

    @Nested
    class ThroughTheHandler {

        private static final List<EvalCase> CASES = List.of(
                EvalCase.builder().id(101).versionId(5L).displayNo(1).build());

        @Mock private EvalRunService evalRunService;
        @Mock private SettingService quviSettingService;
        @Mock private EvalCaseRepository quviEvalCaseRepository;
        @Mock private TextStoreService textStoreService;
        @Mock private GlobalEvalSettingsService evalExecutionService;
        @Mock private EvalRunComparisonService evalRunComparisonService;

        private ReadEvalStatusHandler handler;
        private AgentState state;

        @BeforeEach
        void setUp() {
            handler = new ReadEvalStatusHandler(
                    evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                    EvalCaseVersionFixtures.oneVersion(5L, CASES), evalExecutionService, evalRunComparisonService);
            state = new AgentState();
            state.setUserId("u1");
            state.setVersionId(5L);
            given(quviSettingService.universeIdOf(any())).willReturn(7L);
        }

        @Test
        void overTheCap_isRejectedNamingTestRangeAsTheWayToSplit() throws Exception {
            String result = whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseRange", "1-57")));

            assertThat(result).contains("\"success\":false").contains("INVALID_ARGUMENT")
                    .contains("57개").contains("evalCaseRange");
        }

        @Test
        void unreadableRange_isRejectedAsInvalidArgument() throws Exception {
            String result = whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseRange", "일부터 오십")));

            assertThat(result).contains("\"success\":false").contains("INVALID_ARGUMENT").contains("evalCaseRange");
        }
    }
}
