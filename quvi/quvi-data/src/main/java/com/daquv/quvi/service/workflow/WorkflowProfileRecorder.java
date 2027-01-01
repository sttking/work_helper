package com.daquv.quvi.service.workflow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.StageTiming;
import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.trace.TraceReading;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Workflow 1건의 구간별 소요시간을 종단 시점에 한 번 굳혀 text_store 에 적는다 —
 * 운영자 발화 상세 화면의 병목 진단용이며 <b>API 응답으로는 나가지 않는다</b>.
 *
 * <p>스키마 없이 text_store 두 필드로만 산다. 이 실험을 접으려면 이 클래스와 호출부 한 줄,
 * 그리고 화면 블록만 지우면 된다. <b>남는 행은 저절로 사라지지 않는다</b> —
 * {@code WorkflowPurgeScheduler} 는 봇 Workflow 만 지우므로 NL2SQL Workflow 의 text_store
 * 행은 만료 정리 대상이 아니다(접을 때 남은 행은 별도로 지워야 한다).
 *
 * <p><b>실패는 절대 턴을 막지 않는다</b> — 모든 메서드가 예외를 삼킨다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowProfileRecorder {

    public static final String PROFILE_FIELD = "profile";
    public static final String SQL_ATTEMPTS_FIELD = "sqlAttempts";

    private final WorkflowRepository workflowRepository;
    private final NodeRepository nodeRepository;
    private final TextStoreService textStoreService;
    private final MaskedValueRegistry maskedValueRegistry;
    private final Nl2sqlResultStorageService resultStorage;

    /**
     * <b>호출 순서</b>: 그 turn 의 Masking 기록을 회수({@link MaskedValueRegistry#clear})하기 <b>앞</b>이어야 한다 —
     * 뒤면 시도 기록이 가려지지 않은 채 남는다. 결과 확정 <b>뒤</b>이기도 해야 한다 — 시도마다 받은 표의 항목 번호를 그때 읽는다.
     */
    public void record(String workflowId, List<SqlAttempt> sqlAttempts, List<StageTiming> stages) {
        try {
            List<Node> nodes = nodeRepository.findByWorkflowIdWithGenerations(workflowId);
            Workflow workflow = workflowRepository.findByWorkflowId(workflowId).orElse(null);

            textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, PROFILE_FIELD,
                    JsonMappers.DEFAULT.writeValueAsString(
                            buildProfile(workflow, nodes, sqlAttempts, stages)));

            if (sqlAttempts != null && !sqlAttempts.isEmpty()) {
                // endedAt(LocalDateTime) 때문에 날짜 모듈이 든 mapper 여야 한다 — DEFAULT 면 시도 기록이 통째로 안 남는다.
                textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, SQL_ATTEMPTS_FIELD,
                        JsonMappers.DATE_AS_STRING.writeValueAsString(redacted(workflowId, sqlAttempts)));
            }
        } catch (Exception e) {
            log.warn("프로파일 기록 실패 (무시) - workflowId={}, msg={}", workflowId, e.toString());
        }
    }

    // 원본으로 되읽는 곳이 없는 기록이라 at-rest 암호화가 아니라 가려서 적는다 — DB 오류 문구가 값을 그대로 되울리는 일이 있다.
    // 받은 표의 항목 번호는 가리기 전 SQL 로 맞춰 같이 적는다 — 치환본은 결과 항목의 SQL(원본)과 맞지 않아 읽는 쪽이 못 맞춘다.
    private List<?> redacted(String workflowId, List<SqlAttempt> sqlAttempts) {
        List<Integer> received = receivedItems(workflowId, sqlAttempts);
        List<Object> out = new ArrayList<>(sqlAttempts.size());
        for (int i = 0; i < sqlAttempts.size(); i++) {
            SqlAttempt a = sqlAttempts.get(i);
            SqlAttempt masked = new SqlAttempt(maskedValueRegistry.redact(workflowId, a.sql()), a.execTimeMs(),
                    a.rowCount(), maskedValueRegistry.redact(workflowId, a.errorMessage()), a.endedAt());
            out.add(received == null ? masked : RecordedAttempt.of(masked, received.get(i)));
        }
        return out;
    }

    // 못 읽으면 null — 번호 없이 적고, 읽는 쪽이 SQL 원문 맞춤으로 물러선다(가리지 않은 turn 은 그대로 선다).
    private List<Integer> receivedItems(String workflowId, List<SqlAttempt> sqlAttempts) {
        try {
            List<TraceReading.Item> items = resultStorage.readItemIndex(workflowId).stream()
                    .map(e -> new TraceReading.Item(e.i(), e.ok(), resultStorage.readCanonicalSql(workflowId, e.i())))
                    .toList();
            return TraceReading.receivedItems(sqlAttempts, items);
        } catch (Exception e) {
            log.warn("시도 기록의 항목 번호 판독 실패 (번호 없이 기록) - workflowId={}, msg={}", workflowId, e.toString());
            return null;
        }
    }

    /** 시도 기록 한 줄 — {@code receivedItem} 키가 있으면(값이 null 이어도) 번호가 쓰는 시점에 정해진 기록이다. */
    record RecordedAttempt(String sql, Long execTimeMs, Integer rowCount, String errorMessage, LocalDateTime endedAt,
                           Integer receivedItem) {

        static RecordedAttempt of(SqlAttempt a, Integer receivedItem) {
            return new RecordedAttempt(a.sql(), a.execTimeMs(), a.rowCount(), a.errorMessage(), a.endedAt(),
                    receivedItem);
        }
    }

    private Map<String, Object> buildProfile(Workflow workflow, List<Node> nodes,
            List<SqlAttempt> sqlAttempts, List<StageTiming> stages) {

        long llmCalls = 0;
        long llmTotalMs = 0;
        long nodesTotalMs = 0;
        // 같은 node 가 반복 실행되면(sqlAgent 등) 이름으로 합산한다 — 반복 횟수 자체가 판독 대상이다.
        Map<String, long[]> byNodeName = new LinkedHashMap<>();
        List<long[]> nodeSpans = new ArrayList<>();
        List<long[]> waitSpans = new ArrayList<>();

        for (Node node : nodes) {
            if (AfterTurnNodes.is(node.getNodeName())) {
                continue;
            }
            Long nodeMs = durationMs(node.getNodeStart(), node.getNodeEnd());
            if (nodeMs != null) {
                nodesTotalMs += nodeMs;
                nodeSpans.add(span(node.getNodeStart(), node.getNodeEnd()));
                long[] acc = byNodeName.computeIfAbsent(
                        node.getNodeName() != null ? node.getNodeName() : "(unnamed)",
                        k -> new long[2]);
                acc[0]++;
                acc[1] += nodeMs;
            }
            for (Generation gen : node.getGenerations()) {
                Long genMs = durationMs(gen.getGenerationStart(), gen.getGenerationEnd());
                if (genMs != null) {
                    llmCalls++;
                    llmTotalMs += genMs;
                    waitSpans.add(span(gen.getGenerationStart(), gen.getGenerationEnd()));
                }
            }
        }

        long sqlCalls = 0;
        long sqlTotalMs = 0;
        long unplacedSqlMs = 0;
        if (sqlAttempts != null) {
            for (SqlAttempt attempt : sqlAttempts) {
                if (attempt.execTimeMs() != null) {
                    sqlCalls++;
                    sqlTotalMs += attempt.execTimeMs();
                    if (attempt.endedAt() != null) {
                        long end = epochMs(attempt.endedAt());
                        waitSpans.add(new long[] {end - attempt.execTimeMs(), end});
                    } else {
                        unplacedSqlMs += attempt.execTimeMs();
                    }
                }
            }
        }

        Map<String, Object> profile = new LinkedHashMap<>();
        // 실제 경과 시간. 되물음으로 대기한 턴엔 사용자 응답 대기가 통째로 들어간다.
        profile.put("wall_clock_ms",
                workflow != null ? workflow.elapsedMs() : null);
        // node duration 의 합. 후처리 node 가 병렬로 돌기 때문에 wall_clock 을 넘을 수 있다.
        // 그래서 "전체 중 몇 %" 같은 비율 파생은 만들지 않는다 — 배분이 성립하지 않는데 숫자를
        // 내면 판독자가 없는 병목을 쫓는다.
        profile.put("nodes_total_ms", nodesTotalMs);
        profile.put("llm", bucket(llmCalls, llmTotalMs));
        profile.put("sql_exec", bucket(sqlCalls, sqlTotalMs));
        // quvi 안에서 쓴 시간 — 프롬프트 조립·retrieval·결과 후처리. LLM 도 DB 도 아닌 병목은 여기서만 보인다.
        // node 가 돈 시간 중 LLM 도 SQL 도 기다리지 않은 벽시계 시간이다. node 시간을 그냥 더하면 안 된다 —
        // node 는 다른 node 안에서 열리기도 하고(회차 node 안에서 도구가 여는 node) 병렬로도 돌아, 겹친 시간이
        // 두 번 세여 앱 내부가 전체 경과를 넘는다. 그래서 node 구간과 대기 구간을 각각 합집합으로 접어 뺀다.
        // 끝난 시각이 없는 SQL 시도(도입 전 기록)는 시간축에 놓을 수 없어 길이만 빼고, 0 에서 자른다.
        profile.put("app_ms", Math.max(0, length(nodeSpans) - overlap(nodeSpans, waitSpans) - unplacedSqlMs));
        // 이 표식이 없는 기록의 app_ms 는 node 시간을 그냥 더하던 때의 값이라 경과 시간을 넘기도 한다 — 화면은 그 값을 내지 않는다.
        profile.put("app_ms_counted_once", true);
        // app_ms 를 구간별로 쪼갠 계측값. 계측이 붙은 구간만 실려서 합은 app_ms 보다 작다 —
        // 남는 차이가 곧 "아직 안 재는 구간"이고, 그게 크면 계측을 더 붙일 자리다.
        if (stages != null && !stages.isEmpty()) {
            List<Map<String, Object>> stageBuckets = new ArrayList<>();
            for (StageTiming stage : stages) {
                Map<String, Object> named = new LinkedHashMap<>();
                named.put("name", stage.name());
                named.putAll(bucket(stage.calls(), stage.totalMs()));
                stageBuckets.add(named);
            }
            profile.put("app_breakdown", stageBuckets);
        }

        List<Map<String, Object>> nodeBuckets = new ArrayList<>();
        for (Map.Entry<String, long[]> e : byNodeName.entrySet()) {
            Map<String, Object> named = new LinkedHashMap<>();
            named.put("name", e.getKey());
            named.putAll(bucket(e.getValue()[0], e.getValue()[1]));
            nodeBuckets.add(named);
        }
        nodeBuckets.sort((a, b) -> Long.compare(
                ((Number) b.get("total_time_ms")).longValue(),
                ((Number) a.get("total_time_ms")).longValue()));
        profile.put("nodes", nodeBuckets);
        return profile;
    }

    private static Map<String, Object> bucket(long calls, long totalMs) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("calls", calls);
        b.put("total_time_ms", totalMs);
        b.put("avg_time_ms", calls > 0 ? totalMs / calls : 0L);
        return b;
    }

    // 같은 JVM 시계의 시각끼리 빼기만 하므로 어느 offset 으로 재든 같다.
    private static long epochMs(LocalDateTime t) {
        return t.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static long[] span(LocalDateTime start, LocalDateTime end) {
        return new long[] {epochMs(start), epochMs(end)};
    }

    private static List<long[]> union(List<long[]> spans) {
        List<long[]> sorted = new ArrayList<>(spans);
        sorted.sort(Comparator.comparingLong(s -> s[0]));
        List<long[]> merged = new ArrayList<>();
        for (long[] s : sorted) {
            long[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && s[0] <= last[1]) {
                last[1] = Math.max(last[1], s[1]);
            } else {
                merged.add(new long[] {s[0], s[1]});
            }
        }
        return merged;
    }

    private static long length(List<long[]> spans) {
        long total = 0;
        for (long[] s : union(spans)) {
            total += s[1] - s[0];
        }
        return total;
    }

    private static long overlap(List<long[]> a, List<long[]> b) {
        List<long[]> ua = union(a);
        List<long[]> ub = union(b);
        long total = 0;
        int i = 0;
        int j = 0;
        while (i < ua.size() && j < ub.size()) {
            long from = Math.max(ua.get(i)[0], ub.get(j)[0]);
            long to = Math.min(ua.get(i)[1], ub.get(j)[1]);
            if (to > from) {
                total += to - from;
            }
            if (ua.get(i)[1] < ub.get(j)[1]) {
                i++;
            } else {
                j++;
            }
        }
        return total;
    }

    private static Long durationMs(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            return null;
        }
        long ms = Duration.between(start, end).toMillis();
        return ms >= 0 ? ms : null;
    }
}
