package com.daquv.quvi.service.workflow;

import com.daquv.quvi.agent.common.StageTiming;
import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 프로파일 숫자의 정합성. 화면이 "어디가 느렸나"를 이 숫자만 보고 판단하므로
 * 합계·평균이 어긋나면 판독자가 엉뚱한 곳을 최적화한다. prose 로는 잠글 수 없는 정량 보증이라
 * 테스트로 못박는다.
 *   (1) llm/sql_exec: calls·total·avg 가 서로 일치 (avg = total / calls)
 *   (2) app_ms = node 가 돈 벽시계 시간 중 LLM·SQL 을 기다리지 않은 시간 — 겹친 node 를 두 번 세지 않아
 *       경과 시간을 넘지 않고, <b>절대 음수가 아니다</b>. 이 값이 앱 내부 병목(프롬프트 조립·검색·후처리)의
 *       유일한 신호라 부풀거나 0 이나 음수로 새면 엉뚱한 병목을 쫓는다
 *   (3) wall_clock 과 node 합은 <b>서로 독립</b>이다 — 후처리 node 가 병렬로 돌아 node 합이 경과
 *       시간을 넘는 것이 정상이며, 기록은 어느 쪽도 다른 쪽에 맞춰 보정하지 않는다
 *   (4) 시작·종료 중 하나라도 없는 구간은 합계에서 빠진다 (0 으로 세지 않는다)
 *   (5) execTimeMs 가 없는 SQL 시도(compile·게이트 차단)는 sql_exec calls 에 안 들어간다
 *   (6) app_breakdown 은 계측이 붙은 구간만 싣는다 — app_ms 와 합이 맞을 의무가 없다
 *   (7) turn 이 답한 뒤 그 turn 을 읽는 호출의 node 는 합계·호출 수에 들어가지 않는다
 */
@ExtendWith(MockitoExtension.class)
class WorkflowProfileRecorderTest {

