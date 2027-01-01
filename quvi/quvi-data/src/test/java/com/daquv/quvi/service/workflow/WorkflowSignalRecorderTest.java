package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 실패 판정이 workflow_status 하나에 매달리지 않고, 그러면서 <b>새 상태
 * 어휘를 만들지 않는다</b>. 운영자는 신고가 오기 전에 이 표식만 보고 열어볼 발화를 고르므로,
 * 표식이 실제와 어긋나면 목록이 "볼 것을 고르는 자리" 이기를 그만둔다.
 *   (1) 실행이 실제로 일어난 턴의 0행만 빈 결과다 — SQL 을 안 쓴 답(인사·되묻기)의 0행은 아니다
 *   (2) 실행 왕복 전에 걸린 시도와 돌다가 실패한 시도는 서로 다른 표식이다
 *   (3) 건너뛴 사유는 기록된 고정 어휘 그대로 실리고, 정상 분기(결과 있음·주제 안쪽)는 안 실린다
 *   (4) 조립됐는데 사유 없이 안 돈 node 는 차집합으로 잡는다 — 사유가 적힌 node 는 설명된 것이다
 *   (5) active 잔류가 있으면 "안 돎" 과 "도중에 죽음" 이 섞이므로 차집합을 내지 않는다
 *   (6) 표식이 하나도 없으면 값을 null 로 둔다 — 목록의 "표식 있는 것만" 이 값의 존재로 성립한다
 *   (7) resume 턴의 차집합과 active 판정은 가장 늦게 조립된 기록 이후의 node row 만 센다 — 칸 번호가 아니라 조립 시각으로
 *       고르고, node 시작 시각이 초 단위로 잘려 남아도 같은 초의 node 는 이번 시도의 것이다
 *   (8) 모르는 판(_schema)의 조립 기록은 해석을 포기한다 — 안 돎·건너뛴 사유 표식을 굳히지 않는다
 *   (9) turn 이 답한 뒤 그 turn 을 읽는 호출의 node 가 도는 중이어도 active 로 세지 않는다
 *   (10) 표식이 컬럼 폭을 넘으면 앞쪽 표식만 남는다 — 쓰기가 통째로 실패해 표식이 다 사라지지 않는다
 *   (11) active 잔류는 조립 기록이 없거나 읽히지 않아도 표식으로 남는다 — 조립 기록은 빠질 수 있고, 이 사실은 node row 만으로 선다
 *   (12) 오류로 끝난 turn 에서 마지막으로 돈 단계 뒤의 node 는 차례가 오지 않은 것이라 안 돎으로 세지 않는다 — 돈 단계 앞에서
 *        빠진 node 는 오류로 끝난 turn 에서도 센다
 *
 * Rule: TR-I5, TR-I6
 */
@ExtendWith(MockitoExtension.class)
class WorkflowSignalRecorderTest {

