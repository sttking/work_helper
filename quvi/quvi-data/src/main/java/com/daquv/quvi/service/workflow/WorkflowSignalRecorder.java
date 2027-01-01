package com.daquv.quvi.service.workflow;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.nl2sql.NodeSkipReason;
import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 턴이 끝난 자리에서 <b>"이 답은 사람이 다시 봐야 한다"</b> 는 표식을 굳힌다 — 운영자가
 * 신고가 들어오기 전에 목록에서 열어볼 것을 고르는 근거다.
 *
 * <p><b>실패 판정을 {@code workflow_status} 하나에 의존하지 않는다.</b> 상태값이 말하는 것은
 * 터지지 않았다는 사실뿐이라 두 방향으로 샌다 — 성공으로 끝났는데 틀린 답이 있고, error 로
 * 끝났어도 "Agent이 아는 지점에서 단락됐나 / 그냥 터졌나" 가 갈리지 않는다. 그래서 실행
 * 기록에서 따로 읽는다.
 *
 * <p><b>새 상태 어휘를 만들지 않는다.</b> 표식 문자열은 이미 고정된 어휘를 그대로 쓴다 —
 * 건너뛴 사유는 {@link NodeSkipReason} 의 wire 값, 안 돈 node 는 {@link NodeType} 의 이름,
 * 남아 있는 node 상태는 {@code node_status} 값 그대로다. 표현이 갈리면 집계가 깨진다는 것이
 * 애초에 그 어휘들을 소집합으로 묶어 둔 이유다.
 *
 * <p>읽는 근거는 셋이다 — 결과 행수와 SQL 시도 목록, 그리고 조립 기록({@link TurnAssemblyRecord})의 자백({@code nodeSkips})과
 * <b>차집합</b>(조립됐는데 실제 node row 가 없는 것). 자백은 새 skip 경로에서 빠질 수 있어
 * 완전성의 정본이 차집합이고, 그 차집합은 {@code active} 잔류가 있으면 "안 돎" 과 "도중에 죽음"
 * 이 섞여 성립하지 않는다.
 *
 * <p>계약: 표식 문자열은 굳어서 남으므로 <b>이름을 바꾸지 않는다</b> — 바꾸면 옛 행의 표식이
 * 화면에서 사라진다. 표식이 하나도 없으면 값을 null 로 둔다(빈 문자열이 아니다) — 목록의
 * "표식 있는 것만" 필터가 값이 있는지만으로 성립한다.
 *
 * <p>turn 행의 한 컬럼({@code signals})에 쉼표로 이어 산다. {@link WorkflowProfileRecorder} 와 같은 이유로
 * <b>실패는 턴을 막지 않는다</b>.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowSignalRecorder {

    /** 실패하고 다시 쓴 문장이 있었다. 뒤에 붙는 수가 실패 횟수다. */
    public static final String RETRY_PREFIX = "retry:";
    /** 실행 왕복 전에 걸린 문장이 있었다 (compile·게이트 차단·소스 분기 거부). */
    public static final String BLOCKED = "blocked";
    /** 조립됐는데 <b>사유 없이</b> 안 돈 node. 뒤에 그 node 의 이름이 붙는다. */
    public static final String NOT_RUN_PREFIX = "not_run:";
    /** 턴이 끝났는데 아직 도는 것으로 남은 node — {@code node_status} 값 그대로. */
    public static final String ACTIVE_PREFIX = "active:";
    /**
     * 사용자가 이 턴의 SQL 을 고쳐서 저장했다. <b>여기서 굳히지 않는다</b> — 그 일은 턴이 끝나고
     * 한참 뒤에 일어나므로 읽는 쪽이 {@code SignalEvent} 에서 그때그때 짚는다.
     */
    public static final String EDITED = "edited";

    private static final String ASSEMBLED_NODES = "assembledNodes";
    private static final String NODE_SKIPS = "nodeSkips";

    /**
     * 건너뛴 사유 중 <b>다시 볼 이유가 되는 것</b>만. 나머지(resume·orchestrated 등)는 정상
     * 분기라 표식으로 올리면 모든 턴에 배지가 붙어 목록이 다시 훑을 수 없게 된다.
     *
     * <p>{@code error_answer} 는 error 로 끝난 턴 안에서 갈래를 가른다 — Agent이 에러를
     * 잡아 후속 node 를 접은 것과, 실행이 그냥 터진 것은 운영자가 할 조치가 다르다.
     */
    private static final Set<String> REVIEW_WORTHY_SKIPS = Set.of(
            NodeSkipReason.ERROR_ANSWER.wire(), NodeSkipReason.NO_DATA.wire());

    // 실행기가 조립하는 node 의 실행 순서 — enum 순서도 조립 기록의 순서도 이것이 아니다(ORCHESTRATOR 가 맨 앞에 돈다).
    private static final List<NodeType> STAGES = List.of(
            NodeType.ORCHESTRATOR, NodeType.SCHEMA_LINKING, NodeType.SQL_AGENT, NodeType.LABEL);

    private final Nl2sqlResultStorageService nl2sqlResultStorageService;
    private final WorkflowRepository workflowRepository;
    private final WorkflowTraceReader workflowTraceReader;
    private final TurnAssemblyRecord turnAssemblyRecord;

    public void record(String workflowId, List<SqlAttempt> sqlAttempts) {
        try {
            workflowRepository.recordSignals(workflowId, joined(build(workflowId, sqlAttempts)));
        } catch (Exception e) {
            log.warn("표식 기록 실패 (무시) - workflowId={}, msg={}", workflowId, e.toString());
        }
    }

    /**
     * 컬럼 폭에 드는 앞쪽 표식만 잇는다 — 표식 수는 node 종류 수에 묶여 폭을 넘지 않지만, 넘으면 쓰기가 통째로 실패해 표식이 다
     * 사라지는 대신 뒤의 것만 빠진다. 없으면 null.
     */
    public static String joined(Collection<String> signals) {
        String out = null;
        for (String signal : signals) {
            String next = out == null ? signal : out + "," + signal;
            if (Utf8Text.exceedsBytes(next, Workflow.SIGNALS_MAX_BYTES)) {
                break;
            }
            out = next;
        }
        return out;
    }

    private Set<String> build(String workflowId, List<SqlAttempt> sqlAttempts) {
        // 같은 사실이 두 근거에서 나온다 — 0행은 결과 메타에도, 조립 기록의 no_data 자백에도 있다.
        Set<String> signals = new LinkedHashSet<>();
        appendResultSignals(signals, workflowId, sqlAttempts);
        appendAssemblySignals(signals, workflowId);
        return signals;
    }

    // ── 결과와 SQL 시도에서 읽는 것 ──

    private void appendResultSignals(Set<String> signals, String workflowId,
            List<SqlAttempt> sqlAttempts) {
        int failed = 0;
        int blocked = 0;
        boolean executed = false;
        if (sqlAttempts != null) {
            for (SqlAttempt attempt : sqlAttempts) {
                // 시간이 없는 시도는 실행 왕복 자체가 없었던 것이다 — 실패와 같은 칸에 세면
                // "모델이 헤맸다" 와 "규칙이 막았다" 가 한 표식으로 뭉개진다.
                if (attempt.execTimeMs() == null) {
                    blocked++;
                } else {
                    executed = true;
                    if (attempt.errorMessage() != null && !attempt.errorMessage().isBlank()) {
                        failed++;
                    }
                }
            }
        }

        // SQL 이 아예 안 돈 턴(인사·되묻기)의 0행은 빈 결과가 아니라 결과가 없는 것이다.
        if (executed && isEmptyResult(workflowId)) {
            signals.add(NodeSkipReason.NO_DATA.wire());
        }
        if (failed > 0) {
            signals.add(RETRY_PREFIX + failed);
        }
        if (blocked > 0) {
            signals.add(BLOCKED);
        }
    }

    /** 성공한 데이터 SQL 이 있고 그중 행이 나온 것이 없다. */
    private boolean isEmptyResult(String workflowId) {
        List<Nl2sqlResultStorageService.ItemIndexEntry> data = nl2sqlResultStorageService.readItemIndex(workflowId)
                .stream().filter(Nl2sqlResultStorageService.ItemIndexEntry::successfulDataSql).toList();
        return !data.isEmpty() && data.stream().noneMatch(e -> e.rowCount() != null && e.rowCount() > 0);
    }

    // ── 조립 기록에서 읽는 것 ──

    private void appendAssemblySignals(Set<String> signals, String workflowId) {
        List<Node> nodes = workflowTraceReader.nodesOf(workflowId);
        TurnAssemblyRecord.Assembly assembly = turnAssemblyRecord.latest(workflowId).orElse(null);
        JsonNode payload = assembly == null || !assembly.known() ? null : assembly.body();

        JsonNode skips = payload == null ? MissingNode.getInstance() : payload.path(NODE_SKIPS);
        Set<String> explained = appendSkipSignals(signals, skips);
        // resume 턴은 되묻기 전 시도의 node row 도 같은 workflowId 아래 남는다 — 그것까지 세면
        // 앞 시도에서만 돈 node 가 이번 시도에서 "돎" 으로 읽혀 차집합이 비어 버린다.
        List<Node> attemptNodes = assembly == null ? nodes : nodesFrom(nodes, assembly.recordedAt());

        // 턴이 끝났는데 남아 있는 node. 이게 있으면 아래 차집합은 "안 돎" 과 "도중에 죽음" 이
        // 섞여 판정이 성립하지 않으므로, 이 사실만 남기고 차집합은 내지 않는다. 조립 기록을 읽기 전에 본다 —
        // 그 기록은 실패해도 턴을 막지 않으므로 빠지거나 못 읽을 수 있는데, 이 사실은 node row 만으로 선다.
        if (appendActiveSignals(signals, attemptNodes)) {
            return;
        }
        if (payload == null) {
            // 기록 이전 발화, 조립까지 못 온 턴, 기록을 못 읽었거나 모르는 판 — 차집합을 낼 근거가 없다.
            return;
        }
        // 자백 목록 자체가 없으면(종단 기록까지 못 옴) 안 돈 node 가 전부 "설명 없음" 으로 뜬다.
        if (skips.isMissingNode()) {
            return;
        }
        appendNotRunSignals(signals, payload, attemptNodes, explained, turnFailed(workflowId));
    }

    private boolean turnFailed(String workflowId) {
        return workflowRepository.findById(workflowId)
                .map(workflow -> workflow.getWorkflowStatus() == WorkflowStatus.error)
                .orElse(false);
    }

    /** 조립 기록은 시도의 node 들보다 먼저 쓰이므로, 그 시각 이후에 시작한 row 가 그 시도의 것이다. */
    private static List<Node> nodesFrom(List<Node> nodes, LocalDateTime attemptStart) {
        if (attemptStart == null) {
            return nodes;
        }
        // 조립 시각은 앱 시계 그대로 남고 node_start 는 DBMS 가 초 단위로 자를 수 있다 — 같은 초에 시작한 이 시도의 node 가
        // 앞 시도의 것으로 빠지지 않게 초 단위로 맞춘다. 앞 시도의 node 는 되묻기를 사이에 두어 같은 초에 시작하지 않는다.
        LocalDateTime from = attemptStart.truncatedTo(ChronoUnit.SECONDS);
        return nodes.stream()
                .filter(node -> node.getNodeStart() != null && !node.getNodeStart().isBefore(from))
                .toList();
    }

    /** 실패 어휘의 skip 만 표식으로 올리고, <b>사유가 적힌 node 전부</b>를 설명된 것으로 돌려준다. */
    private static Set<String> appendSkipSignals(Set<String> signals, JsonNode skips) {
        Set<String> explained = new LinkedHashSet<>();
        Iterator<Map.Entry<String, JsonNode>> fields = skips.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            explained.add(entry.getKey());
            String reason = entry.getValue().asText("");
            if (REVIEW_WORTHY_SKIPS.contains(reason)) {
                signals.add(reason);
            }
        }
        return explained;
    }

    private static boolean appendActiveSignals(Set<String> signals, List<Node> nodes) {
        boolean found = false;
        for (Node node : nodes) {
            // turn 뒤 호출의 node 는 turn 이 끝난 뒤에도 도는 것이 정상이다.
            if (node.getNodeStatus() == Node.NodeStatus.active && !AfterTurnNodes.is(node.getNodeName())) {
                signals.add(ACTIVE_PREFIX + TraceNodeNames.baseName(node.getNodeName()));
                found = true;
            }
        }
        return found;
    }

    /**
     * 조립됐는데 실제 node row 가 없고 사유도 안 적힌 node. 자백이 빠뜨린 것을 잡는 자리라
     * 자백과 겹치는 것은 빼고 센다.
     */
    private static void appendNotRunSignals(Set<String> signals, JsonNode payload,
            List<Node> nodes, Set<String> explained, boolean turnFailed) {
        // 오류로 끝난 turn 에서 마지막으로 돈 단계 뒤의 node 는 차례가 오지 않았다 — 판정이 없었으니 사유가 없는 것이 맞고,
        // 세면 오류로 끝난 turn 마다 두 번째 문제처럼 표식이 붙는다. 돈 단계 앞에서 빠진 node 는 여전히 자백 누락이다.
        int reachedUpTo = turnFailed ? lastRanStage(nodes) : Integer.MAX_VALUE;
        for (JsonNode assembled : payload.path(ASSEMBLED_NODES)) {
            String type = assembled.path("type").asText(null);
            if (type == null || explained.contains(type)) {
                continue;
            }
            if (!ran(nodes, type) && !afterStage(type, reachedUpTo)) {
                signals.add(NOT_RUN_PREFIX + type);
            }
        }
    }

    /** 돈 node 가운데 가장 늦은 단계의 자리. 하나도 안 돌았으면 -1. */
    private static int lastRanStage(List<Node> nodes) {
        int last = -1;
        for (int i = 0; i < STAGES.size(); i++) {
            if (ran(nodes, STAGES.get(i))) {
                last = i;
            }
        }
        return last;
    }

    private static boolean afterStage(String type, int stage) {
        for (int i = 0; i < STAGES.size(); i++) {
            if (STAGES.get(i).name().equals(type)) {
                return i > stage;
            }
        }
        return false;
    }

    /** 조립 기록의 {@code type}(enum 이름)과 node row 의 {@code node_name} 을 같은 자로 맞춘다. */
    private static boolean ran(List<Node> nodes, String type) {
        NodeType nodeType;
        try {
            nodeType = NodeType.valueOf(type);
        } catch (IllegalArgumentException e) {
            // 이 배포가 모르는 node — 안 돌았다고 단정하지 않는다.
            return true;
        }
        return ran(nodes, nodeType);
    }

    private static boolean ran(List<Node> nodes, NodeType nodeType) {
        return nodes.stream()
                .anyMatch(node -> nodeType.getNodeName().equals(TraceNodeNames.baseName(node.getNodeName())));
    }
}