    private static final String WORKFLOW_ID = "wf-1";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 8, 26, 10, 0, 0);

    @Mock
    private WorkflowRepository workflowRepository;
    @Mock
    private NodeRepository nodeRepository;
    @Mock
    private TextStoreService textStoreService;
    @Spy
    private MaskedValueRegistry maskedValueRegistry = new MaskedValueRegistry();
    @Mock
    private Nl2sqlResultStorageService resultStorage;

    @InjectMocks
    private WorkflowProfileRecorder recorder;

    @Test
    void 구간_합계와_평균이_서로_어긋나지_않는다() throws Exception {
        // schemaLinking 1초(LLM 0.8초) + sqlAgent 두 번 2초·3초(LLM 1.5초·2초, SQL 0.3초·1.2초)
        Node schemaLinking = node("schemaLinking", 0, 1000, gen(0, 800));
        Node sqlAgent1 = node("sqlAgent", 1000, 3000, gen(1000, 2500));
        Node sqlAgent2 = node("sqlAgent", 3000, 6000, gen(3000, 5000));
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(schemaLinking, sqlAgent1, sqlAgent2));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID))
                .thenReturn(Optional.of(workflow(0, 7561)));

        recorder.record(WORKFLOW_ID, List.of(
                new SqlAttempt("SELECT 1", 300L, 1, null, null),
                new SqlAttempt("SELECT 2", 1200L, 42, null, null),
                // DB 왕복 없이 걸러진 시도 — 시간이 없으니 호출 수에도 안 들어가야 한다
                new SqlAttempt("SELECT bad", null, null, "compile failed", null)),
                List.of(new StageTiming(StageTiming.PROMPT_BUILD, 3, 450),
                        new StageTiming(StageTiming.SQL_ANALYZE, 2, 60)));

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));

        assertThat(profile.get("wall_clock_ms").asLong()).isEqualTo(7561);
        assertThat(profile.get("nodes_total_ms").asLong()).isEqualTo(6000);

        assertThat(profile.path("llm").path("calls").asLong()).isEqualTo(3);
        assertThat(profile.path("llm").path("total_time_ms").asLong()).isEqualTo(800 + 1500 + 2000);
        assertThat(profile.path("llm").path("avg_time_ms").asLong()).isEqualTo(4300 / 3);

        assertThat(profile.path("sql_exec").path("calls").asLong()).isEqualTo(2);
        assertThat(profile.path("sql_exec").path("total_time_ms").asLong()).isEqualTo(1500);
        assertThat(profile.path("sql_exec").path("avg_time_ms").asLong()).isEqualTo(750);

        assertThat(profile.get("app_ms").asLong()).isEqualTo(6000 - 4300 - 1500);

        // 계측이 붙은 구간만 실린다 — 합(510ms)이 app_ms(200ms) 와 일치할 의무는 없다.
        // 구간은 node 밖까지 걸칠 수 있고, 반대로 아직 안 재는 구간도 있다.
        JsonNode breakdown = profile.get("app_breakdown");
        assertThat(breakdown).hasSize(2);
        assertThat(breakdown.get(0).get("name").asText()).isEqualTo(StageTiming.PROMPT_BUILD);
        assertThat(breakdown.get(0).get("calls").asLong()).isEqualTo(3);
        assertThat(breakdown.get(0).get("total_time_ms").asLong()).isEqualTo(450);
        assertThat(breakdown.get(0).get("avg_time_ms").asLong()).isEqualTo(150);

        // 반복 node 는 이름으로 합산 — 반복 횟수 자체가 판독 대상이다. 느린 순 정렬.
        JsonNode nodes = profile.get("nodes");
        assertThat(nodes.get(0).get("name").asText()).isEqualTo("sqlAgent");
        assertThat(nodes.get(0).get("calls").asLong()).isEqualTo(2);
        assertThat(nodes.get(0).get("total_time_ms").asLong()).isEqualTo(5000);
        assertThat(nodes.get(0).get("avg_time_ms").asLong()).isEqualTo(2500);
    }

    @Test
    void node가_병렬로_돌아_합이_경과시간을_넘어도_보정하지_않는다() throws Exception {
        // 후처리 node 는 병렬 실행이라 duration 합이 wall clock 을 넘는다 (실측 사례: node 합 69초,
        // 경과 61초). 어느 한쪽으로 맞추면 화면이 없는 시간을 지어내거나 있는 시간을 지운다.
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("respondent", 0, 4000, gen(0, 3900)),
                        node("label", 0, 4000, gen(0, 3900))));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID))
                .thenReturn(Optional.of(workflow(0, 4200)));

        recorder.record(WORKFLOW_ID, List.of(), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("nodes_total_ms").asLong()).isEqualTo(8000);
        assertThat(profile.get("wall_clock_ms").asLong()).isEqualTo(4200);
        // 겹친 0~4초 중 어느 node 도 LLM 을 기다리지 않은 건 마지막 0.1초뿐이다.
        assertThat(profile.get("app_ms").asLong()).isEqualTo(100);
    }

    // 2026-12-10 (#9860): 실패한 turn 의 Trace 머리 줄에서 앱 내부 16.9초가 전체 경과 8.9초를 넘었다 —
    // 회차 node 안에서 열린 node 의 시간이 두 번 세였다.
    @Test
    void 안쪽_node_시간을_두_번_세지_않아_앱_내부가_경과시간을_넘지_않는다() throws Exception {
        // 회차 node 0~8.9초(LLM 0~1초) 안에서 도구가 연 node 1~8.5초(LLM 1.5~8초), 그 안의 SQL 8~8.3초.
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("orchestrator", 0, 8900, gen(0, 1000)),
                        node("sqlAgent", 1000, 8500, gen(1500, 8000))));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.of(workflow(0, 8950)));

        recorder.record(WORKFLOW_ID, List.of(new SqlAttempt("SELECT 1", 300L, 1, null, at(8300))), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("app_ms").asLong())
                .isEqualTo(8900 - 1000 - 6500 - 300)
                .isLessThanOrEqualTo(profile.get("wall_clock_ms").asLong());
        // 화면은 이 표식이 없는 옛 기록(두 번 세던 때)의 app_ms 를 내지 않는다.
        assertThat(profile.get("app_ms_counted_once").asBoolean()).isTrue();
    }

    @Test
    void node_밖에서_돈_LLM_때문에_app_ms_가_음수로_새지_않는다() throws Exception {
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("sqlAgent", 0, 1000, gen(0, 900))));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());

        recorder.record(WORKFLOW_ID, List.of(new SqlAttempt("SELECT 1", 5000L, 1, null, null)), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("app_ms").asLong()).isZero();
    }

    // 2026-11-10: 시도가 끝난 시각(endedAt)을 날짜 모듈 없는 mapper 로 쓰다 직렬화가 던져, 시도 기록이 통째로 안 남았다.
    @Test
    void 끝난_시각이_있는_SQL_시도도_ISO_문자열로_기록된다() throws Exception {
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID)).thenReturn(List.of());
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());

        recorder.record(WORKFLOW_ID, List.of(new SqlAttempt("SELECT 1", 5L, 1, null, T0.plusSeconds(1))), null);

        JsonNode attempts = JsonMappers.DEFAULT.readTree(capturedField("sqlAttempts"));
        assertThat(attempts.get(0).path("endedAt").asText()).isEqualTo(T0.plusSeconds(1).toString());
    }

    @Test
    void 끝나지_않은_Workflow는_wall_clock_이_null_이다() throws Exception {
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("sqlAgent", 0, 1000, gen(0, 900))));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());

        recorder.record(WORKFLOW_ID, List.of(new SqlAttempt("SELECT 1", 500L, 1, null, null)), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("wall_clock_ms").isNull()).isTrue();
    }

    @Test
    void 끝나지_않은_구간은_합계에서_빠진다() throws Exception {
        Node running = Node.builder().nodeId("n-open").nodeName("sqlAgent").nodeStart(T0)
                .generations(List.of(Generation.builder().id("g-open").generationStart(T0).build()))
                .build();
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("schemaLinking", 0, 1000, gen(0, 800)), running));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());

        recorder.record(WORKFLOW_ID, List.of(), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("nodes_total_ms").asLong()).isEqualTo(1000);
        assertThat(profile.path("llm").path("calls").asLong()).isEqualTo(1);
        assertThat(profile.path("sql_exec").path("calls").asLong()).isZero();
        assertThat(profile.path("sql_exec").path("avg_time_ms").asLong()).isZero();
        // 시도가 없으면 sqlAttempts 필드는 아예 안 쓴다 — 빈 배열도 남기지 않는다.
        verify(textStoreService, never()).write(any(), anyString(), eq("sqlAttempts"), anyString());
    }

    @Test
    void turn_뒤_호출의_node는_turn_의_합계에_들어가지_않는다() throws Exception {
        // 라벨 검토는 turn 이 끝나기 직전에 시작해 turn 보다 오래 돌기도 한다 — turn 의 시간이 아니다.
        when(nodeRepository.findByWorkflowIdWithGenerations(WORKFLOW_ID))
                .thenReturn(List.of(node("respondent", 0, 3000, gen(0, 2900)),
                        node("labelReview", 2000, 9000, gen(2000, 9000))));
        when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.of(workflow(0, 3100)));

        recorder.record(WORKFLOW_ID, List.of(), null);

        JsonNode profile = JsonMappers.DEFAULT.readTree(capturedField("profile"));
        assertThat(profile.get("nodes_total_ms").asLong()).isEqualTo(3000);
        assertThat(profile.path("llm").path("calls").asLong()).isEqualTo(1);
        assertThat(profile.get("nodes")).hasSize(1);
    }

    private String capturedField(String fieldName) {
        ArgumentCaptor<String> field = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(textStoreService, atLeastOnce())
                .write(eq(TextStoreEntityType.WORKFLOW), eq(WORKFLOW_ID), field.capture(), text.capture());
        int index = field.getAllValues().indexOf(fieldName);
        assertThat(index).as("text_store 에 %s 필드가 기록되어야 한다", fieldName).isNotNegative();
        return text.getAllValues().get(index);
    }

    private static Node node(String name, long startOffsetMs, long endOffsetMs, Generation... generations) {
        return Node.builder()
                .nodeId(name + "-" + startOffsetMs)
                .nodeName(name)
                .nodeStart(T0.plusNanos(startOffsetMs * 1_000_000))
                .nodeEnd(T0.plusNanos(endOffsetMs * 1_000_000))
                .generations(List.of(generations))
                .build();
    }

    private static LocalDateTime at(long offsetMs) {
        return T0.plusNanos(offsetMs * 1_000_000);
    }

    private static Generation gen(long startOffsetMs, long endOffsetMs) {
        return Generation.builder()
                .id("g-" + startOffsetMs)
                .generationStart(T0.plusNanos(startOffsetMs * 1_000_000))
                .generationEnd(T0.plusNanos(endOffsetMs * 1_000_000))
                .build();
    }

    private static Workflow workflow(long startOffsetMs, long endOffsetMs) {
        return Workflow.builder()
                .workflowId(WORKFLOW_ID)
                .userId("u-1")
                .workflowStart(T0.plusNanos(startOffsetMs * 1_000_000))
                .workflowEnd(T0.plusNanos(endOffsetMs * 1_000_000))
                .workflowStatus(WorkflowStatus.completed)
                .build();
    }
}
