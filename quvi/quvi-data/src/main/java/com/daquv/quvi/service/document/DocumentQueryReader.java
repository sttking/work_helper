package com.daquv.quvi.service.document;

import java.io.IOException;
import java.io.Reader;
import java.sql.Clob;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.document.DocumentQuerySql.Wrap;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document Query 를 고객 DB 에서 담당자 권한으로 실행하는 유일한 자리 — 열거·본문·계약 판정 읽기가 모두
 * 여기서 나간다.
 *
 * <p>계약 — 여기서 나는 모든 실패는 {@link IOException} 이며 <b>문서 소멸이 아니다</b>. 담당자 무효·권한
 * 거부·문장 오류·일시 장애를 벤더 중립으로 가를 방법이 없어, 무엇이 사라졌는지는 끝까지 센 열거만 판정한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentQueryReader {

    public static final String FIELD_SQL = "sql";

    private final DocumentQueryRepository queryRepository;
    private final DocumentVersions versions;
    private final TextStoreService textStoreService;
    private final UniverseService universeService;
    private final SqlExecutor sqlExecutor;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final DesignatedOperator designatedOperator;

    // Query Guard 를 끈 배포에는 bean 이 없어 생성자 밖에서 받는다. null 이면 판정하지 않는다.
    private QueryGuardGateService queryGuardGate;

    @Autowired(required = false)
    void setQueryGuardGate(QueryGuardGateService queryGuardGate) {
        this.queryGuardGate = queryGuardGate;
    }

    /** 실행할 준비가 된 문장 — 본문과 연결까지 풀린 것. */
    public record Located(DocumentQuery query, String sql, DbSource connection) {}

    /** 열거된 문서 하나. {@code maxUpdatedAt} 은 출력에 갱신시각이 없으면 null. */
    public record Listed(List<Object> key, long rows, Object maxUpdatedAt) {}

    /** @param truncated 상한에서 끊겼다 — 이 목록을 전부로 쓰면 안 된다 */
    public record Enumeration(List<Listed> documents, boolean truncated, int nullKeyRows) {}

    public record Rows(List<String> columns, List<Object[]> rows, boolean truncated) {}

    /** 관측은 active main 의 문장을 따른다 — 그 version 에 이 ref 의 문장이 없으면 거둬진 것이다. */
    public Located locateOnMain(Long universeId, Long queryRef) throws IOException {
        Long main = versions.activeMain(universeId)
                .orElseThrow(() -> new DocumentReadFailure(DocumentReadFailure.Kind.WITHDRAWN,
                        "이 Universe 에는 active main 이 없습니다."));
        DocumentQuery query = queryRepository.findByVersionIdAndRef(main, queryRef)
                .orElseThrow(() -> new DocumentReadFailure(DocumentReadFailure.Kind.WITHDRAWN,
                        "이 Document 를 낸 Document Query 가 active main 에 없습니다."));
        return locate(query);
    }

    public Located locate(DocumentQuery query) throws IOException {
        String sql = textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY,
                String.valueOf(query.getId()), FIELD_SQL);
        if (sql == null || sql.isBlank()) {
            throw new DocumentReadFailure(DocumentReadFailure.Kind.STATEMENT,
                    "Document Query '" + query.getName() + "' 의 본문이 비어 있습니다.");
        }
        DbSource connection = universeService.dbConnectionForBinding(query.getUniverseSourceId())
                .orElseThrow(() -> new DocumentReadFailure(DocumentReadFailure.Kind.STATEMENT,
                        "Document Query '" + query.getName() + "' 의 소스가 이 Universe 에서 풀리지 않습니다 (binding="
                                + query.getUniverseSourceId() + ")."));
        return new Located(query, sql, connection);
    }

    /** 결과 컬럼 이름과 앞의 몇 행 — 계약 판정용. */
    public Rows sample(DbSource connection, String sql, String operatorUserId, int maxRows)
            throws IOException {
        return run(connection, sql, operatorUserId, DocumentQuerySql.columns(), maxRows);
    }

    public Enumeration enumerate(DbSource connection, String sql, String operatorUserId,
                                 List<String> keyColumns, boolean hasUpdatedAt, int maxDocs)
            throws IOException {
        Rows result = run(connection, sql, operatorUserId,
                DocumentQuerySql.enumerate(keyColumns, hasUpdatedAt), maxDocs);
        int keys = keyColumns.size();
        List<Listed> documents = new ArrayList<>(result.rows().size());
        int nullKeyRows = 0;
        for (Object[] row : result.rows()) {
            List<Object> key = new ArrayList<>(keys);
            for (int i = 0; i < keys; i++) {
                Object raw = i < row.length ? row[i] : null;
                if (raw == null) {
                    key = null;   // null 키의 행은 지목할 수 없다 — 문서가 되지 않는다
                    break;
                }
                try {
                    key.add(DocumentKey.coordinateValue(keyColumns.get(i), raw));
                } catch (IllegalArgumentException e) {
                    throw new IOException(e.getMessage(), e);
                }
            }
            long count = row.length > keys && row[keys] instanceof Number n ? n.longValue() : 0L;
            if (key == null) {
                nullKeyRows += (int) count;
                continue;
            }
            Object max = hasUpdatedAt && row.length > keys + 1 ? row[keys + 1] : null;
            documents.add(new Listed(List.copyOf(key), count, max));
        }
        return new Enumeration(documents, result.truncated(), nullKeyRows);
    }

    public Enumeration enumerate(Located at, int maxDocs) throws IOException {
        return enumerate(at.connection(), at.sql(), at.query().getOperatorUserId(),
                at.query().keyColumnList(), at.query().updatedAtPresent(), maxDocs);
    }

    /** 문서 하나의 행 — 키가 유일하지 않은 것을 가리도록 둘째 행까지 읽는다. */
    public Rows document(Located at, DocumentKey key) throws IOException {
        return document(at.connection(), at.sql(), at.query().getOperatorUserId(),
                at.query().keyColumnList(), key.literalValues());
    }

    public Rows document(DbSource connection, String sql, String operatorUserId,
                         List<String> keyColumns, List<Object> values) throws IOException {
        return run(connection, sql, operatorUserId,
                DocumentQuerySql.document(keyColumns, values, Dialect.of(connection.resolveDialect())), 2);
    }

    /**
     * @throws IOException 담당자가 무효이거나 실행이 실패했을 때. 빈 결과로 접지 않는다 — 접으면 "문서가
     *                     없다" 와 "읽지 못했다" 가 같은 모양이 된다
     */
    private Rows run(DbSource connection, String sql, String operatorUserId, Wrap wrap, int maxRows)
            throws IOException {
        String rejection = designatedOperator.rejectionFor(operatorUserId);
        if (rejection != null) {
            throw new DocumentReadFailure(DocumentReadFailure.Kind.OPERATOR, rejection);
        }
        List<String> columns = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        boolean truncated;
        try {
            physicalSqlGateway.requireStatementRule(sql, connection);
            ExecutableSql executable = physicalSqlGateway.unshaped(sql, wrap.before(), wrap.after(), connection,
                    "Document Query 읽기 — Document 는 행·열 권한 축을 타지 않는다: 등록한 관리자가 행 규칙 경고를"
                            + " 보고 이 Universe 전원이 읽어도 된다고 선언했다. 본문은 DOCUMENT_READ 로 질문한 사람에게,"
                            + " 시험 실행으로 관리자에게 간다. 문장은 요청자가 아니라 Operator 의 권한으로 나간다.",
                    operatorUserId);
            // 사람이 쓴 문장이 갱신마다 고객 DB 로 나가므로 실제로 나가는 바깥 SELECT 를 그 DB Source 에서 판정받는다(YJ-Q029).
            QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate, executable,
                    connection, operatorUserId, null, QueryGuardGateService.Stage.BLOCK);
            if (admission.blocked()) {
                log.info("Query Guard gate BLOCK (Document Query 읽기): connectionId={}, reason={}",
                        connection.getId(), admission.decision().getErrorMessageText());
                throw new DocumentReadFailure(DocumentReadFailure.Kind.QUERY_GUARD,
                        admission.decision().getErrorMessageText());
            }
            truncated = admission.run(clearance -> sqlExecutor.streamBounded(executable,
                    connection, new SqlExecutor.BoundedRead(maxRows), null, operatorUserId,
                    new SqlExecutor.RowBatchHandler() {
                        @Override
                        public void onHeader(List<ColumnHeader> headers) {
                            for (ColumnHeader header : headers) {
                                columns.add(header.name());
                            }
                        }

                        @Override
                        public void onBatch(List<Object[]> batch) throws Exception {
                            // LOB 은 커서가 열려 있는 동안만 읽힌다 — 여기서 문자열로 옮긴다.
                            for (Object[] row : batch) {
                                for (int i = 0; i < row.length; i++) {
                                    if (row[i] instanceof Clob clob) {
                                        row[i] = readClob(clob);
                                    }
                                }
                                rows.add(row);
                            }
                        }
                    }, clearance));
        } catch (PhysicalSqlGateway.Rejected e) {
            // 판정을 못 한 것(관문의 셰이퍼·검증기 장애)은 문장 탓이 아니라 다시 읽으면 뒤집힌다
            DocumentReadFailure.Kind kind = e.blamesTheStatement()
                    ? DocumentReadFailure.Kind.STATEMENT : DocumentReadFailure.Kind.CUSTOMER_DB;
            throw new DocumentReadFailure(kind, e.getMessage(), e);
        } catch (RuntimeException e) {
            throw readFailure(connection, e);
        }
        return new Rows(List.copyOf(columns), rows, truncated);
    }

    // 원문을 그대로 싣는 것은 DB 가 사람이 쓴 이 문장을 거부한 사유뿐이다 — 문장을 고칠 단서가 그것이다. 연결·pool·DB Proxy
    // 전송·결과 처리의 실패는 원문에 내부 주소·driver 문구가 실리므로 정해진 문구와 오류 ID 만 싣고, 원문은 그 ID 를 단 오류 로그에 둔다.
    private static DocumentReadFailure readFailure(DbSource connection, RuntimeException e) {
        if (rejectedByDb(e)) {
            return new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB, rootMessage(e), e);
        }
        if (AgentExceptions.isWrittenForUser(e)) {
            return new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB, AgentExceptions.userMessage(e, null), e);
        }
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(AgentExceptions::newReferenceId);
        log.error("[document-query] 읽기 실패 [오류 ID: {}] connectionId={}: {}",
                errorId, connection.getId(), rootMessage(e), e);
        return new DocumentReadFailure(DocumentReadFailure.Kind.CUSTOMER_DB,
                "예기치 않은 오류로 Document Query 를 실행하지 못했습니다 (오류 ID: " + errorId + ")", e);
    }

    private static boolean rejectedByDb(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED)) {
                return true;
            }
        }
        return false;
    }

    private static String readClob(Clob clob) throws Exception {
        StringBuilder out = new StringBuilder();
        try (Reader reader = clob.getCharacterStream()) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                out.append(buffer, 0, read);
            }
        }
        return out.toString();
    }

    /** 사람이 읽을 한 줄 — 래핑 예외의 바깥 문구보다 원인 쪽에 벤더 문구가 들어 있다. */
    static String rootMessage(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message.trim();
    }
}
