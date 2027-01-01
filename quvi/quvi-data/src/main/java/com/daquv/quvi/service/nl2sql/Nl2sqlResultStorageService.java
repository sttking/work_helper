package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.agent.common.ToolHistoryEntry;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnMetadata;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * NL2SQL 결과 저장소 — 한 turn 의 SQL 항목 전부와 그 행.
 *
 * <p>field 배치: 항목마다 {@code exec:<i>:*}(i 는 시도 번호 — 응답 {@code sqls[].index} 와 행 경로와 같은 번호),
 * turn 단위로 {@code exec:index}(항목 색인)·{@code finalAnswer}·{@code toolHistory}. 봉인 표시는 결과 행의 컬럼이다.
 * 항목은 시도가 끝날 때 바로 적고({@link #saveItem}) turn 이 멈추거나 끝날 때 turn 단위 field 만 확정한다
 * ({@link #finalizeTurn}). 확정은 멱등이다 — 되물음 대기 뒤 재개가 같은 workflowId 를 두 번 확정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Nl2sqlResultStorageService {

    private static final String FIELD_FINAL_ANSWER = "finalAnswer";
    private static final String FIELD_FINAL_ANSWER_DISPLAY = "finalAnswerDisplay";
    private static final String FIELD_FINAL_ANSWER_DISPLAY_USERS = "finalAnswerDisplayUsers";
    private static final String FIELD_FINAL_ANSWER_DISPLAY_OPERATORS = "finalAnswerDisplayOperators";
    /**
     * 그 turn 이 무엇을 하려 했는지 — tool 호출의 {@code reasoning} 과 {@code toolCall} 만 담는 JSON 배열.
     */
    private static final String FIELD_TOOL_HISTORY = "toolHistory";
    private static final int TOOL_HISTORY_REASONING_MAX = 1000;
    private static final int TOOL_HISTORY_TOTAL_MAX = 32000;

    private static final String EXEC_PREFIX = "exec:";
    // 항목 색인 — 시퀀스를 읽는 쪽이 모든 행을 훑지 않게. exec:<i>: 이름공간 밖이라 항목 회수에 안 걸린다.
    private static final String FIELD_ITEM_INDEX = "exec:index";
    private static final String ITEM_SQL = "sql";
    // 권한 셰이핑 전 본문 — 실행문과 다를 때만. 저장물을 다시 실행하는 쪽은 readCanonicalSql 로 읽어야 한다
    // (실행문을 재실행하면 셰이핑이 두 번 걸린다).
    private static final String ITEM_UNSHAPED_SQL = "unshapedSql";
    private static final String ITEM_GENERATED_SQL = "generatedSql";
    private static final String ITEM_COLUMNS = "columns";
    private static final String ITEM_COLUMN_METADATA = "columnMetadata";
    private static final String ITEM_ROW = "row:";
    private static final String ITEM_LINEAGE = "lineage";
    // 조립 결과만 — 그 조립이 읽은 추출 문장들의 식별자 낱말(SensitiveMasker#reachNames). 라인리지만으로는 다시 판정할 수 없다.
    private static final String ITEM_REACH = "reach";
    private static final String ITEM_MASK_PLAN = "maskPlan";
    private static final String ITEM_MASK_PLAN_USERS = "maskPlanUsers";
    private static final String ITEM_MASK_PLAN_OPERATORS = "maskPlanOperators";

    /**
     * 모두에게 가리는 것(Hide from everyone) 말고 열람자에 따라 갈리는 두 출구 — 각자의 답변본·항목 판정 field 와 봉인 표시의 옛
     * 칸을 든다. 열람자가 하나 늘 때 읽는 쪽 분기가 한 곳에서 늘도록 field 이름을 여기에 모은다.
     */
    private enum Audience {
        USERS(Nl2sqlResultOwnedColumnsMigration.SEALED_USERS_FIELD, FIELD_FINAL_ANSWER_DISPLAY_USERS,
                ITEM_MASK_PLAN_USERS),
        OPERATORS(Nl2sqlResultOwnedColumnsMigration.SEALED_OPERATORS_FIELD, FIELD_FINAL_ANSWER_DISPLAY_OPERATORS,
                ITEM_MASK_PLAN_OPERATORS);

        final String oldSealedField;
        final String answerField;
        final String planField;

        Audience(String oldSealedField, String answerField, String planField) {
            this.oldSealedField = oldSealedField;
            this.answerField = answerField;
            this.planField = planField;
        }

        static Audience of(boolean operator) {
            return operator ? OPERATORS : USERS;
        }
    }

    private static final String ITEM_META = "meta";

    private static String itemField(int index, String name) {
        return EXEC_PREFIX + index + ":" + name;
    }

    private static String itemRowPrefix(int index) {
        return itemField(index, ITEM_ROW);
    }

    private final Nl2sqlResultRepository nl2sqlResultRepository;
    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final Nl2sqlResultRowStore rowStore;
    private final ObjectMapper objectMapper;
    // 이력에서 다시 열어 보는 저장물이라 별표가 아니라 at-rest 암호화다. 어느 turn 이 민감한지는 registry 가 안다.
    private final MaskedValueRegistry maskedValueRegistry;
    private final StoredValueCipher storedValueCipher;
    private final TurnUniverseResolver turnUniverseResolver;
    private final TurnAccess turnAccess;
    private final Nl2sqlResultOwnedColumnsMigration oldSeals;

    @Value("${app.nl2sql.streaming-spill-enabled:true}")
    private boolean streamingSpillEnabled;

    // inline ↔ lazy(spill) 분기 임계 — 응답의 turn 합 임계와 같은 property.
    @Value("${app.nl2sql.result-inline-threshold-rows:1000}")
    private int inlineThresholdRows;

    public boolean isStreamingSpillEnabled() {
        return streamingSpillEnabled;
    }

    public int getInlineThresholdRows() {
        return inlineThresholdRows;
    }

    private String sealIf(boolean seal, String text) {
        return seal ? storedValueCipher.seal(text) : text;
    }

    /**
     * 항목 색인 한 줄. {@code ok} 는 성공한 시도, {@code rowCount} 는 행이 남은 항목에만.
     *
     * @param more 소스가 앞 행만 주고 뒤에 더 있다고 밝혔다 — {@code rowCount} 는 받은 행 수다. 이 field 이전의 turn 은
     *             false 로 읽힌다
     */
    public record ItemIndexEntry(int i, boolean ok, boolean documentIndex, String loadName,
                                 boolean dependent, Integer rowCount, Long universeSourceId,
                                 @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean more) {

        public ItemIndexEntry(int i, boolean ok, boolean documentIndex, String loadName, boolean dependent,
                              Integer rowCount, Long universeSourceId) {
            this(i, ok, documentIndex, loadName, dependent, rowCount, universeSourceId, false);
        }

        public boolean successfulDataSql() {
            return ok && !documentIndex;
        }

        public boolean rereadable() {
            return Nl2sqlResultStorageService.rereadable(universeSourceId, documentIndex, dependent);
        }
    }

    /**
     * 항목의 부가 사실 — {@code exec:<i>:meta}.
     *
     * @param attachment 대화 첨부 표만 읽은 문장 — 첨부가 SQL 에이전트에 들어가던 때의 옛 turn 에만 true 로 남아 있다.
     *                   지금 쓰는 turn 은 언제나 false 다
     */
    public record ItemMeta(String loadName, Long universeSourceId, boolean documentIndex, Long execTimeMs,
                           Integer rowCount, boolean dependent, String errorCode, String errorMessage,
                           Map<String, Object> loadArgs, String loadedTable, JsonNode queryBreakdown,
                           boolean attachment) {
    }

    // ===== 쓰기 =====

    /**
     * 시도 하나를 적는다 — 시도가 끝나는 자리에서 부른다. 성공한 in-heap 항목은 행까지, spill 항목은 행이 이미
     * 흘러 있으므로 나머지만, 실패 항목은 SQL 과 error 만.
     *
     * <p><b>계약</b>: 이미 행을 적은 항목({@code rowsStored})의 행은 다시 쓰지 않는다 — checkpoint 에서 복원한 행은
     * 둥글려져 있다(소수→double, 날짜→문자열). 성공하면 {@code persisted}·{@code rowsStored} 를 세운다.
     */
    @Transactional
    public void saveItem(String workflowId, String userId, QueryResult item) {
        if (workflowId == null || workflowId.isBlank() || item == null) {
            return;
        }
        ensureMeta(workflowId, userId);
        int i = item.getExecIndex();
        boolean seal = maskedValueRegistry.holdsSensitive(workflowId);

        Map<String, String> fields = new LinkedHashMap<>();
        List<String> sqls = maskedSqlsOf(List.of(item));
        if (sealsDisplay(maskedValueRegistry.forUsers(), workflowId, sqls)) {
            // 일반 사용자에게 가릴 판정은 turn 확정이 적는다 — 확정이 돌지 못한 turn 도 읽는 쪽이 "사용자용으로 봉인된 turn"
            // 임을 알아야 판정을 못 찾았을 때 전부 가린다. 행은 원본으로 남으므로 암호문으로는 알 수 없다.
            nl2sqlResultRepository.markSealedForUsers(workflowId);
        }
        if (sealsDisplay(maskedValueRegistry.forOperators(), workflowId, sqls)) {
            nl2sqlResultRepository.markSealedForOperators(workflowId);
        }
        String executable = item.getSqlQuery();
        fields.put(itemField(i, ITEM_SQL), executable == null ? "" : executable);
        String unshaped = item.getUnshapedSql();
        if (unshaped != null && !unshaped.isBlank() && !unshaped.equals(executable)) {
            fields.put(itemField(i, ITEM_UNSHAPED_SQL), unshaped);
        }
        if (item.getAuthoredSql() != null) {
            fields.put(itemField(i, ITEM_GENERATED_SQL), item.getAuthoredSql());
        }
        fields.put(itemField(i, ITEM_META), serializeOrEmpty(metaOf(workflowId, item), ITEM_META));
        if (item.getColumnMetadata() != null) {
            fields.put(itemField(i, ITEM_COLUMN_METADATA),
                    serializeOrEmpty(item.getColumnMetadata(), ITEM_COLUMN_METADATA));
        }
        if (seal) {
            // 행을 at-rest 암호화하는 그 자리에서 표시도 세운다 — turn 확정이 Masking 기록 없이 돌면(고아 정리)
            // 표시가 없어 읽는 쪽이 복호화한 원본을 낸다. 표시가 있으면 판정이 없는 항목은 전부 가려진다.
            nl2sqlResultRepository.markSealed(workflowId);
        }
        textStoreService.writeBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, fields);

        if (item.isFailed()) {
            // 도중에 실패한 spill 이 남긴 행 — 실패 항목에는 행이 없다.
            deleteItemRows(workflowId, i);
        } else if (!item.isLazyStored() && !item.isRowsStored() && item.getResult() != null) {
            deleteItemRows(workflowId, i);
            textStoreService.insertBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                    Map.of(itemField(i, ITEM_COLUMNS), serializeRequired(item.getResult().columns(), ITEM_COLUMNS)));
            List<Object[]> rows = item.getResult().rows();
            int kept = Math.min(rows.size(), storedRowLimit(rereadable(item.getUniverseSourceId(),
                    item.isDocumentIndex(), item.isFederationAssembly())));
            List<String> stored = new ArrayList<>(kept);
            for (int r = 0; r < kept; r++) {
                stored.add(sealIf(seal, serializeRequired(withoutBinary(rows.get(r)), "row[" + r + "]")));
            }
            rowStore.insert(workflowId, i, 0, stored);
            item.setRowsStored(true);
        } else if (item.isLazyStored()) {
            item.setRowsStored(true);
        }
        item.setPersisted(true);
    }

    /**
     * 항목 하나가 남기는 행 수 — 첫 page(inline 임계)까지. 창 밖 행은 그 항목의 문장을 다시 읽어 닿는다.
     * 다시 돌릴 수 없는 항목은 원천이 없어 전부 남긴다({@link #rereadable}).
     */
    public int storedRowLimit(boolean rereadable) {
        return rereadable ? inlineThresholdRows : Integer.MAX_VALUE;
    }

    /** 그 항목이 저장할 때 남긴 행 수. 결과 행 테이블에 행이 없으면(옮기기 전의 옛 turn) 지금 inline 임계로 본다. */
    @Transactional(readOnly = true)
    public int keptRows(String workflowId, int index) {
        int kept = rowStore.storedRowCount(workflowId, index);
        return kept > 0 ? kept : inlineThresholdRows;
    }

    /** 창 밖 조회를 기다리는 sink 용 — 조립·문서 함수 조회가 아닌 문장만 이 길로 온다. */
    public int storedRowLimit(Long universeSourceId) {
        return storedRowLimit(rereadable(universeSourceId, false, false));
    }

    /**
     * DB 에서 문장을 다시 돌릴 수 있는 항목인가. 조립은 Query Scope 가 끝난 적재 표를, 문서 함수 조회는 DB 가 아닌
     * 자리를 읽었고, DB Source 자리가 없는 항목은 돌 곳이 없다.
     */
    public static boolean rereadable(Long universeSourceId, boolean documentIndex, boolean federationAssembly) {
        return universeSourceId != null && !documentIndex && !federationAssembly;
    }

    private void deleteItemRows(String workflowId, int index) {
        rowStore.deleteItem(workflowId, index);
        textStoreService.deleteByField(TextStoreEntityType.NL2SQL_RESULT, workflowId, itemField(index, ITEM_COLUMNS));
    }

    private ItemMeta metaOf(String workflowId, QueryResult item) {
        Integer rowCount = null;
        if (!item.isFailed()) {
            if (item.isLazyStored()) {
                rowCount = item.getTotalRowCount();
            } else if (item.getResult() != null) {
                rowCount = item.getResult().rowCount();
            }
        }
        String message = item.getErrorMessage();
        if (message != null) {
            message = maskedValueRegistry.redact(workflowId, message);
        }
        return new ItemMeta(item.getLoadName(), item.getUniverseSourceId(), item.isDocumentIndex(),
                item.getExecTimeMs(), rowCount, item.isFederationAssembly(),
                item.isFailed() ? (item.getErrorCode() != null ? item.getErrorCode() : "INTERNAL_ERROR") : null,
                message, item.getLoadArgs(), item.getLoadedTable(), null, item.isAttachment());
    }

    private void ensureMeta(String workflowId, String userId) {
        if (nl2sqlResultRepository.findByWorkflowId(workflowId).isPresent()) {
            return;
        }
        nl2sqlResultRepository.save(Nl2sqlResult.builder()
                .workflowId(workflowId)
                .userId(userId == null ? "" : userId)
                .build());
    }

    /** turn 이 멈추거나 끝날 때 적는 것. 대기 turn 의 {@code text} 는 사람에게 묻는 글이다. */
    public record TurnRecord(String text, List<ToolHistoryEntry> toolHistory,
                             List<QueryResult> items) {
    }

    /**
     * turn 단위 확정 — 대기·완료·실패·중단 turn 모두. 아직 못 적은 항목을 적고, 항목 색인과 turn 단위 field 를
     * 쓴다. {@code createdAt} 을 다시 쓰지 않고, 한 번 선 {@code sealed} 를 내리지 않는다.
     *
     * <p>호출 위치가 계약이다 — Masking 기록({@code MaskedValueRegistry})을 비우기 <b>전</b>이라야 항목마다 가릴
     * 컬럼 판정을 남길 수 있다.
     */
    @Transactional
    public void finalizeTurn(String workflowId, String userId, TurnRecord turn) {
        if (workflowId == null || workflowId.isBlank()) {
            log.warn("Nl2sqlResultStorageService.finalizeTurn: workflowId 누락 — skip");
            return;
        }
        ensureMeta(workflowId, userId);
        List<QueryResult> items = turn.items() == null ? List.of() : turn.items();
        for (QueryResult item : items) {
            if (!item.isPersisted()) {
                saveItem(workflowId, userId, item);
            }
        }
        boolean seal = maskedValueRegistry.holdsSensitive(workflowId);
        List<String> sqls = maskedSqlsOf(items);
        boolean sealUsers = sealsDisplay(maskedValueRegistry.forUsers(), workflowId, sqls);
        boolean sealOperators = sealsDisplay(maskedValueRegistry.forOperators(), workflowId, sqls);
        // 답변본은 닿음이 아니라 가릴 값으로 적는다 — 앞 turn 의 재생에서 걷은 조건값은 닿음을 세우지 않지만(at-rest 암호화는
        // 그대로 둔다) 답변에 실리면 trace·도구 이력과 같이 가려야 한다.
        boolean redact = seal || !maskedValueRegistry.masksNothing(workflowId);
        boolean redactUsers = sealUsers || !maskedValueRegistry.forUsers().masksNothing(workflowId);
        boolean redactOperators = sealOperators || !maskedValueRegistry.forOperators().masksNothing(workflowId);

        Map<String, String> fields = new LinkedHashMap<>();
        List<ItemIndexEntry> index = new ArrayList<>();
        for (QueryResult item : items) {
            int i = item.getExecIndex();
            Integer rowCount = null;
            if (!item.isFailed()) {
                rowCount = item.isLazyStored() ? Integer.valueOf(item.getTotalRowCount())
                        : item.getResult() != null ? Integer.valueOf(item.getResult().rowCount()) : null;
            }
            index.add(new ItemIndexEntry(i, !item.isFailed(), item.isDocumentIndex(), item.getLoadName(),
                    item.isFederationAssembly(), rowCount, item.getUniverseSourceId(),
                    !item.isFailed() && item.isSourceTruncated()));
            if (item.isFailed()) {
                continue;
            }
            if (item.getColumnMetadata() != null) {
                fields.put(itemField(i, ITEM_COLUMN_METADATA),
                        serializeOrEmpty(item.getColumnMetadata(), ITEM_COLUMN_METADATA));
            }
            Map<String, String> lineage = maskedValueRegistry.lineageOf(workflowId, item.getSqlQuery());
            if (lineage != null && !lineage.isEmpty()) {
                fields.put(itemField(i, ITEM_LINEAGE), serializeOrEmpty(lineage, ITEM_LINEAGE));
            }
            String reach = SensitiveMasker.reachNames(maskedValueRegistry.reachOf(workflowId, item.getSqlQuery()));
            if (reach != null) {
                fields.put(itemField(i, ITEM_REACH), reach);
            }
            // 열람자용 답변본이 있는 turn 은 그 열람자용으로 봉인된 것으로 읽힌다(isSealedFor) — 판정도 함께 적지 않으면
            // 읽는 쪽이 전 컬럼을 가린다.
            if (seal || redactUsers || redactOperators) {
                List<ColumnHeader> header = item.getResult() != null && !item.isLazyStored()
                        ? item.getResult().columns()
                        : readColumns(workflowId, itemField(i, ITEM_COLUMNS));
                // 가릴 것이 없는 항목도 빈 판정을 적는다 — 없으면 읽는 쪽이 전 컬럼을 가린다(fail-closed).
                // 판정할 수 없으면(null) 적지 않는다 — 빈 판정으로 덮으면 앞서 적힌 판정이 "가릴 것 없음" 이 된다.
                String plan = seal ? planJson(maskedValueRegistry, workflowId, item, header) : null;
                if (plan != null) {
                    fields.put(itemField(i, ITEM_MASK_PLAN), plan);
                }
                String userPlan = redactUsers
                        ? planJson(maskedValueRegistry.forUsers(), workflowId, item, header) : null;
                if (userPlan != null) {
                    fields.put(itemField(i, ITEM_MASK_PLAN_USERS), userPlan);
                }
                String operatorPlan = redactOperators
                        ? planJson(maskedValueRegistry.forOperators(), workflowId, item, header) : null;
                if (operatorPlan != null) {
                    fields.put(itemField(i, ITEM_MASK_PLAN_OPERATORS), operatorPlan);
                }
            }
        }
        fields.put(FIELD_ITEM_INDEX, serializeOrEmpty(index, FIELD_ITEM_INDEX));
        String text = turn.text();
        fields.put(FIELD_FINAL_ANSWER, sealIf(seal, text == null ? "" : text));
        if (seal) {
            nl2sqlResultRepository.markSealed(workflowId);
        }
        if (redact) {
            fields.put(FIELD_FINAL_ANSWER_DISPLAY, text == null ? "" : maskedValueRegistry.redact(workflowId, text));
        }
        if (sealOperators) {
            nl2sqlResultRepository.markSealedForOperators(workflowId);
        }
        if (redactOperators) {
            fields.put(FIELD_FINAL_ANSWER_DISPLAY_OPERATORS,
                    text == null ? "" : maskedValueRegistry.forOperators().redact(workflowId, text));
        }
        if (sealUsers) {
            nl2sqlResultRepository.markSealedForUsers(workflowId);
        }
        if (redactUsers) {
            fields.put(FIELD_FINAL_ANSWER_DISPLAY_USERS,
                    text == null ? "" : maskedValueRegistry.forUsers().redact(workflowId, text));
        }
        putToolHistory(workflowId, fields, turn.toolHistory());
        textStoreService.writeBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, fields);
        log.info("NL2SQL 결과 확정 - workflowId={}, items={}", workflowId, items.size());
    }

    // 판정을 쓸 수 없는 문장이 있는 turn 도 그 열람자용으로 봉인한다 — 그 문장의 판정은 적지 않으므로, 표시가 없으면
    // 읽는 쪽이 원본을 낸다(답변 문장이 없는 데이터 turn 은 답변본도 없어 표시가 유일한 단서다).
    private static boolean sealsDisplay(MaskedValueRegistry book, String workflowId, List<String> sqls) {
        return book.holdsSensitive(workflowId) || book.holdsUnknownJudgement(workflowId, sqls);
    }

    // 판정을 적는 항목의 실행문 — 실패 항목은 판정을 적지 않고, 문서 함수의 결과는 가리지 않는다(planJson).
    private static List<String> maskedSqlsOf(List<QueryResult> items) {
        List<String> sqls = new ArrayList<>();
        for (QueryResult item : items) {
            if (!item.isFailed() && !item.isDocumentIndex()) {
                sqls.add(item.getSqlQuery());
            }
        }
        return sqls;
    }

    /** null 이면 그 기록이 판정할 수 없다 — 적지 않는다. */
    private String planJson(MaskedValueRegistry book, String workflowId, QueryResult item, List<ColumnHeader> header) {
        // 문서 함수의 결과는 Semantic Layer 요소를 읽지 않는다 — 컬럼 이름(name·text…)이나 검색어가 우연히 Masking 컬럼과 같아도
        // 가릴 것이 없다. 빈 판정을 적는다: 적지 않으면 읽는 쪽이 전 컬럼을 가린다(fail-closed).
        Map<Integer, MaskFormat> columns = item.isDocumentIndex() ? Map.of()
                : book.columnPlanOf(workflowId, item.getSqlQuery(), header);
        if (columns == null) {
            return null;
        }
        Map<String, String> plan = new LinkedHashMap<>();
        columns.forEach((idx, format) -> plan.put(String.valueOf(idx), format.token()));
        return serializeOrEmpty(plan, ITEM_MASK_PLAN);
    }

    /**
     * 대량 결과 streaming spill 시작 — 이 항목의 행·헤더만 비운다(다른 항목의 spill 을 보존한다).
     * 이후 {@link #saveStreamingHeader}/{@link #appendStreamingRows} 가 INSERT-only 로 쌓는다.
     *
     * <p>부모 결과 행을 여기서 세운다 — 행보다 늦게 서면 spill 도중 죽은 turn 의 행은 부모가 없어, 부모에서 출발하는 정리가 영영
     * 보지 못한다.
     */
    @Transactional
    public void beginStreamingResult(String workflowId, String userId, int execIndex) {
        if (workflowId == null || workflowId.isBlank()) return;
        ensureMeta(workflowId, userId);
        deleteItemRows(workflowId, execIndex);
    }

    @Transactional
    public void saveStreamingHeader(String workflowId, int execIndex, List<ColumnHeader> columns) {
        if (workflowId == null || workflowId.isBlank()) return;
        Map<String, String> fields = new LinkedHashMap<>(1);
        fields.put(itemField(execIndex, ITEM_COLUMNS), serializeRequired(columns, ITEM_COLUMNS));
        textStoreService.insertBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, fields);
    }

    /** {@link #saveStreamingHeader} 로 적재한 헤더를 덮어쓴다 — spill 도중에야 알게 된 컬럼 타입 정정용. */
    @Transactional
    public void rewriteStreamingHeader(String workflowId, int execIndex, List<ColumnHeader> columns) {
        if (workflowId == null || workflowId.isBlank()) return;
        textStoreService.writeBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                Map.of(itemField(execIndex, ITEM_COLUMNS), serializeRequired(columns, ITEM_COLUMNS)));
    }

    /** batch 를 행 번호 {@code startIndex+k} 로 append — 호출자가 batch 마다 불러 힙에 전체를 쌓지 않는다. */
    @Transactional
    public void appendStreamingRows(String workflowId, int execIndex, int startIndex, List<Object[]> rows) {
        if (workflowId == null || rows == null || rows.isEmpty()) return;
        boolean seal = maskedValueRegistry.holdsSensitive(workflowId);
        List<String> stored = new ArrayList<>(rows.size());
        for (int k = 0; k < rows.size(); k++) {
            stored.add(sealIf(seal, serializeRequired(withoutBinary(rows.get(k)), "row[" + (startIndex + k) + "]")));
        }
        rowStore.insert(workflowId, execIndex, startIndex, stored);
        if (seal && startIndex == 0) {
            // saveItem 과 같은 이유 — at-rest 암호화한 행이 남는 순간 표시도 남는다.
            nl2sqlResultRepository.markSealed(workflowId);
        }
    }

    // ===== 읽기 =====

    /** 항목 색인. 이 형식 이전의 turn 은 빈 목록이다(옛 turn 결과는 옮기지 않았다). */
    public List<ItemIndexEntry> readItemIndex(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) return List.of();
        String json = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, FIELD_ITEM_INDEX);
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<ItemIndexEntry>>() {});
        } catch (JsonProcessingException e) {
            log.warn("exec:index 역직렬화 실패 - workflowId={}, msg={}", workflowId, e.getMessage());
            return List.of();
        }
    }

    public Optional<ItemIndexEntry> readItemIndexEntry(String workflowId, int index) {
        return readItemIndex(workflowId).stream().filter(e -> e.i() == index).findFirst();
    }

    public ItemMeta readItemMeta(String workflowId, int index) {
        String json = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, itemField(index, ITEM_META));
        return parseMeta(json, workflowId);
    }

    private ItemMeta parseMeta(String json, String workflowId) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, ItemMeta.class);
        } catch (JsonProcessingException e) {
            log.warn("항목 meta 역직렬화 실패 - workflowId={}, msg={}", workflowId, e.getMessage());
            return null;
        }
    }

    /**
     * 이 turn 이 실행한 데이터 SQL — 성공한 것만, 번호순, 시도 번호 → 실행문. 실패한 시도와 문서 함수 조회는
     * 이 turn 이 실행한 문장이 아니다.
     */
    public Map<Integer, String> readStatements(String workflowId) {
        return readSequence(workflowId, false);
    }

    /** 같은 시퀀스의 보관 형태 — 셰이핑 전 본문. 셰이핑본이 따로 없는 문장은 실행문 그대로다. */
    public Map<Integer, String> readCanonicalStatements(String workflowId) {
        return readSequence(workflowId, true);
    }

    private Map<Integer, String> readSequence(String workflowId, boolean canonical) {
        Map<Integer, String> out = new LinkedHashMap<>();
        List<ItemIndexEntry> index = readItemIndex(workflowId);
        if (index.isEmpty()) return out;
        List<String> names = new ArrayList<>();
        for (ItemIndexEntry e : index) {
            if (!e.successfulDataSql()) continue;
            names.add(itemField(e.i(), ITEM_SQL));
            if (canonical) names.add(itemField(e.i(), ITEM_UNSHAPED_SQL));
        }
        if (names.isEmpty()) return out;
        Map<String, String> values = textStoreService.readBatchMultiField(
                TextStoreEntityType.NL2SQL_RESULT, List.of(workflowId), names)
                .getOrDefault(workflowId, Map.of());
        for (ItemIndexEntry e : index) {
            if (!e.successfulDataSql()) continue;
            String sql = values.get(itemField(e.i(), ITEM_SQL));
            if (canonical) {
                String unshaped = values.get(itemField(e.i(), ITEM_UNSHAPED_SQL));
                if (unshaped != null && !unshaped.isBlank()) sql = unshaped;
            }
            if (sql != null && !sql.isBlank()) out.put(e.i(), sql);
        }
        return out;
    }

    /** 단독으로 재실행되지 않는 데이터 SQL 의 번호 — 이 turn 의 보관본을 짚는 문장이다. */
    public Set<Integer> readDependentStatements(String workflowId) {
        Set<Integer> out = new LinkedHashSet<>();
        for (ItemIndexEntry e : readItemIndex(workflowId)) {
            if (e.successfulDataSql() && e.dependent()) out.add(e.i());
        }
        return out;
    }

    /**
     * 그 항목을 다시 실행하려는 쪽이 읽어야 하는 문장 — 권한 셰이핑 전 본문. 없으면 실행문.
     *
     * <p>화면의 과정 SQL 도 이것을 읽는다. 셰이핑 전 본문은 실행문과 다를 때만 따로 적히므로({@link #saveItem}), 칸이
     * 비었으면 실행문이 곧 셰이핑 전 본문이다 — 셰이핑이 걸린 항목은 칸이 늘 차 있어 셰이핑본으로 떨어지지 않는다.
     *
     * <p><b>함정</b>: 셰이핑본을 재실행하면 술어가 두 벌 겹친다. 재실행 경로에서 실행문을 직접 읽지 말 것.
     */
    public String readCanonicalSql(String workflowId, int index) {
        if (workflowId == null || workflowId.isBlank()) return null;
        String unshaped = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                itemField(index, ITEM_UNSHAPED_SQL));
        if (unshaped != null && !unshaped.isBlank()) return unshaped;
        return textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, itemField(index, ITEM_SQL));
    }

    public String readExecutableSql(String workflowId, int index) {
        return textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, itemField(index, ITEM_SQL));
    }

    public String readGeneratedSql(String workflowId, int index) {
        return textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                itemField(index, ITEM_GENERATED_SQL));
    }

    /** 결과가 없는 항목은 empty — <b>없음은 예외가 아니다</b>(실패 항목·옛 turn·행이 없는 설정). */
    @Transactional(readOnly = true)
    public Optional<Nl2sqlResultPageDto> findPage(String workflowId, int index, int offset, int limit) {
        return findPage(workflowId, index, offset, limit, false);
    }

    /** {@link #findPage} 의 Trace 판독 — 운영자 판정은 Hide from everyone 컬럼만 가린다. */
    @Transactional(readOnly = true)
    public Optional<Nl2sqlResultPageDto> findTracePage(String workflowId, int index, int offset, int limit) {
        return findPage(workflowId, index, offset, limit, true);
    }

    private Optional<Nl2sqlResultPageDto> findPage(String workflowId, int index, int offset, int limit,
                                                   boolean trace) {
        Optional<ItemIndexEntry> entry = readItemIndexEntry(workflowId, index);
        if (entry.isEmpty() || entry.get().rowCount() == null
                || nl2sqlResultRepository.findByWorkflowId(workflowId).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(page(workflowId, index, offset, limit, trace ? Reading.TRACE : Reading.DISPLAY));
    }

    /** 행 경로 — 권한 검사 후 그 항목의 한 page. 행은 열람자 판정으로 가린다. */
    @Transactional(readOnly = true)
    public Nl2sqlResultPageDto getPage(String workflowId, int index, int offset, int limit) {
        return page(workflowId, index, offset, limit, Reading.DISPLAY);
    }

    /**
     * 질문한 사람 본인이 Permit 로 연 표 page — Hide from users·Hide on screens 컬럼은 원본, Hide from everyone 컬럼은 가림.
     * <b>계약</b>: Permit 를 쥐었는지·본인이 읽는 자리인지는 부르는 쪽이 판정했다({@code Nl2sqlResultRowsService}).
     */
    @Transactional(readOnly = true)
    public Nl2sqlResultPageDto getPageLifted(String workflowId, int index, int offset, int limit) {
        return page(workflowId, index, offset, limit, Reading.LIFTED);
    }

    /** 행을 어느 출구의 판정으로 낼 것인가 — 출구마다 가리는 폭이 다르다. */
    private enum Reading { DISPLAY, TRACE, LIFTED }

    private Nl2sqlResultPageDto page(String workflowId, int index, int offset, int limit, Reading reading) {
        Nl2sqlResult meta = nl2sqlResultRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        verifyAccess(meta);
        ItemIndexEntry entry = readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        int safeOffset = Math.max(0, offset);
        int safeLimit = pageLimit(limit);
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        // PageRequest 는 offset 을 page*size 로 내려 요청 offset 을 잃는다.
        List<Object[]> rowArrays = readRows(workflowId, index, new OffsetLimit(safeOffset, safeLimit),
                exactDecimals(columns));
        SqlResult rowsRead = new SqlResult(columns, rowArrays);
        MaskingView view = MaskingViewer.currentView();
        // 원본 예외 — 행은 at-rest 암호화를 연 원본이다. 가린 채 기록된 행이면 읽은 그대로가 가려진 값이다.
        SqlResult shown = view == MaskingView.ORIGINAL ? rowsRead
                // Trace 는 남는 기록을 진단하는 자리다 — 운영자에게 화면에서만 가리는 컬럼은 원본이다.
                : reading == Reading.TRACE && view == MaskingView.OPERATOR ? recordRows(workflowId, index, rowsRead)
                // Permit 는 Hide from everyone 만 남긴다 — Trace 운영자 판독과 같은 판정(남는 기록의 판정)이다.
                : reading == Reading.LIFTED ? recordRows(workflowId, index, rowsRead)
                : displayRows(workflowId, index, view.operatorVerdict(), rowsRead);

        return Nl2sqlResultPageDto.builder()
                .workflowId(workflowId)
                .index(index)
                .offset(safeOffset)
                .limit(safeLimit)
                .rowCount(entry.rowCount())
                .hasMore(hasMoreAfter(entry, safeOffset, shown.rows().size()))
                .createdAt(meta.getCreatedAt())
                .columns(wireColumns(columns, readColumnMetadata(workflowId, index)))
                .rows(shown.rows())
                .build();
    }

    /**
     * 알림 신고 화면이 그리는 근거 표 — 저장본의 앞 {@code limit} 행만, 다시 읽지 않는다. 행은 여는 사람의 판정으로 가린다.
     *
     * <p><b>계약</b>: 소유 검사를 하지 않는다 — 호출자가 서명된 알림 신고 링크로 이 항목을 확인한 뒤 부른다. 그 링크는 이 표가
     * 이미 메일로 나간 받는 곳에만 붙는다.
     */
    @Transactional(readOnly = true)
    public Nl2sqlResultPageDto noticedPage(String workflowId, int index, int limit) {
        return noticedPage(workflowId, index, 0, limit);
    }

    /** {@link #noticedPage(String, int, int)} 의 {@code offset} 자리부터 — 저장본 밖은 읽지 않으므로 창 끝에서 짧아진다. */
    @Transactional(readOnly = true)
    public Nl2sqlResultPageDto noticedPage(String workflowId, int index, int offset, int limit) {
        Nl2sqlResult meta = nl2sqlResultRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        ItemIndexEntry entry = readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        int safeOffset = Math.max(0, offset);
        int safeLimit = pageLimit(limit);
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        List<Object[]> rowArrays = readRows(workflowId, index, new OffsetLimit(safeOffset, safeLimit),
                exactDecimals(columns));
        SqlResult shown = displayRows(workflowId, index, MaskingViewer.currentIsOperator(),
                new SqlResult(columns, rowArrays));
        return Nl2sqlResultPageDto.builder()
                .workflowId(workflowId)
                .index(index)
                .offset(safeOffset)
                .limit(safeLimit)
                .rowCount(entry.rowCount())
                .hasMore(hasMoreAfter(entry, safeOffset, shown.rows().size()))
                .createdAt(meta.getCreatedAt())
                .columns(wireColumns(columns, readColumnMetadata(workflowId, index)))
                .rows(shown.rows())
                .build();
    }

    /** 행 경로 한 page 의 실제 행 수 — 한 응답에 싣는 행 수는 inline 임계와 같은 예산이다. */
    public int pageLimit(int limit) {
        return Math.max(1, Math.min(limit, inlineThresholdRows));
    }

    // 저장본 page 의 "뒤에 더 있음" — 소스가 앞 행만 준 항목은 저장본 끝에서도 뒤에 행이 있다.
    private static boolean hasMoreAfter(ItemIndexEntry entry, int offset, int shown) {
        return (entry.more() && shown > 0) || (long) offset + shown < entry.rowCount();
    }

    /**
     * 창 밖을 문장으로 다시 읽은 page. 컬럼·행 수는 turn 의 것이다 — 라벨·표시 type 이 첫 page 와 같아야 한다.
     * <b>계약</b>: 권한 검사를 하지 않는다 — 호출자가 {@link #verifyRowsAccess} 를 먼저 부른다.
     *
     * @param more 다시 읽기가 page 끝에서 끊겼다 — 뒤에 행이 더 있다
     */
    @Transactional(readOnly = true)
    public Nl2sqlResultPageDto rereadPage(String workflowId, int index, int offset, int limit, List<Object[]> rows,
                                          boolean more) {
        Nl2sqlResult meta = nl2sqlResultRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        ItemIndexEntry entry = readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return Nl2sqlResultPageDto.builder()
                .workflowId(workflowId)
                .index(index)
                .offset(offset)
                .limit(limit)
                .rowCount(entry.rowCount())
                // 0행 page 에 "더 있음" 을 붙이면 offset 이 늘지 않아 다음 page 를 부르는 쪽이 멈추지 않는다.
                .hasMore(more && !rows.isEmpty())
                .createdAt(meta.getCreatedAt())
                .columns(readWireColumns(workflowId, index))
                .rows(rows)
                .requeriedAt(LocalDateTime.now())
                .build();
    }

    /** 그 항목의 응답 모양 컬럼(라벨·표시 type). */
    @Transactional(readOnly = true)
    public List<Nl2sqlSqlItem.Column> readWireColumns(String workflowId, int index) {
        return wireColumns(readColumns(workflowId, itemField(index, ITEM_COLUMNS)), readColumnMetadata(workflowId, index));
    }

    /** 요청 thread 의 신원이 아니라 인자로 묻는다 — 보고서는 여는 사람이 아니라 소유자의 turn 을 짚는다. */
    @Transactional(readOnly = true)
    public boolean isOwnedBy(String workflowId, String userId) {
        if (workflowId == null || workflowId.isBlank() || userId == null) return false;
        return nl2sqlResultRepository.findByWorkflowId(workflowId)
                .map(meta -> userId.equals(meta.getUserId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public Optional<String> ownerOf(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) return Optional.empty();
        return nl2sqlResultRepository.findByWorkflowId(workflowId).map(Nl2sqlResult::getUserId);
    }

    /** 그 사람이 지금 선 Universe 에서 답한 turn 인가 — 결과 파일 링크를 그 답의 Universe 사람에게만 열게. */
    public boolean answeredInUniverseOf(String workflowId, String userId) {
        return userId != null && turnUniverseResolver.answeredWhere(workflowId, userId);
    }

    /** 행 경로 권한 — 그 workflow 의 소유자 또는 운영자, 그리고 행이 남은 항목이어야 한다. 요청 thread 에서 부른다. */
    @Transactional(readOnly = true)
    public void verifyRowsAccess(String workflowId, int index) {
        Nl2sqlResult meta = nl2sqlResultRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        verifyAccess(meta);
        readItemIndexEntry(workflowId, index).filter(e -> e.rowCount() != null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /**
     * 그 항목의 행 전부를 열람자 판정으로 가려 page 단위로 흘린다 — 내려받기용. <b>계약</b>: 권한 검사를 하지 않는다 —
     * 호출자가 {@link #verifyRowsAccess} 를 먼저 부른다(흘리는 thread 에는 신원이 없다).
     *
     * @param header 첫 호출 — 컬럼
     * @param sink   page 마다 행 묶음
     */
    public void streamDisplayRows(String workflowId, int index, boolean operator,
                                  Consumer<List<Nl2sqlSqlItem.Column>> header, Consumer<List<Object[]>> sink) {
        streamRows(workflowId, index, columns -> displayPlan(workflowId, index, operator, columns), header, sink);
    }

    /**
     * {@link #streamDisplayRows} 의 Permit 로 연 판 — Hide from everyone 컬럼만 가린다. <b>계약</b>: {@link #getPageLifted} 와
     * 같다.
     */
    public void streamLiftedRows(String workflowId, int index,
                                 Consumer<List<Nl2sqlSqlItem.Column>> header, Consumer<List<Object[]>> sink) {
        streamRows(workflowId, index, columns -> recordPlan(workflowId, index, columns), header, sink);
    }

    private void streamRows(String workflowId, int index,
                            Function<List<ColumnHeader>, Map<Integer, MaskFormat>> planOf,
                            Consumer<List<Nl2sqlSqlItem.Column>> header, Consumer<List<Object[]>> sink) {
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        header.accept(wireColumns(columns, readColumnMetadata(workflowId, index)));
        Map<Integer, MaskFormat> plan = planOf.apply(columns);
        forEachRowPage(workflowId, index, exactDecimals(columns), rows -> sink.accept(plan == null ? rows
                : SensitiveMasker.applyPlan(new SqlResult(columns, rows), plan).rows()));
    }

    // 저장된 행은 앱 mapper 가 썼다 — 그대로 읽으면 DECIMAL 칸이 double 이 되어, 창 안에서 읽은 값이 힙의 결과·창 밖을
    // 다시 읽은 행과 다른 수가 된다(0.10 이 0.1, 열 번 더하면 1.00 이 아니다). 날짜는 그 소비자가 쓰던 글자 그대로 둔다.
    private StoredCells exactDecimals(List<ColumnHeader> columns) {
        return StoredCells.exactDecimals(objectMapper, columns);
    }

    private void forEachRowPage(String workflowId, int index, StoredCells cells, Consumer<List<Object[]>> sink) {
        final int pageSize = 1000;
        int page = 0;
        while (true) {
            List<Object[]> rows = readRows(workflowId, index, PageRequest.of(page, pageSize), cells);
            if (rows.isEmpty()) break;
            sink.accept(rows);
            if (rows.size() < pageSize) break;
            page++;
        }
    }

    private List<Object[]> readRows(String workflowId, int index, Pageable pageable, StoredCells cells) {
        int from = (int) Math.min(Integer.MAX_VALUE, pageable.getOffset());
        List<String> stored = rowStore.read(workflowId, index, from, pageable.getPageSize());
        if (stored.isEmpty() && !rowStore.hasRows(workflowId, index)) {
            return readLegacyRows(workflowId, index, pageable, cells);
        }
        List<Object[]> rows = new ArrayList<>(stored.size());
        for (int k = 0; k < stored.size(); k++) {
            rows.add(deserializeRowOrEmpty(stored.get(k), "row[" + (from + k) + "]", workflowId, index, cells));
        }
        return rows;
    }

    // 결과 행이 quvi_nl2sql_result_row 로 옮기기 전에 저장된 turn — 행은 옮기지 않았다. 그 행이 보관 정리로 다
    // 빠지면 이 길과 itemRowPrefix 를 걷는다.
    private List<Object[]> readLegacyRows(String workflowId, int index, Pageable pageable, StoredCells cells) {
        List<String> fieldNames = textStoreRepository.findFieldNamesWithPrefix(
                TextStoreEntityType.NL2SQL_RESULT.code(), workflowId, itemRowPrefix(index), pageable);
        if (fieldNames.isEmpty()) return new ArrayList<>();
        Map<String, String> rowJsons = textStoreService.readBatchMultiField(
                        TextStoreEntityType.NL2SQL_RESULT, List.of(workflowId), fieldNames)
                .getOrDefault(workflowId, Collections.emptyMap());
        List<Object[]> rows = new ArrayList<>(fieldNames.size());
        for (String fn : fieldNames) {
            rows.add(deserializeRowOrEmpty(rowJsons.get(fn), fn, workflowId, index, cells));
        }
        return rows;
    }

    /** 사람에게 나가는 행 — 가릴 것이 없던 turn 이면 원본 그대로. */
    private SqlResult displayRows(String workflowId, int index, boolean operator, SqlResult rows) {
        return SensitiveMasker.applyPlan(rows, displayPlan(workflowId, index, operator, rows.columns()));
    }

    private SqlResult recordRows(String workflowId, int index, SqlResult rows) {
        return SensitiveMasker.applyPlan(rows, recordPlan(workflowId, index, rows.columns()));
    }

    private Map<Integer, MaskFormat> recordPlan(String workflowId, int index, List<ColumnHeader> columns) {
        String planField = recordPlanField(workflowId, index);
        return planField == null ? null : readMaskPlan(workflowId, planField, columns);
    }

    /**
     * 그 항목에 이 열람자 판정이 Hide from everyone 말고도 가리는 컬럼이 있는가 — Permit 로 풀 수 있는 것이 있는가.
     * 표 page 가 가리는 판정과 같은 것을 읽는다.
     */
    public boolean masksBeyondRecord(String workflowId, int index, boolean operator) {
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        Map<Integer, MaskFormat> shown = displayPlan(workflowId, index, operator, columns);
        if (shown == null || shown.isEmpty()) {
            return false;
        }
        Map<Integer, MaskFormat> record = recordPlan(workflowId, index, columns);
        return record == null || !record.keySet().containsAll(shown.keySet());
    }

    /** null 이면 가릴 것이 없던 turn. */
    private Map<Integer, MaskFormat> displayPlan(String workflowId, int index, boolean operator,
                                                 List<ColumnHeader> columns) {
        String planField = displayPlanField(workflowId, index, operator);
        return planField == null ? null : readMaskPlan(workflowId, planField, columns);
    }

    /**
     * 열람자에게 낼 판정 field. 일반 사용자용은 운영자용에 {@code Hide from users} 컬럼을 더한 것이다 — 그래서
     * 사용자용으로 봉인된 turn 은 이 항목의 사용자용 판정이 없어도 운영자용으로 내려가지 않는다. 없는 field 를 가리키면
     * {@link #readMaskPlan} 이 전 컬럼을 가린다.
     */
    private String displayPlanField(String workflowId, int index, boolean operator) {
        // 운영자 화면용 판정은 at-rest 암호화 판정에 화면에서만 가리는 컬럼을 더한 것이다 — 운영자 화면용으로 봉인된
        // turn 은 그 판정이 없어도 암호화 판정으로 내려가지 않는다(내려가면 화면에서만 가리는 컬럼이 원본으로 나간다).
        Audience audience = Audience.of(operator);
        String field = itemField(index, audience.planField);
        if (isSealedFor(workflowId, audience)
                || textStoreService.exists(TextStoreEntityType.NL2SQL_RESULT, workflowId, field)) {
            return field;
        }
        return recordPlanField(workflowId, index);
    }

    /** Hide from everyone 판정 field — null 이면 그 항목은 원본으로 저장됐다. */
    private String recordPlanField(String workflowId, int index) {
        return isItemSealed(workflowId, index) ? itemField(index, ITEM_MASK_PLAN) : null;
    }

    /**
     * 이 turn 이 그 열람자 출구용으로 봉인됐는가 — 봉인 표시, 또는 그 열람자용 답변본이 있다(답변본을 적는 확정은 판정도 같이
     * 적는다). 표시는 항목을 적는 자리에서 먼저 서므로 확정이 돌지 못한 turn 도 잡는다. 운영자 화면용 표시가 생기기 전의 turn 은
     * at-rest 암호화 판정으로 읽는다.
     */
    private boolean isSealedFor(String workflowId, Audience audience) {
        boolean marked = audience == Audience.OPERATORS
                ? nl2sqlResultRepository.existsByWorkflowIdAndSealedForOperatorsTrue(workflowId)
                : nl2sqlResultRepository.existsByWorkflowIdAndSealedForUsersTrue(workflowId);
        return marked || oldSeals.markedInOldPlace(workflowId, audience.oldSealedField)
                || textStoreService.exists(TextStoreEntityType.NL2SQL_RESULT, workflowId, audience.answerField);
    }

    /**
     * 이 결과를 그 열람자에게 낼 때의 컬럼 판정 — 같은 결과를 다른 자리(eval 결과)에 옮겨 적는 쪽이
     * <b>같은 판정</b>으로 가리게 하는 창구다. 가릴 것이 없던 turn 이면 빈 맵.
     */
    public Map<Integer, MaskFormat> readDisplayPlan(String workflowId, int index, boolean operator) {
        if (workflowId == null || workflowId.isBlank()) return Map.of();
        Map<Integer, MaskFormat> plan = displayPlan(workflowId, index, operator,
                readColumns(workflowId, itemField(index, ITEM_COLUMNS)));
        return plan == null ? Map.of() : plan;
    }

    /**
     * 원본 예외를 받은 열람자의 답변 — 원본(암호화돼 있으면 연 것), 원본을 읽을 수 없으면 그 열람자 역할의 기본 판정 답변본.
     *
     * <p><b>계약</b>: {@code operator} 는 예외가 아니라 열람자 역할의 기본 판정이다({@code MaskingView.defaultOf}).
     */
    public String readOriginalAnswer(String workflowId, boolean operator) {
        String stored = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, FIELD_FINAL_ANSWER);
        String answer = stored == null ? null : storedValueCipher.open(stored);
        return answer != null ? answer : readDisplayAnswer(workflowId, operator);
    }

    /** turn 의 답변 문장 — 열람자 판정으로 가린 것. */
    public String readDisplayAnswer(String workflowId, boolean operator) {
        Audience audience = Audience.of(operator);
        if (textStoreService.exists(TextStoreEntityType.NL2SQL_RESULT, workflowId, audience.answerField)) {
            return textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, audience.answerField);
        }
        // 그 열람자용으로 봉인된 turn 에 그 답변본이 없다 — 남은 답변본에는 그 열람자에게만 가리는 값이 원본으로 있다(운영자 화면용이면
        // 화면에서만 가리는 값, 사용자용이면 운영자용 답변본에 남은 사용자에게만 가리는 값).
        if (isSealedFor(workflowId, audience)) {
            return withheldAnswer(workflowId);
        }
        return readRecordAnswer(workflowId);
    }

    /** Trace 가 운영자에게 내는 답변 — Hide from everyone 값만 가린 것. 화면에서만 가리는 값은 원본이다. */
    public String readRecordAnswer(String workflowId) {
        if (isResultSealed(workflowId)) {
            return displayOrRestoreFailed(workflowId);
        }
        // at-rest 암호화하지 않은 turn 도 답변본이 있으면 그것이다 — 재생한 조건값처럼 닿음 없이 가린 값이 원본에 남아 있다.
        String display = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                FIELD_FINAL_ANSWER_DISPLAY);
        if (display != null) {
            return display;
        }
        String answer = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, FIELD_FINAL_ANSWER);
        // 표시 없이 암호화된 답변은 원본을 내지 않는다 — 항목 행과 같은 fail-closed.
        return SecretCipher.isMarked(answer) ? displayOrRestoreFailed(workflowId) : answer;
    }

    private String displayOrRestoreFailed(String workflowId) {
        String display = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                FIELD_FINAL_ANSWER_DISPLAY);
        // 가린 답변본이 없는 고아 turn 은 마커가 실패 turn 화면에 그대로 보여도 감수한다 — 원본을 내는 것보다 낫다.
        return display != null ? display : withheldAnswer(workflowId);
    }

    // 가린 답변본이 없는 봉인 turn — 답변 자체가 비었으면 낼 원본이 없으니 빈 답이다. 빈 문장은 저장소에 행이 남지 않아, 행으로만
    // 재면 글 없이 행으로만 답한 정상 turn(데이터 turn 의 흔한 모양)이 고아로 읽혀 복원 실패 마커가 선다.
    private String withheldAnswer(String workflowId) {
        return textStoreService.exists(TextStoreEntityType.NL2SQL_RESULT, workflowId, FIELD_FINAL_ANSWER)
                ? SensitiveMasker.RESTORE_FAILED_MARKER : "";
    }

    /**
     * 그 항목의 앞부분 표본 + 전체 행 수(내부 호출용 — 접근검사 없음). 결과가 없으면 빈 표본 — 호출자는
     * non-fatal 로 다룬다.
     */
    @Transactional(readOnly = true)
    public ResultPreview readPreview(String workflowId, int index, int maxRows) {
        if (workflowId == null || workflowId.isBlank() || maxRows <= 0) {
            return ResultPreview.EMPTY;
        }
        Integer rowCount = readItemIndexEntry(workflowId, index).map(ItemIndexEntry::rowCount).orElse(null);
        List<ColumnHeader> headers = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        List<String> columns = new ArrayList<>();
        for (ColumnHeader h : headers) {
            columns.add(h.name());
        }
        return new ResultPreview(columns, rowCount,
                readRows(workflowId, index, PageRequest.of(0, maxRows), exactDecimals(headers)));
    }

    /**
     * {@link #readPreview} 의 가린 판 — 그 turn 밖에서 표본을 LLM 프롬프트에 싣는 소비자(저장 질의 제목의 발화 재작성 등)용.
     * 다음 turn 재생과 같은 판정이다: 그 항목이 남긴 라인리지와 {@code catalog} 가 주는 <b>지금의</b> Masking.
     *
     * <p><b>계약</b>: {@code catalog} 는 가릴 표본이 있을 때만 부른다 — 문서 함수의 결과는 판정하지 않고 원본이다.
     * null 을 주면 가릴 컬럼이 없는 것이라 원본이고, 던지면 그대로 전파한다 — 호출자는 표본을 버린다(fail-closed).
     */
    @Transactional(readOnly = true)
    public ResultPreview readMaskedPreview(String workflowId, int index, int maxRows,
            Supplier<SensitiveMasker.Catalog> catalog) {
        ResultPreview preview = readPreview(workflowId, index, maxRows);
        if (preview.rows() == null || preview.rows().isEmpty()) {
            return preview;
        }
        // 문서 함수의 결과는 컬럼 이름이나 검색어로 가리지 않는다 — 다음 turn 재생·저장 판정·화면과 같은 기준이다.
        if (readItemIndexEntry(workflowId, index).map(ItemIndexEntry::documentIndex).orElse(false)) {
            return preview;
        }
        // 봉인 항목의 적을 때 판정으로 가리지 않는다 — 그 판정은 그 뒤에 켜진 컬럼도, 봉인되지 않은 항목도 모른다.
        SensitiveMasker.Catalog current = catalog.get();
        if (current == null) {
            return preview;
        }
        List<ColumnHeader> headers = new ArrayList<>(preview.columns().size());
        for (String name : preview.columns()) {
            headers.add(new ColumnHeader(name, ColumnType.OTHER));
        }
        SqlResult masked = SensitiveMasker.mask(current, readExecutableSql(workflowId, index),
                readLineage(workflowId, index), readReach(workflowId, index),
                new SqlResult(headers, preview.rows())).result();
        return new ResultPreview(preview.columns(), preview.rowCount(), masked.rows());
    }

    public record ResultPreview(List<String> columns, Integer rowCount, List<Object[]> rows) {

        public static final ResultPreview EMPTY = new ResultPreview(List.of(), null, List.of());
    }

    /**
     * 그 항목의 행 전부를 캐리어로(내부 호출용 — 접근검사 없음). 전량 비교가 목적인 소비자(eval 등)용이라 전량
     * 힙 적재다. 외부(클라이언트)는 행 경로로.
     */
    @Transactional(readOnly = true)
    public SqlResult readAllRows(String workflowId, int index) {
        List<Object[]> rows = new ArrayList<>();
        if (workflowId == null || workflowId.isBlank()) {
            return new SqlResult(List.of(), rows);
        }
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        forEachRowPage(workflowId, index, exactDecimals(columns), rows::addAll);
        return new SqlResult(columns, rows);
    }

    /**
     * {@link #readAllRows(String, int)} 와 같되 칸마다 저장할 때 든 값으로 되살린다({@link StoredCells}) — 채점처럼 칸의
     * 타입과 글자를 견주는 소비자용. 힙의 결과로 받은 같은 항목과 같은 칸이 된다. 예외: Timestamp 의 초 아래 자리는 저장
     * 때 이미 잘려 0 이다.
     *
     * @param rows 행을 붙일 목록 — 돌려주는 결과의 행이 이 목록이다
     */
    @Transactional(readOnly = true)
    public SqlResult readAllRowsAsWritten(String workflowId, int index, List<Object[]> rows) {
        if (workflowId == null || workflowId.isBlank()) {
            return new SqlResult(List.of(), rows);
        }
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        StoredCells cells = StoredCells.asWritten(objectMapper, columns);
        forEachRowPage(workflowId, index, cells, page -> {
            for (Object[] row : page) rows.add(row);
        });
        return new SqlResult(columns, rows);
    }

    /**
     * 저장된 행의 한 구간을 캐리어로(내부 호출용 — 접근검사·가림 없음). 항목 색인을 거치지 않으므로 turn 이 도는
     * 중에도 읽힌다. 창 밖 구간은 빈 행이다 — 저장소에 없다.
     */
    @Transactional(readOnly = true)
    public SqlResult readStoredRows(String workflowId, int index, int offset, int limit) {
        if (workflowId == null || workflowId.isBlank() || limit <= 0) {
            return SqlResult.empty(List.of());
        }
        List<ColumnHeader> columns = readColumns(workflowId, itemField(index, ITEM_COLUMNS));
        return new SqlResult(columns, readRows(workflowId, index, new OffsetLimit(Math.max(0, offset), limit),
                exactDecimals(columns)));
    }

    /** 그 항목의 라인리지. <b>계약</b>: 없거나 못 읽으면 빈 맵 — 호출자는 fail-closed 로 가린다. */
    public Map<String, String> readLineage(String workflowId, int index) {
        if (workflowId == null || workflowId.isBlank()) return Map.of();
        return parseLineage(textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                itemField(index, ITEM_LINEAGE)), workflowId);
    }

    /** 그 항목이 라인리지와 함께 남긴 조립의 닿음 재료({@link SensitiveMasker#reachNames}). 조립이 아니거나 없으면 null. */
    public String readReach(String workflowId, int index) {
        if (workflowId == null || workflowId.isBlank()) return null;
        return textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, itemField(index, ITEM_REACH));
    }

    private Map<String, String> parseLineage(String json, String workflowId) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, String>>() {});
        } catch (JsonProcessingException e) {
            log.warn("lineage 역직렬화 실패 (빈 라인리지로 가린다) - workflowId={}, msg={}", workflowId, e.getMessage());
            return Map.of();
        }
    }

    public List<ColumnMetadata> readColumnMetadata(String workflowId, int index) {
        return deserializeColumnMetadata(textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId,
                itemField(index, ITEM_COLUMN_METADATA)), workflowId);
    }

    /**
     * 다음 turn 재생 재료 — 성공 항목 하나. 행은 앞부분 표본.
     *
     * @param reach 조립 결과가 라인리지와 함께 남긴 닿음 재료 — 표본을 다시 판정할 때 {@code lineage} 와 함께 쓴다. 없으면 null
     */
    public record ReplayItem(int index, String generatedSql, String executableSql, List<String> columns,
                             Integer rowCount, List<Object[]> rows, Map<String, String> lineage,
                             boolean documentIndex, Map<String, Object> loadArgs, String loadedTable, String reach) {
    }

    /**
     * 그 turn 의 성공 항목 전부(문서 함수 조회 포함)를 번호순으로 — 표본 행까지 workflow 단위로 묶어 읽는다.
     * 옛 turn(항목 색인 없음)은 빈 목록이다.
     */
    @Transactional(readOnly = true)
    public List<ReplayItem> readReplayItems(String workflowId, int maxRows) {
        List<ItemIndexEntry> index = readItemIndex(workflowId);
        List<ItemIndexEntry> ok = index.stream().filter(ItemIndexEntry::ok).toList();
        if (ok.isEmpty()) return List.of();
        List<String> names = new ArrayList<>();
        for (ItemIndexEntry e : ok) {
            names.add(itemField(e.i(), ITEM_SQL));
            names.add(itemField(e.i(), ITEM_GENERATED_SQL));
            names.add(itemField(e.i(), ITEM_COLUMNS));
            names.add(itemField(e.i(), ITEM_LINEAGE));
            names.add(itemField(e.i(), ITEM_REACH));
            names.add(itemField(e.i(), ITEM_META));
        }
        Map<String, String> values = textStoreService.readBatchMultiField(
                TextStoreEntityType.NL2SQL_RESULT, List.of(workflowId), names)
                .getOrDefault(workflowId, Map.of());
        List<ReplayItem> out = new ArrayList<>();
        for (ItemIndexEntry e : ok) {
            List<ColumnHeader> headers = deserializeColumns(values.get(itemField(e.i(), ITEM_COLUMNS)), workflowId);
            List<String> columns = new ArrayList<>();
            for (ColumnHeader h : headers) {
                columns.add(h.name());
            }
            List<Object[]> rows = maxRows > 0 && e.rowCount() != null && e.rowCount() > 0
                    ? readRows(workflowId, e.i(), PageRequest.of(0, maxRows), exactDecimals(headers))
                    : new ArrayList<>();
            ItemMeta meta = parseMeta(values.get(itemField(e.i(), ITEM_META)), workflowId);
            out.add(new ReplayItem(e.i(), values.get(itemField(e.i(), ITEM_GENERATED_SQL)),
                    values.get(itemField(e.i(), ITEM_SQL)), columns, e.rowCount(), rows,
                    parseLineage(values.get(itemField(e.i(), ITEM_LINEAGE)), workflowId), e.documentIndex(),
                    meta == null ? null : meta.loadArgs(), meta == null ? null : meta.loadedTable(),
                    values.get(itemField(e.i(), ITEM_REACH))));
        }
        return out;
    }

    /**
     * 이 turn 의 저장물을 at-rest 암호화했는가 — 같은 결과를 다른 자리(eval 결과)에 옮겨 적는 쪽이 <b>같은
     * 기준</b>을 따르게 하는 창구다.
     */
    public boolean isResultSealed(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) return false;
        return nl2sqlResultRepository.existsByWorkflowIdAndSealedTrue(workflowId)
                || oldSeals.markedInOldPlace(workflowId, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD);
    }

    /**
     * 그 항목의 행이 at-rest 암호화됐는가. {@code sealed} 표시가 없어도 맨 앞 행이 봉투면 암호화된 항목이다 —
     * 표시를 세우기 전에 확정된 고아 turn 의 행이 복호화된 채 나가지 않게 읽는 쪽이 닫는다. 판정은 항목마다다:
     * 민감 컬럼에 닿기 전에 적힌 앞 항목은 평문일 수 있다.
     *
     * <p>조회가 실패하면 암호화된 것으로 본다(fail-closed).
     */
    public boolean isItemSealed(String workflowId, int index) {
        if (isResultSealed(workflowId)) return true;
        if (workflowId == null || workflowId.isBlank()) return false;
        // 키가 없으면 봉투를 풀지 못해 읽는 쪽이 빈 행으로 degrade 한다 — 가릴 원본이 나갈 길이 없어 조회를 치르지 않는다.
        if (!storedValueCipher.keyPresent()) return false;
        try {
            return rowStore.startsSealed(workflowId, index)
                    || !rowStore.hasRows(workflowId, index) && legacyRowsSealed(workflowId, index);
        } catch (RuntimeException e) {
            log.warn("항목 첫 행 조회 실패 (암호화된 것으로 본다) - workflowId={}, index={}, msg={}",
                    workflowId, index, e.getMessage());
            return true;
        }
    }

    // 행이 아직 옛 자리(text_store)에 있는 항목은 readRows 가 그리로 내려가니 판정도 거기서 본다. 행 수가 남았는데
    // 맨 앞 행을 어디서도 찾지 못하면 확인할 수 없는 것이라 암호화된 것으로 본다.
    private boolean legacyRowsSealed(String workflowId, int index) {
        List<String> first = textStoreRepository.findFieldNamesWithPrefix(TextStoreEntityType.NL2SQL_RESULT.code(),
                workflowId, itemRowPrefix(index), PageRequest.of(0, 1));
        if (first.isEmpty()) {
            Integer rowCount = readItemIndexEntry(workflowId, index).map(ItemIndexEntry::rowCount).orElse(null);
            return rowCount != null && rowCount > 0;
        }
        return SecretCipher.isMarked(textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, first.get(0)));
    }

    /**
     * <b>계약</b>: 각 항목의 {@code toolResponse} 는 항상 null 이고, 목록은 잘렸을 수 있다({@link #putToolHistory}).
     */
    public List<ToolHistoryEntry> readToolHistory(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) return List.of();
        String json = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, FIELD_TOOL_HISTORY);
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<ToolHistoryEntry>>() {});
        } catch (JsonProcessingException e) {
            log.warn("toolHistory 역직렬화 실패 - workflowId={}, msg={}", workflowId, e.getMessage());
            return List.of();
        }
    }

    // ===== 내부 =====

    public static List<Nl2sqlSqlItem.Column> wireColumns(List<ColumnHeader> header, List<ColumnMetadata> metadata) {
        List<Nl2sqlSqlItem.Column> out = new ArrayList<>();
        if (header == null || header.isEmpty()) {
            if (metadata != null) {
                for (ColumnMetadata m : metadata) {
                    out.add(new Nl2sqlSqlItem.Column(m.getColumn(), m.getLabel(), m.getType(), m.getPhysicalType(),
                            m.getMask(), m.getMaskPolicy()));
                }
            }
            return out;
        }
        for (int c = 0; c < header.size(); c++) {
            ColumnHeader h = header.get(c);
            ColumnMetadata m = metadataFor(metadata, h.name(), c);
            out.add(new Nl2sqlSqlItem.Column(h.name(), m == null ? null : m.getLabel(),
                    m == null ? null : m.getType(), h.type() != null ? h.type().name() : null,
                    m == null ? null : m.getMask(), m == null ? null : m.getMaskPolicy()));
        }
        return out;
    }

    private static ColumnMetadata metadataFor(List<ColumnMetadata> metadata, String name, int position) {
        if (metadata == null) return null;
        if (position < metadata.size() && metadata.get(position) != null
                && name != null && name.equals(metadata.get(position).getColumn())) {
            return metadata.get(position);
        }
        for (ColumnMetadata m : metadata) {
            if (m != null && name != null && name.equalsIgnoreCase(m.getColumn())) return m;
        }
        return null;
    }

    // 결과 행 저장소는 text 만 담는다 — byte[] 를 그대로 넘기면 JSON writer 가 base64 로 부어 넣는다.
    // 미리보기·내보내기와 같은 크기 표시로 바꾼다.
    private static Object[] withoutBinary(Object[] row) {
        if (row == null) return null;
        Object[] out = null;
        for (int c = 0; c < row.length; c++) {
            if (row[c] instanceof byte[] bytes) {
                if (out == null) out = row.clone();
                out[c] = "<binary " + bytes.length + " bytes>";
            }
        }
        return out == null ? row : out;
    }

    // 열·행은 본문이다 — 빈 값으로 대체하면 행 수만 세어지고 값 없는 행이 page·재생 표본에 섞이므로 저장을 실패시킨다.
    private String serializeRequired(Object value, String fieldHint) {
        if (value == null) return "";
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("결과 저장 직렬화 실패 - field=" + fieldHint, e);
        }
    }

    private String serializeOrEmpty(Object value, String fieldHint) {
        if (value == null) return "";
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("결과 저장 직렬화 실패 - field={}, msg={}", fieldHint, e.getMessage());
            return "";
        }
    }

    /**
     * <b>계약</b>: 상한을 넘으면 조용히 줄인다 — 먼저 오래된 항목의 reasoning 을 버리고, 그래도 넘으면 오래된
     * 항목 자체를 버린다. 읽는 쪽은 이 목록이 그 turn 의 전부라고 가정하면 안 된다.
     */
    private void putToolHistory(String workflowId, Map<String, String> fields, List<ToolHistoryEntry> toolHistory) {
        if (toolHistory == null || toolHistory.isEmpty()) return;

        List<ToolHistoryEntry> kept = new ArrayList<>();
        for (ToolHistoryEntry entry : toolHistory) {
            if (entry == null || entry.getToolCall() == null || entry.getToolCall().isBlank()) continue;
            // reasoning 은 방금 본 결과를 인용하고 toolCall 은 그 값을 조건에 옮겨 적는다 — 결과 행을 at-rest
            // 암호화해도 여기로 샌다. 치환은 자르기 전에 한다(자른 뒤에는 낱말 경계에 맞지 않아 안 걸린다).
            String reasoning = maskedValueRegistry.redact(workflowId, entry.getReasoning());
            String toolCall = maskedValueRegistry.redact(workflowId, entry.getToolCall());
            kept.add(new ToolHistoryEntry(reasoning == null ? null : Strings.clip(reasoning, TOOL_HISTORY_REASONING_MAX), toolCall, null));
        }
        if (kept.isEmpty()) return;

        String json = serializeOrEmpty(kept, FIELD_TOOL_HISTORY);
        for (int k = 0; k < kept.size() && json.length() > TOOL_HISTORY_TOTAL_MAX; k++) {
            kept.get(k).setReasoning(null);
            json = serializeOrEmpty(kept, FIELD_TOOL_HISTORY);
        }
        while (kept.size() > 1 && json.length() > TOOL_HISTORY_TOTAL_MAX) {
            kept.remove(0);
            json = serializeOrEmpty(kept, FIELD_TOOL_HISTORY);
        }
        if (json.isBlank() || json.length() > TOOL_HISTORY_TOTAL_MAX) return;
        fields.put(FIELD_TOOL_HISTORY, json);
    }

    /** at-rest 암호화된 결과의 컬럼 판정. <b>못 읽으면 전 컬럼을 가린다</b>. */
    private Map<Integer, MaskFormat> readMaskPlan(String workflowId, String planField, List<ColumnHeader> columns) {
        String json = textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, planField);
        if (json != null && !json.isBlank()) {
            try {
                Map<Integer, MaskFormat> plan = new LinkedHashMap<>();
                objectMapper.readValue(json, new TypeReference<Map<String, String>>() {})
                        .forEach((idx, format) -> plan.put(Integer.valueOf(idx), MaskFormat.of(format)));
                return plan;
            } catch (JsonProcessingException | NumberFormatException e) {
                log.warn("maskPlan 역직렬화 실패 (전 컬럼을 가린다) - workflowId={}, msg={}", workflowId, e.getMessage());
            }
        }
        Map<Integer, MaskFormat> all = new LinkedHashMap<>();
        for (int c = 0; c < columns.size(); c++) {
            all.put(c, MaskFormat.FULL);
        }
        return all;
    }

    private List<ColumnHeader> readColumns(String workflowId, String columnsField) {
        return deserializeColumns(textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, workflowId, columnsField),
                workflowId);
    }

    /**
     * positional 행(Object[] JSON) 역직렬화 — 칸의 타입은 {@code cells} 가 정한다. 복호 실패(키
     * 불일치)는 빈 행이 아니라 전 컬럼이 {@link WorkflowTraceReader#UNREADABLE} 인 행이다 — 빈 행은 "기록이 없다" 로 읽힌다.
     */
    private Object[] deserializeRowOrEmpty(String stored, String fieldHint, String workflowId, int index,
                                           StoredCells cells) {
        // 행을 읽는 입구가 여럿이라 at-rest 암호화 해제를 여기 하나에 둔다.
        String json = storedValueCipher.open(stored);
        if (json == null && stored != null) {
            Object[] unreadable = new Object[Math.max(1, readColumns(workflowId, itemField(index, ITEM_COLUMNS)).size())];
            Arrays.fill(unreadable, WorkflowTraceReader.UNREADABLE);
            return unreadable;
        }
        if (json == null || json.isBlank()) return new Object[0];
        try {
            return cells.read(json);
        } catch (JsonProcessingException e) {
            log.warn("결과 조회 row 역직렬화 실패 - field={}, msg={}", fieldHint, e.getMessage());
            return new Object[0];
        }
    }

    private List<ColumnHeader> deserializeColumns(String json, String workflowId) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<List<ColumnHeader>>() {});
        } catch (JsonProcessingException e) {
            log.warn("결과 조회 columns(헤더) 역직렬화 실패 - workflowId={}, msg={}", workflowId, e.getMessage());
            return Collections.emptyList();
        }
    }

    private List<ColumnMetadata> deserializeColumnMetadata(String json, String workflowId) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<List<ColumnMetadata>>() {});
        } catch (JsonProcessingException e) {
            log.warn("결과 조회 columnMetadata 역직렬화 실패 - workflowId={}, msg={}", workflowId, e.getMessage());
            return Collections.emptyList();
        }
    }

    // turn 의 산출물도 turn 을 여는 자리다 — 여기서 따로 풀면 Trace 에서 막힌 turn 이 행으로 열린다. 물은 사람도 결과 기록이
    // 아니라 turn 의 것으로 잰다.
    private void verifyAccess(Nl2sqlResult meta) {
        turnAccess.requireVisible(meta.getWorkflowId(), AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles());
    }

    /** 페이지 번호가 아니라 임의 offset 을 그대로 setFirstResult 로 넘기는 Pageable. */
    private record OffsetLimit(long offset, int limit) implements Pageable {

        @Override
        public int getPageNumber() {
            return (int) (offset / limit);
        }

        @Override
        public int getPageSize() {
            return limit;
        }

        @Override
        public long getOffset() {
            return offset;
        }

        @Override
        public Sort getSort() {
            return Sort.unsorted();
        }

        @Override
        public Pageable next() {
            return new OffsetLimit(offset + limit, limit);
        }

        @Override
        public Pageable previousOrFirst() {
            return hasPrevious() ? new OffsetLimit(Math.max(0, offset - limit), limit) : first();
        }

        @Override
        public Pageable first() {
            return new OffsetLimit(0, limit);
        }

        @Override
        public Pageable withPage(int pageNumber) {
            return new OffsetLimit((long) pageNumber * limit, limit);
        }

        @Override
        public boolean hasPrevious() {
            return offset > 0;
        }
    }
}
