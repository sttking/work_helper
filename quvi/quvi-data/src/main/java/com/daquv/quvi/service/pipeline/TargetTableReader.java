package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 대상의 Pipeline Object 를 훑는 읽기 — Stream 의 cursor 칸의 가장 큰 값과 실행마다의 가장 작은·큰 값, 값 조각이 읽는 칸의 값들과
 * Pipeline Object 목록의 행 수. 쓰기 승인의 면제에 들지 않는다: DB 원천처럼 Query Guard 판정을 받고 공유 실행으로 나간다.
 */
@Component
@RequiredArgsConstructor
public class TargetTableReader {

    private final PhysicalSqlGateway gateway;
    private final SqlExecutor sqlExecutor;

    // Query Guard 를 끈 배포에는 bean 이 없다 — null 이면 판정하지 않는다.
    private QueryGuardGateService queryGuardGate;

    @Autowired(required = false)
    void setQueryGuardGate(QueryGuardGateService queryGuardGate) {
        this.queryGuardGate = queryGuardGate;
    }

    /**
     * @param identity 그 실행의 신원(누른 사람이나 Operator)
     * @return 대상이 비었으면 비어 있다
     */
    public Optional<String> largest(DbSource target, TargetDialect dialect, String schema, String table, String column,
                                    String identity, long runId) {
        ExecutableSql sql = gateway.unshaped(PipelineLoader.cursorStatement(dialect, schema, table, column), target,
                "Pipeline 의 cursor — 값은 사람에게 가지 않고 System Admin 이 저장한 정의의 받기에만 들어간다(DP-I1).",
                identity);
        SqlResult result = read(sql, target, identity, "pipeline-run-" + runId, "cursor");
        return result.isEmpty() ? Optional.empty() : PipelineCursorStore.fromTarget(result.rows().get(0)[0]);
    }

    /** 한 실행이 테이블에 실은 행의 가장 작은 cursor 값과 가장 큰 값, 저장하는 모양으로. */
    public record CursorSpan(String lowest, String largest) {
    }

    /**
     * 테이블에 행을 실은 실행마다 그 행의 cursor 값의 범위.
     *
     * @param identity 그 실행의 신원(누른 사람이나 Operator)
     */
    public Map<Long, CursorSpan> cursorSpans(DbSource target, TargetDialect dialect, String schema, String table,
                                             String column, String identity, long runId) {
        ExecutableSql sql = gateway.unshaped(PipelineLoader.cursorSpansStatement(dialect, schema, table, column), target,
                "Pipeline 의 replay·backfill 이 다른 실행과 겹치는지 — 값은 사람에게 가지 않고 거절할지에만 쓴다(DP-C5).",
                identity);
        SqlResult result = read(sql, target, identity, "pipeline-run-" + runId, "다른 실행의 cursor");
        return spansByRun(result.rows());
    }

    static Map<Long, CursorSpan> spansByRun(List<Object[]> rows) {
        Map<Long, CursorSpan> out = new LinkedHashMap<>();
        for (Object[] row : rows) {
            Optional<String> lowest = PipelineCursorStore.fromTarget(row[1]);
            Optional<String> largest = PipelineCursorStore.fromTarget(row[2]);
            if (row[0] == null || lowest.isEmpty() || largest.isEmpty()) continue;
            out.put(((Number) row[0]).longValue(), new CursorSpan(lowest.get(), largest.get()));
        }
        return out;
    }

