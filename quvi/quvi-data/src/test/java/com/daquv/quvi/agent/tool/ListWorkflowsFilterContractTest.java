package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — agent 가 건 조건은 <b>그대로 적용되거나 거절된다. 조용히 넓어지지 않는다.</b>
 *
 * <p>이 도구의 쓰임이 "다시 봐야 할 발화를 찾는 것"이라, 조건이 소리 없이 풀리면 좁힌 목록이 전체
 * 목록으로 바뀌고 호출자는 그 사실을 모른 채 결론짓는다. 운영자 화면이 쓰는 필터는 미지의 상태값을
 * 버리도록 되어 있는데(옛 링크가 목록을 비우지 않게 하려고), 그 관대함이 여기선 독이다.
 *
 * <p>반대 방향도 같이 잠근다 — 범위(Universe)는 호출자의 등급이 정하지 인자가 정하지 않는다.
 * 그리고 실제로 적용된 시간 창은 응답에 되실린다: {@code hours} 와 {@code startFrom} 이 함께 왔을 때
 * 어느 쪽이 이겼는지 호출자가 응답만 보고 알 수 있어야 한다.
 *
 * Rule: TR-C7
 */
@ExtendWith(MockitoExtension.class)
class ListWorkflowsFilterContractTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 20, 12, 0);

    @Mock private TraceReadService traceReadService;
    @Captor private ArgumentCaptor<TraceFilter> filterCaptor;

    private ListWorkflowsHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ListWorkflowsHandler(traceReadService,
                Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        state = new AgentState();
        state.setUserId("operator");
        lenient().when(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .thenReturn(TracePage.of(List.of(), 0, 20, 0));
    }

    @Test
    void anUnknownStatusIsRefused_notQuietlyDropped() throws Exception {
        JsonNode response = call(args -> args.put("status", "failed"));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        // 가능한 값을 알려 준다 — 거절만 하면 모델이 같은 오타로 다시 부른다
        assertThat(response.path("error").path("message").asText()).contains("error");
    }

    @Test
    void aKnownStatusReachesTheQuery() throws Exception {
        call(args -> args.put("status", "ERROR"));

        assertThat(capturedFilter().status()).isEqualTo("error");
    }

    /** 성공으로 끝난 틀린 답은 상태값으로 안 걸린다 — 표식 축이 따로 전달되어야 한다. */
    @Test
    void theSignalAxisReachesTheQuery_separatelyFromStatus() throws Exception {
        call(args -> args.put("hasSignal", true));

        TraceFilter filter = capturedFilter();
        assertThat(filter.hasSignal()).isTrue();
        assertThat(filter.status()).isNull();
    }

    @Test
    void theSignalAxisIsOffUnlessAsked() throws Exception {
        call(args -> { });

        assertThat(capturedFilter().hasSignal()).isFalse();
    }

    @Test
    void anExplicitStartFromWinsOverHours_andTheAppliedWindowIsEchoed() throws Exception {
        JsonNode response = call(args -> {
            args.put("hours", 1);
            args.put("startFrom", "2026-09-15T13:00:00");
            args.put("startTo", "2026-09-16");
        });

        LocalDateTime expected = LocalDateTime.of(2026, 9, 15, 13, 0);
        assertThat(capturedFilter().startFrom()).isEqualTo(expected);
        assertThat(response.path("data").path("startFrom").asText()).startsWith("2026-09-15");
        assertThat(response.path("data").has("windowCut")).isFalse();
    }

    /** hours 에만 걸린 상한은 startFrom 하나로 비껴간다 — 창 자체가 잘리고, 잘렸다는 사실이 응답에 실린다. */
    @Test
    void anExplicitWindowLongerThanTheCapIsCut_andTheCutIsSaid() throws Exception {
        JsonNode response = call(args -> {
            args.put("startFrom", "2000-01-01");
            args.put("startTo", "2026-09-15");
        });

        TraceFilter filter = capturedFilter();
        LocalDateTime end = LocalDateTime.of(2026, 9, 15, 23, 59, 59);
        assertThat(filter.startTo()).isEqualTo(end);
        assertThat(filter.startFrom()).isEqualTo(end.minusDays(90));
        assertThat(response.path("data").path("startFrom").asText()).startsWith("2026-06-17");
        assertThat(response.path("data").path("windowCut").asText()).isNotBlank();
    }

    /** startTo 가 없으면 창의 끝은 지금이다 — 미래의 startTo 도 지금으로 본다(그에 맞춰 당기면 창이 빈다). */
    @Test
    void anOpenEndedStartFromIsCutFromNow() throws Exception {
        call(args -> {
            args.put("startFrom", "2000-01-01");
            args.put("startTo", "2999-12-31");
        });

        assertThat(capturedFilter().startFrom()).isEqualTo(NOW.minusDays(90));
    }

    /** 하루를 통째로 보겠다는 요청이 상한에서 자정으로 해석되면 그 날이 통째로 빠진다. */
    @Test
    void aDateOnlyWindowSpansTheWholeDay() throws Exception {
        call(args -> {
            args.put("startFrom", "2026-09-15");
            args.put("startTo", "2026-09-15");
        });

        TraceFilter filter = capturedFilter();
        assertThat(filter.startFrom()).isEqualTo(LocalDateTime.of(2026, 9, 15, 0, 0, 0));
        assertThat(filter.startTo()).isEqualTo(LocalDateTime.of(2026, 9, 15, 23, 59, 59));
    }

    @Test
    void noTimeArgumentMeansTheLastDay_notAllOfHistory() throws Exception {
        call(args -> { });

        assertThat(capturedFilter().startFrom()).isEqualTo(NOW.minusHours(24));
    }

    @Test
    void anOversizedHoursIsCappedAtThirtyDays() throws Exception {
        call(args -> args.put("hours", 10000));

        assertThat(capturedFilter().startFrom()).isEqualTo(NOW.minusHours(24 * 30));
    }

    /** 0 이하의 hours 를 그대로 쓰면 창이 비거나 미래로 뒤집힌다 — 기본 하루로 본다. */
    @Test
    void aNonPositiveHoursFallsBackToTheLastDay() throws Exception {
        call(args -> args.put("hours", 0));

        assertThat(capturedFilter().startFrom()).isEqualTo(NOW.minusHours(24));
    }

    /** 대화 하나를 모으는 호출 — 그 session 으로만 좁고, 기본 창은 하루가 아니라 상한이다(앞 turn 이 빠지지 않게). */
    @Test
    void aSessionNarrowsToThatConversation_overTheLongestWindow() throws Exception {
        call(args -> args.put("sessionId", " s-42 "));

        TraceFilter filter = capturedFilter();
        assertThat(filter.sessionId()).isEqualTo("s-42");
        assertThat(filter.startFrom()).isEqualTo(NOW.minusDays(30));
    }

    /** agent 는 지금 시각을 몰라 "최근 5분"을 startFrom 으로 못 짚는다 — 분 단위 창이 hours 를 이기고 되실린다. */
    @Test
    void minutesWinOverHours_andTheAppliedWindowIsEchoed() throws Exception {
        JsonNode response = call(args -> {
            args.put("status", "error");
            args.put("minutes", 5);
            args.put("hours", 24);
        });

        assertThat(capturedFilter().startFrom()).isEqualTo(NOW.minusMinutes(5));
        assertThat(response.path("data").path("startFrom").asText()).startsWith("2026-09-20T11:55");
    }

    @Test
    void anExplicitStartFromWinsOverMinutes() throws Exception {
        call(args -> {
            args.put("minutes", 5);
            args.put("startFrom", "2026-09-20T09:00:00");
        });

        assertThat(capturedFilter().startFrom()).isEqualTo(LocalDateTime.of(2026, 9, 20, 9, 0));
    }

    @Test
    void theAnalysisIntentFilterReachesTheQueryAsTheMeaningsItAccepts() throws Exception {
        call(args -> args.put("analysisIntent", " Analysis "));
        assertThat(capturedFilter().analysisIntents()).containsExactly("analysis");
    }

    @Test
    void notAnalysisIsAValueOfItsOwn() throws Exception {
        call(args -> args.put("analysisIntent", "not_analysis"));
        assertThat(capturedFilter().analysisIntents()).containsExactly("not_analysis");
    }

    @Test
    void anUnknownAnalysisIntentIsRefused_notQuietlyDropped() throws Exception {
        JsonNode response = call(args -> args.put("analysisIntent", "cause"));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(response.path("error").path("message").asText()).contains("analysis", "not_analysis");
    }

    /** 상한이 없으면 한 호출이 테이블 전체를 센다 — 넘겨 준 값이 아니라 상한이 걸려야 한다. */
    @Test
    void anOversizedPageIsCappedRatherThanHonored() throws Exception {
        JsonNode response = call(args -> args.put("limit", 5000));

        assertThat(response.path("data").path("limit").asInt()).isEqualTo(100);
    }

    private TraceFilter capturedFilter() {
        verify(traceReadService).listWorkflowsForAgent(anyString(), filterCaptor.capture(), any(), anyInt(), anyInt());
        return filterCaptor.getValue();
    }

    private JsonNode call(Consumer<Map<String, Object>> build) throws Exception {
        Map<String, Object> args = new HashMap<>();
        build.accept(args);
        return JsonMappers.DEFAULT.readTree(whenSuccess("listWorkflows", handler.execute(state, "listWorkflows", args)));
    }
}