    private static final String WORKFLOW_ID = "wf-1";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 16, 10, 0);

    @Mock
    private Nl2sqlResultStorageService nl2sqlResultStorageService;
    @Mock
    private WorkflowRepository workflowRepository;
    @Mock
    private WorkflowTraceReader workflowTraceReader;
    @Mock
    private TextStoreService textStoreService;
    @Mock
    private StoredValueCipher storedValueCipher;

    private WorkflowSignalRecorder recorder;

    @BeforeEach
    void setUp() {
        lenient().when(storedValueCipher.open(anyString())).thenAnswer(i -> i.getArgument(0));
        recorder = new WorkflowSignalRecorder(nl2sqlResultStorageService, workflowRepository, workflowTraceReader,
                new TurnAssemblyRecord(new TurnRecords(textStoreService, storedValueCipher)));
    }

    @Test
    void 실행된_턴의_0행은_건너뛴_사유와_같은_말로_실린다() {
        givenRowCount(0);

        recorder.record(WORKFLOW_ID, List.of(attempt(120L, null)));

        assertThat(writtenSignals()).isEqualTo("no_data");
    }

    @Test
    void 행이_나온_턴엔_표식이_없다() {
        givenRowCount(42);

        recorder.record(WORKFLOW_ID, List.of(attempt(120L, null)));

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void SQL_을_안_쓴_턴은_결과가_비어도_표식이_없다() {
        lenient().when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID))
                .thenReturn(List.of(item(0)));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 돌다가_실패한_시도와_실행_전에_걸린_시도는_다른_표식이다() {
        givenRowCount(7);

        recorder.record(WORKFLOW_ID, List.of(
                attempt(80L, "syntax error"),
                attempt(null, "blocked by access rule"),
                attempt(120L, null)));

        assertThat(writtenSignals()).isEqualTo("retry:1,blocked");
    }

    @Test
    void 실패가_거듭되면_횟수가_표식에_남는다() {
        givenRowCount(3);

        recorder.record(WORKFLOW_ID, List.of(
                attempt(80L, "boom"), attempt(90L, "boom"), attempt(100L, null)));

        assertThat(writtenSignals()).isEqualTo("retry:2");
    }

    @Test
    void 에러로_단락된_턴은_그_사유가_기록된_말_그대로_실린다() {
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"RESPONDENT"}],
                 "nodeSkips":{"RESPONDENT":"error_answer"}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("error_answer");
    }

    @Test
    void 정상_분기로_건너뛴_node는_표식이_아니다() {
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"NODATA_RESPONDENT"}],
                 "nodeSkips":{"NODATA_RESPONDENT":"has_data"}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 사유_없이_안_돈_node는_차집합으로_잡힌다() {
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"},{"type":"RESPONDENT"},{"type":"LABEL"}],
                 "nodeSkips":{"LABEL":"no_data"}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        // LABEL 은 사유가 적혀 설명됐고(그 사유가 표식으로 실린다), SCHEMA_LINKING 만 미설명이다. 이 배포가 모르는
        // node(RESPONDENT)는 안 돌았다고 단정하지 않는다.
        assertThat(writtenSignals()).isEqualTo("no_data,not_run:SCHEMA_LINKING");
    }

    @Test
    void 오류로_끝난_turn에서_차례가_오지_않은_node는_안_돎으로_세지_않는다() {
        // SQL agent 의 LLM 연결이 끊겨 turn 이 오류로 끝났다 — LABEL 은 돌 차례가 오지 않았다.
        givenFailedTurn();
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"LABEL"}],"nodeSkips":{}}
                """, nodeAt("sqlAgent", T0, Node.NodeStatus.error));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 차례가_오지_않았다고_적힌_node는_표식이_아니다() {
        givenFailedTurn();
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"LABEL"}],"nodeSkips":{"LABEL":"not_reached"}}
                """, nodeAt("sqlAgent", T0, Node.NodeStatus.error));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 오류로_끝난_turn이어도_돈_단계_앞에서_빠진_node는_안_돎이다() {
        givenFailedTurn();
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"},{"type":"LABEL"},{"type":"ORCHESTRATOR"}],
                 "nodeSkips":{"ORCHESTRATOR":"unavailable"}}
                """, nodeAt("sqlAgent", T0, Node.NodeStatus.error));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("not_run:SCHEMA_LINKING");
    }

    @Test
    void 오류_없이_끝난_turn의_마지막_단계가_사유_없이_안_돌면_안_돎이다() {
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"LABEL"}],"nodeSkips":{}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("not_run:LABEL");
    }

    @Test
    void 루프_node는_도구_이름이_붙어도_돈_것으로_본다() {
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"QUVI_BOT"}],"nodeSkips":{}}
                """, ranNode("quviBot - editContext"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void active_로_남은_node가_있으면_차집합을_내지_않는다() {
        Node stuck = ranNode("sqlAgent");
        stuck.setNodeStatus(Node.NodeStatus.active);
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"RESPONDENT"}],"nodeSkips":{}}
                """, stuck);

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("active:sqlAgent");
    }

    @Test
    void turn_뒤_호출의_node가_도는_중이어도_active_로_세지_않는다() {
        // 라벨 검토는 turn 이 끝난 뒤에도 도는 것이 정상이다 — 도는 중이라고 turn 이 죽은 채 남았다고 읽지 않는다.
        Node review = ranNode("labelReview");
        review.setNodeStatus(Node.NodeStatus.active);
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"}],"nodeSkips":{}}
                """, ranNode("sqlAgent"), review);

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void resume_턴은_되묻기_전_시도에서_돈_node를_이번_시도의_것으로_세지_않는다() {
        // 앞 시도에서 SCHEMA_LINKING·SQL_AGENT 가 돌고 되물은 뒤, 재개한 시도에선 SQL_AGENT 만 돌았다.
        givenResume(T0.plusMinutes(5), """
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"}],"nodeSkips":{}}
                """,
                nodeAt("schemaLinking", T0, Node.NodeStatus.completed),
                nodeAt("sqlAgent", T0, Node.NodeStatus.completed),
                nodeAt("sqlAgent", T0.plusMinutes(5), Node.NodeStatus.completed));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("not_run:SCHEMA_LINKING");
    }

    @Test
    void resume_턴은_앞_시도에_남은_active_row로_차집합을_막지_않는다() {
        givenResume(T0.plusMinutes(5), """
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"}],"nodeSkips":{}}
                """,
                nodeAt("schemaLinking", T0, Node.NodeStatus.active),
                nodeAt("sqlAgent", T0.plusMinutes(5), Node.NodeStatus.completed));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("not_run:SCHEMA_LINKING");
    }

    @Test
    void node_시작_시각이_초_단위로_잘려_남아도_같은_초의_node는_이번_시도의_것이다() {
        // 조립 시각은 앱 시계 그대로, node_start 는 DBMS 가 초 단위로 자른 값으로 남는다.
        LocalDateTime resumedAt = T0.plusMinutes(5).plusNanos(700_000_000);
        givenResume(resumedAt, """
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"}],"nodeSkips":{}}
                """,
                nodeAt("sqlAgent", T0.plusMinutes(5), Node.NodeStatus.completed));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 종단_기록까지_못_온_턴은_차집합을_내지_않는다() {
        // nodeSkips 키 부재 = 자백 목록 자체가 없다. 그대로 세면 안 돈 node 가 전부 미설명이 된다.
        givenPlan("""
                {"_schema":SCHEMA,"assembledNodes":[{"type":"SQL_AGENT"},{"type":"RESPONDENT"}]}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 모르는_판의_조립_기록은_해석하지_않는다() {
        givenPlan("""
                {"_schema":99,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"},{"type":"LABEL"}],
                 "nodeSkips":{"LABEL":"error_answer"}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 판이_없는_조립_기록도_해석하지_않는다() {
        givenPlan("""
                {"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"}],"nodeSkips":{}}
                """, ranNode("sqlAgent"));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isNull();
    }

    @Test
    void 조립_기록이_없어도_active_로_남은_node는_표식이_된다() {
        Node stuck = ranNode("sqlAgent");
        stuck.setNodeStatus(Node.NodeStatus.active);
        when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(List.of(ranNode("schemaLinking"), stuck));

        recorder.record(WORKFLOW_ID, List.of());

        assertThat(writtenSignals()).isEqualTo("active:sqlAgent");
    }

    @Test
    void 모르는_판의_조립_기록이어도_active_로_남은_node는_표식이_된다() {
        Node stuck = ranNode("sqlAgent");
        stuck.setNodeStatus(Node.NodeStatus.active);
        givenPlan("""
                {"_schema":99,"assembledNodes":[{"type":"SCHEMA_LINKING"},{"type":"SQL_AGENT"}],
                 "nodeSkips":{"LABEL":"error_answer"}}
                """, stuck);

        recorder.record(WORKFLOW_ID, List.of());

        // 모르는 판의 자백은 여전히 읽지 않는다 — active 사실만 남는다.
        assertThat(writtenSignals()).isEqualTo("active:sqlAgent");
    }

    @Test
    void 기록이_실패해도_예외가_밖으로_나가지_않는다() {
        when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID))
                .thenThrow(new IllegalStateException("DB down"));

        recorder.record(WORKFLOW_ID, List.of(attempt(120L, null)));
    }

    private void givenFailedTurn() {
        when(workflowRepository.findById(WORKFLOW_ID)).thenReturn(Optional.of(
                Workflow.builder().workflowId(WORKFLOW_ID).workflowStatus(WorkflowStatus.error).build()));
    }

    private void givenRowCount(int rowCount) {
        when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID))
                .thenReturn(List.of(item(rowCount)));
    }

    /** 조립 기록 한 건 + 실제로 돈 node 들. SQL 시도가 없는 턴이라 결과 축은 비활성이다. */
    private void givenPlan(String planJson, Node... ranNodes) {
        when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(List.of(ranNodes));
        givenRecords(Map.of(TurnRecords.field(TurnRecords.Kind.ASSEMBLY, T0), withSchema(planJson)));
    }

    /**
     * 같은 workflowId 아래 조립 기록 두 건 — 앞 시도의 것(T0)과 재개한 시도의 것({@code resumedAt}). 앞 기록은 고르면 표식이
     * 사라지는 본문이고, 저장소가 돌려주는 순서는 재개한 시도가 먼저다 — 고르는 자가 순서면 틀린다.
     */
    private void givenResume(LocalDateTime resumedAt, String resumedPlanJson, Node... ranNodes) {
        when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(List.of(ranNodes));
        Map<String, String> records = new LinkedHashMap<>();
        records.put(TurnRecords.field(TurnRecords.Kind.ASSEMBLY, resumedAt), withSchema(resumedPlanJson));
        records.put(TurnRecords.field(TurnRecords.Kind.ASSEMBLY, T0), withSchema("""
                {"_schema":SCHEMA,"assembledNodes":[],"nodeSkips":{}}
                """));
        givenRecords(records);
    }

    private void givenRecords(Map<String, String> records) {
        when(textStoreService.readByFieldPrefix(TextStoreEntityType.WORKFLOW, WORKFLOW_ID,
                TurnRecords.Kind.ASSEMBLY.prefix())).thenReturn(records);
    }

    @Test
    void 컬럼_폭을_넘는_표식은_앞쪽_것만_남는다() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            many.add(WorkflowSignalRecorder.NOT_RUN_PREFIX + "NODE_" + i);
        }

        String joined = WorkflowSignalRecorder.joined(many);

        assertThat(joined.getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(Workflow.SIGNALS_MAX_BYTES);
        assertThat(joined).startsWith(many.get(0) + ",").doesNotEndWith(",");
        assertThat(joined.split(",")).containsExactlyElementsOf(many.subList(0, joined.split(",").length));
        assertThat(WorkflowSignalRecorder.joined(List.of())).isNull();
    }

    /** fixture 의 {@code SCHEMA} 자리에 쓰는 쪽의 지금 판이 선다 — 판을 올리고 판독을 안 고치면 여기 test 가 깨진다. */
    private static String withSchema(String planJson) {
        return planJson.replace("\"_schema\":SCHEMA", "\"_schema\":" + TurnAssemblyRecord.SCHEMA);
    }

    private static Node ranNode(String nodeName) {
        return nodeAt(nodeName, T0, Node.NodeStatus.completed);
    }

    private static Node nodeAt(String nodeName, LocalDateTime start, Node.NodeStatus status) {
        return Node.builder()
                .nodeId("node-" + nodeName + "-" + start)
                .nodeName(nodeName)
                .nodeStart(start)
                .nodeStatus(status)
                .build();
    }

    private String writtenSignals() {
        ArgumentCaptor<String> written = ArgumentCaptor.forClass(String.class);
        verify(workflowRepository).recordSignals(eq(WORKFLOW_ID), written.capture());
        return written.getValue();
    }

    private static ItemIndexEntry item(int rowCount) {
        return new ItemIndexEntry(0, true, false, null, false, rowCount, null);
    }

    private static SqlAttempt attempt(Long execTimeMs, String errorMessage) {
        return new SqlAttempt("SELECT 1", execTimeMs, null, errorMessage, null);
    }
}
