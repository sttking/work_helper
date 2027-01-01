package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.dto.savedsql.FormatFieldType;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService.ReportSqlContent;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.mcp.server.McpToolSupport.IntArg;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.service.mcp.server.McpToolSupport.intArg;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;

/**
 * Data Endpoint 도구가 SQL 을 받는 세 길 — 호출자가 쓴 SELECT, 호출자 자신의 AskData 답 항목, 호출자 자신의 보고서의 Saved SQL — 의 해석.
 *
 * <p>남의 turn 의 SQL 을 제 것으로 옮기면 그 사람의 권한으로 본 것을 가져가게 되므로, 답 항목은 호출자 자신의
 * turn 일 때만 받는다. 이 판정이 한 자리에 있어야 SQL 을 받는 도구가 늘어도 갈라지지 않는다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
class McpDataEndpointSqlSource {

    private final Nl2sqlResultStorageService resultStorage;
    private final AskDataStore askDataStore;
    private final SequenceComposer sequenceComposer;
    private final McpDataPlaneService dataPlane;
    private final SelfStandingSqlGuard selfStandingSqlGuard;
    private final SavedSqlRepository savedSqlRepository;
    private final SavedSqlBindingService savedSqlBindingService;

    /**
     * @param error    해석하지 못한 사유 — 있으면 나머지는 null
     * @param composed 답 항목의 추출·조립을 한 문장으로 다시 썼다 — 호출자가 그 문장에 자리를 내려면 받아 봐야 한다
     */
    record Resolved(String sql, String sourceWorkflowId, Integer index, String error, boolean composed,
                    Saved saved) {
        static Resolved failed(String error) {
            return new Resolved(null, null, null, error, false, null);
        }

        Resolved(String sql, String sourceWorkflowId, Integer index, String error, boolean composed) {
            this(sql, sourceWorkflowId, index, error, composed, null);
        }
    }

    /**
     * Saved SQL 에서 온 정의의 나머지 — 그 Saved SQL 의 파라미터 선언과 저장된 실행 좌표.
     *
     * @param universeSourceId 저장된 좌표. 비어 있으면 null — 그때는 다른 길처럼 문장에서 유도한다
     */
    record Saved(long savedSqlId, String formatFieldsJson, Long universeSourceId) {
    }

    // id 는 sequence 값이라 int 를 넘을 수 있다 — 정수만, 양수만 받는다(잘라 받으면 남의 행을 가리킨다).
    private static Long savedSqlId(Map<String, Object> args) {
        Object value = args.get(ARG_SAVED_SQL_ID);
        if (value == null) {
            return null;
        }
        if (value instanceof Number n && (n instanceof Long || n instanceof Integer || n instanceof Short)
                && n.longValue() > 0) {
            return n.longValue();
        }
        if (value instanceof String text && text.strip().matches("[1-9][0-9]{0,17}")) {
            return Long.parseLong(text.strip());
        }
        return -1L;
    }

    static final String ARG_SAVED_SQL_ID = "savedSqlId";

    Resolved resolve(String userId, Map<String, Object> args) {
        Long savedSqlId = savedSqlId(args);
        if (savedSqlId != null) {
            return fromSavedSql(userId, savedSqlId, args);
        }
        String sourceWorkflowId = stringArg(args, "workflowId");
        IntArg indexArg = intArg(args, "index");
        if (indexArg.error() != null) {
            return Resolved.failed(indexArg.error());
        }
        Integer index = indexArg.value();
        String ownSql = stringArg(args, "sql");
        if (ownSql != null && !ownSql.isBlank()) {
            if (sourceWorkflowId != null || index != null) {
                return Resolved.failed("give either 'sql' or 'workflowId' with 'index', not both");
            }
            // SELECT 를 받는 까닭이 직접 쓰기(ExecuteSql)가 이미 받는다는 것이다 — 그것을 막은 사람에게 이 길이 열리면
            // Tool Policy 를 비껴가는 길이 된다(MakeDataResponse 의 SQL 표와 같은 판정).
            if (!dataPlane.executeSqlOpenTo(userId)) {
                return Resolved.failed("'sql' needs ExecuteSql, which is not open to you — pass an AskData answer's"
                        + " 'workflowId' and 'index' instead");
            }
            Set<String> loaded = selfStandingSqlGuard.loadedNamesRead(userId, ownSql);
            if (!loaded.isEmpty()) {
                return Resolved.failed("'sql' reads " + String.join(", ", loaded) + ", tables an AskData answer loaded"
                        + " for its own turn — they do not exist outside it. Pass the 'sql' AskData returned for that"
                        + " entry (its extractions are already written in as CTEs), or that answer's 'workflowId' and"
                        + " 'index', or write one CTE per DB Source and let the outer SELECT read only those CTE names");
            }
            // 직접 쓴 문장 — 이 사람으로, 화면의 보고서와 같은 관문을 지나 실행된다. 남의 권한으로 본 것이 아니다.
            return new Resolved(ownSql, null, null, null, false);
        }
        if (sourceWorkflowId == null || index == null) {
            return Resolved.failed("give 'workflowId' with 'index', or 'sql'");
        }
        // 호출자 자신의 답에서만 — 남의 turn 의 SQL 을 제 endpoint 로 옮기면 그 사람의 권한으로 본 것을 가져가게 된다.
        // 데이터 표면의 AskData 로 시작한 turn 만 — 채팅·REST 로 선 제 turn 은 이 길로 받지 않는다(GetAnswer 와 같은 판정).
        if (!resultStorage.isOwnedBy(sourceWorkflowId, userId) || !askDataStore.isAskDataTurn(sourceWorkflowId)) {
            return Resolved.failed("'workflowId' is not an AskData answer of yours");
        }
        boolean dataSql = resultStorage.readItemIndexEntry(sourceWorkflowId, index)
                .map(Nl2sqlResultStorageService.ItemIndexEntry::successfulDataSql).orElse(false);
        String sql = dataSql ? resultStorage.readCanonicalSql(sourceWorkflowId, index) : null;
        if (sql == null || sql.isBlank()) {
            return Resolved.failed("item " + index + " of that answer is not a successful data SQL");
        }
        // 적재 표를 읽는 답은 그 turn 밖에서 돌지 않는다 — 추출을 앞에 둔 한 문장으로 쓴다.
        Optional<String> composed;
        try {
            composed = sequenceComposer.compose(sourceWorkflowId, index, userId);
        } catch (IllegalArgumentException e) {
            return Resolved.failed("item " + index + " of that answer combines tables it loaded,"
                    + " and it cannot be written as one statement: " + e.getMessage());
        }
        return composed.map(one -> new Resolved(one, sourceWorkflowId, index, null, true))
                .orElseGet(() -> new Resolved(sql, sourceWorkflowId, index, null, false));
    }

    // 문장·파라미터·좌표를 모두 그 Saved SQL 의 기록에서 읽는다 — 호출자가 좌표를 고르지 않는다. 그래서 저장된 좌표가 있는 Saved SQL 은
    // 새 endpoint 도 그 DB Source 에서 돈다(문장의 테이블로 다시 유도하면 소스가 여럿인 Universe 에서 다른 곳으로 갈 수 있다).
    private Resolved fromSavedSql(String userId, long savedSqlId, Map<String, Object> args) {
        if (savedSqlId < 0) {
            return Resolved.failed("'" + ARG_SAVED_SQL_ID + "' is the id of one of your Saved SQL, a positive integer");
        }
        if (hasText(args, "sql") || args.get("workflowId") != null || args.get("index") != null
                || args.get("parameters") != null) {
            return Resolved.failed("give '" + ARG_SAVED_SQL_ID + "' alone — its statement and parameters come from that"
                    + " Saved SQL, so 'sql', 'workflowId', 'index' and 'parameters' are not given with it");
        }
        // ExecuteSql 을 묻지 않는다 — 새 SQL 이 아니라 그 사람의 보고서 화면이 그 사람 권한으로 이미 돌리던 SQL 을 옮기는 것이라 Tool
        // Policy 를 비껴가지 않는다(답 항목과 같은 논리). 그래서 보고서가 만든 행만 받는다: 대화에서 저장한 것·endpoint 의 것까지 받으면
        // ExecuteSql 을 막은 사람이 그 관문을 지나지 않은 문장으로 endpoint 를 만든다.
        SavedSql saved = savedSqlRepository.findByBookmarkIdAndUserId(savedSqlId, userId)
                .filter(row -> row.resolveSource() == SavedSqlSource.REPORT).orElse(null);
        if (saved == null) {
            return Resolved.failed("'" + ARG_SAVED_SQL_ID + "' is not a Saved SQL of one of your reports — take it from"
                    + " ReadMyReport's 'savedSqlIds'");
        }
        ReportSqlContent content = savedSqlBindingService.reportSqlContentOf(saved);
        String sql = content.sqlTemplate() != null && !content.sqlTemplate().isBlank() ? content.sqlTemplate()
                : content.originalSql();
        if (sql == null || sql.isBlank()) {
            return Resolved.failed("Saved SQL " + savedSqlId + " holds no statement");
        }
        return new Resolved(sql, null, null, null, false,
                new Saved(savedSqlId, declaredOnly(content.formatFieldsJson()), saved.getUniverseSourceId()));
    }

    // SERVER_RELATIVE 항목은 선언이 아니라 서버가 매번 계산하는 날짜식 자리다 — Data Endpoint 의 선언은 그것을 받지 않으므로(그 자리는 문장에
    // 날짜식으로 남는다) 넘기지 않는다.
    private static String declaredOnly(String formatFieldsJson) {
        if (formatFieldsJson == null || formatFieldsJson.isBlank()) {
            return formatFieldsJson;
        }
        try {
            JsonNode stored = JsonMappers.DEFAULT.readTree(formatFieldsJson);
            if (!stored.isArray()) {
                return formatFieldsJson;
            }
            ArrayNode kept = JsonMappers.DEFAULT.createArrayNode();
            stored.forEach(field -> {
                if (!FormatFieldType.SERVER_RELATIVE.name().equals(field.path("type").asText())) {
                    kept.add(field);
                }
            });
            return kept.toString();
        } catch (JsonProcessingException e) {
            return formatFieldsJson;
        }
    }


    private static boolean hasText(Map<String, Object> args, String name) {
        String value = stringArg(args, name);
        return value != null && !value.isBlank();
    }
}