    /**
     * 값 조각이 읽는 값들 — 읽는 칸들의 서로 다른 조합(집계가 있으면 그 칸들로 묶은 집계)마다 한 줄, 비지 않은 것만, 차례대로. 한 줄은
     * {@link Slicing#valueRefs} 의 순서다.
     *
     * @param textColumns 읽는 Stream 의 글 칸 이름들
     * @param identity 그 실행의 신원(누른 사람이나 Operator)
     */
    public List<List<String>> values(DbSource target, TargetDialect dialect, String schema, ValuesFrom from,
                                     Set<String> textColumns, String identity, long runId) {
        ExecutableSql sql = gateway.unshaped(
                PipelineLoader.valuesStatement(dialect, schema, from.stream(), from, textColumns), target,
                "Pipeline 의 값 조각 — 값은 사람에게 가지 않고 System Admin 이 저장한 정의의 받기에만 들어간다(DP-I1).",
                identity);
        SqlResult result = read(sql, target, identity, "pipeline-run-" + runId, "값 목록");
        List<List<String>> out = new ArrayList<>();
        for (Object[] row : result.rows()) {
            List<String> values = new ArrayList<>();
            for (Object cell : row) values.add(PipelineCursorStore.fromTarget(cell).orElse(""));
            out.add(values);
        }
        return out;
    }

    /**
     * 다른 Stream 의 테이블에 있는 대로의 행 — 칸 이름을 field 로 한 레코드다. 수는 수로, 참·거짓은 참·거짓으로, 날짜·시각과 글은 글로 읽는다.
     *
     * @param columns 읽는 칸 이름들(그대로 싣는 칸)
     * @param identity 그 실행의 신원(누른 사람이나 Operator)
     */
    public List<ObjectNode> rows(DbSource target, TargetDialect dialect, String schema, String table,
                                 List<String> columns, String identity, long runId) {
        ExecutableSql sql = gateway.unshaped(PipelineLoader.rowsStatement(dialect, schema, table, columns), target,
                "Pipeline 의 레코드 간 변환 — 행은 사람에게 가지 않고 System Admin 이 저장한 정의의 변환에만 들어간다(DP-I1).",
                identity);
        SqlResult result = read(sql, target, identity, "pipeline-run-" + runId, "다른 Stream 의 테이블");
        return nodes(columns, result.rows());
    }

    /** 읽은 행을 칸 이름이 field 인 레코드로 — 수는 수로, 참·거짓은 참·거짓으로, 날짜·시각과 글은 글로. */
    static List<ObjectNode> nodes(List<String> columns, List<Object[]> rows) {
        List<ObjectNode> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            for (int i = 0; i < columns.size(); i++) {
                Object v = row[i];
                if (v == null) {
                    node.putNull(columns.get(i));
                } else if (v instanceof BigDecimal d) {
                    node.set(columns.get(i), DecimalNode.valueOf(d.scale() < 0 ? d.setScale(0) : d));
                } else if (v instanceof Number n) {
                    node.set(columns.get(i), DecimalNode.valueOf(new BigDecimal(n.toString())));
                } else if (v instanceof Boolean b) {
                    node.put(columns.get(i), b);
                } else {
                    node.put(columns.get(i), PipelineCursorStore.fromTarget(v).orElse(null));
                }
            }
            out.add(node);
        }
        return out;
    }

    /** @param identity Pipeline Object 목록을 연 System Admin */
    public Long rows(DbSource target, TargetDialect dialect, String schema, String table, String identity) {
        ExecutableSql sql = gateway.unshaped("SELECT COUNT(*) FROM " + dialect.qualified(schema, table), target,
                "Pipeline Object 의 행 수 — 수만 Pipelines 화면에 보인다(DP-I4).", identity);
        SqlResult result = read(sql, target, identity, "pipeline-objects", "행 수");
        if (result.isEmpty() || result.rows().get(0)[0] == null) return null;
        return ((Number) result.rows().get(0)[0]).longValue();
    }

    private SqlResult read(ExecutableSql sql, DbSource target, String identity, String workflowId, String what) {
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate, sql, target,
                identity, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            throw new PipelineRunFailure("Query Guard 가 " + what + " 을(를) 읽는 문장을 막았습니다: "
                    + admission.decision().getErrorMessageText());
        }
        return admission.run(clearance -> sqlExecutor.execute(sql, target, workflowId, identity, clearance));
    }
}
