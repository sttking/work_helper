package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Timestamp;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * DB 원천 — 정의의 읽기 전용 문장을 그 DB Source 에서 실행해, 행을 JSON 줄로 쪽마다 넘긴다. 문장은 다른 무인 읽기(Code Mapping 수집)와
 * 같은 관문을 지난다: statement rule, 읽기 전용 판정, Query Guard. 마지막으로 저장한 System Admin 의 이름으로 나간다.
 */
@Component
@RequiredArgsConstructor
public class DbSourceFetcher {

    private static final int PAGE_ROWS = 1000;

    private final PhysicalSqlGateway gateway;
    private final SqlExecutor sqlExecutor;
    private final DesignatedOperator designatedOperator;
    private final ObjectMapper json;

    // Query Guard 를 끈 배포에는 bean 이 없다 — null 이면 판정하지 않는다.
    private QueryGuardGateService queryGuardGate;

    @Autowired(required = false)
    void setQueryGuardGate(QueryGuardGateService queryGuardGate) {
        this.queryGuardGate = queryGuardGate;
    }

    @Value("${quvi.pipeline.db-source-max-rows:5000000}")
    private int maxRows;

    /** @return 받은 쪽 수 */
    public int fetch(DbSource source, String statement, RunVariables vars, String operatorUserId, long runId,
                     HttpSourceFetcher.PageSink sink) {
        String rejection = designatedOperator.rejectionFor(operatorUserId);
        if (rejection != null) {
            throw new PipelineRunFailure("DB 원천을 읽을 수 없습니다: " + rejection);
        }
        List<Object> params = new ArrayList<>();
        ExecutableSql sql;
        try {
            String bound = source.requiresInlineLiterals()
                    ? vars.inline(statement, Dialect.of(source.resolveDialect()))
                    : vars.bind(statement, params);
            gateway.requireStatementRule(bound, source);
            sql = gateway.unshaped(bound, source,
                    "Pipeline 의 DB 원천 — 행은 사람에게 가지 않고 System Admin 이 승인한 대상 테이블로만 간다(DP-I1).",
                    operatorUserId);
        } catch (IllegalArgumentException e) {
            throw new PipelineRunFailure("DB 원천의 문장을 실행할 수 없습니다: " + e.getMessage(), e);
        }
        String workflowId = "pipeline-run-" + runId;
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate, sql, source,
                operatorUserId, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            throw new PipelineRunFailure("Query Guard 가 DB 원천의 문장을 막았습니다: "
                    + admission.decision().getErrorMessageText());
        }
        Pages pages = new Pages(sink);
        boolean cut = admission.run(clearance -> sqlExecutor.streamBounded(sql, source,
                new SqlExecutor.BoundedRead(params, maxRows, 0, PAGE_ROWS), workflowId, operatorUserId, pages,
                clearance));
        // 일부만 받아 통째 재적재하면 테이블이 준다 — 상한에 닿으면 싣지 않는다.
        if (cut) {
            throw new PipelineRunFailure("DB 원천의 결과가 " + maxRows + "행을 넘어 싣지 않습니다.");
        }
        pages.flush();
        return pages.page;
    }

    private final class Pages implements SqlExecutor.RowBatchHandler {
        private final HttpSourceFetcher.PageSink sink;
        private List<ColumnHeader> header;
        private final StringBuilder buf = new StringBuilder();
        private int rows;
        int page;

        Pages(HttpSourceFetcher.PageSink sink) {
            this.sink = sink;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            header = columns;
            sink.resultColumns(columns);
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] row : batch) {
                ObjectNode node = json.createObjectNode();
                for (int i = 0; i < header.size() && i < row.length; i++) {
                    put(node, header.get(i).name().toLowerCase(Locale.ROOT), row[i]);
                }
                buf.append(node).append('\n');
                if (++rows >= PAGE_ROWS) flush();
            }
        }

        void flush() {
            if (rows == 0 && page > 0) return;
            sink.page(++page, buf.toString());
            buf.setLength(0);
            rows = 0;
        }
    }

    private static void put(ObjectNode node, String name, Object v) {
        if (v == null) node.putNull(name);
        else if (v instanceof BigDecimal d) node.put(name, d);
        else if (v instanceof Long l) node.put(name, l);
        else if (v instanceof Integer i) node.put(name, i);
        else if (v instanceof Double d) node.put(name, d);
        else if (v instanceof Boolean b) node.put(name, b);
        else if (v instanceof Timestamp t) node.put(name, t.toLocalDateTime().toString());
        else if (v instanceof Temporal t) node.put(name, t.toString());
        // 드라이버가 큰 글을 LOB 핸들로 준다 — String.valueOf 는 객체 이름(oracle.sql.CLOB@1a2b)을 적어 원천의 값이 아니게 된다.
        // 핸들은 연결이 열린 동안만 읽히므로 batch 를 받는 여기서 읽는다.
        else if (v instanceof Clob c) node.put(name, text(name, c));
        else if (v instanceof SQLXML x) node.put(name, text(name, x));
        // 이진 값은 글의 꼴이 없다 — 객체 이름을 글로 담으면 실행마다 다른 값이 실리고 격리도 되지 않는다.
        else if (v instanceof byte[] || v instanceof Blob) {
            throw new PipelineRunFailure("DB 원천의 결과 칸 " + name
                    + " 의 값은 이진이라 글로 담을 수 없습니다 — 문장에서 빼거나 글로 바꿔 고르십시오.");
        }
        else node.put(name, String.valueOf(v));
    }

    private static String text(String name, Clob clob) {
        StringBuilder out = new StringBuilder();
        try (Reader reader = clob.getCharacterStream()) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                out.append(buffer, 0, read);
            }
        } catch (SQLException | IOException e) {
            // 드라이버 장애다 — 원문은 실패 사유가 아니라 오류 ID 를 단 ERROR 줄로 간다.
            throw new IllegalStateException("DB 원천의 결과 칸 " + name + " 의 글을 읽지 못했습니다", e);
        }
        return out.toString();
    }

    private static String text(String name, SQLXML xml) {
        try {
            return xml.getString();
        } catch (SQLException e) {
            throw new IllegalStateException("DB 원천의 결과 칸 " + name + " 의 글을 읽지 못했습니다", e);
        }
    }
}
