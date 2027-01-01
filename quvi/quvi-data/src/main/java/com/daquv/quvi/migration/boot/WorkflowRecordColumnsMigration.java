package com.daquv.quvi.migration.boot;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.AskDataStore;
import com.daquv.quvi.service.workflow.WorkflowSignalRecorder;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * turn 의 실패 사유·AskData 종단 기록·재검토 표식을 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다.
 * 칸마다 한 쪽씩 커밋한다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않고
 * 지운다 — 옛 코드도 그 값을 화면에 내지 못했다. 표식은 새 코드가 쓰는 규칙 그대로 잇는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowRecordColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-record-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 값이라 바꾸지 않는다.
    static final String FAILURE_FIELD = "failure";
    static final String ASK_DATA_RECORD_FIELD = "askDataRecord";
    static final String SIGNALS_FIELD = "signals";

    private static final TextStoreEntityType TYPE = TextStoreEntityType.WORKFLOW;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 workflowId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final WorkflowRepository workflowRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[WorkflowRecordColumns] turn 의 실패 사유·AskData 기록·표식 {}개를 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 옮긴 쪽은 옛 칸이 지워졌고, 비어 있는 컬럼만 채우므로 다시 돌아도 같다.
            log.error("[WorkflowRecordColumns] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    int migrate() {
        int moved = move(FAILURE_FIELD, this::fillFailure);
        moved += move(ASK_DATA_RECORD_FIELD, this::fillAskData);
        moved += move(SIGNALS_FIELD, this::fillSignals);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private int move(String field, BiFunction<String, String, Integer> fill) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, field, after, PAGE);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer page = tx.execute(s -> {
                int n = 0;
                for (Map.Entry<String, String> e : textStoreService.readBatch(TYPE, ids, field).entrySet()) {
                    if (e.getValue() != null && !e.getValue().isBlank()) {
                        n += fill.apply(e.getKey(), e.getValue());
                    }
                }
                textStoreRepository.deleteByEntityTypeAndEntityIdInAndFieldName(TYPE.code(), ids, field);
                return n;
            });
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
    }

    private int fillFailure(String workflowId, String raw) {
        WorkflowFailure failure = WorkflowFailure.parse(raw);
        if (failure == null) {
            return 0;
        }
        return workflowRepository.fillFailure(workflowId,
                Utf8Text.truncateToBytes(failure.category(), Workflow.FAILURE_CATEGORY_MAX_BYTES),
                Utf8Text.truncateToBytes(failure.message(), Workflow.FAILURE_MESSAGE_MAX_BYTES),
                Utf8Text.truncateToBytes(failure.errorId(), Workflow.FAILURE_ERROR_ID_MAX_BYTES));
    }

    // 옛 기록은 {"state","timestamp","message","userResponse","errorCode"} JSON 이다. 상태가 없으면 기록으로 읽히지 않았다.
    private int fillAskData(String workflowId, String raw) {
        JsonNode record = readTree(raw);
        String state = text(record, "state");
        if (state == null) {
            return 0;
        }
        JsonNode userResponse = record.path("userResponse");
        return workflowRepository.fillAskData(workflowId,
                Utf8Text.truncateToBytes(state, Workflow.ASK_DATA_STATE_MAX_BYTES),
                AskDataStore.recordedAt(text(record, "timestamp")),
                Utf8Text.truncateToBytes(text(record, "message"), Workflow.ASK_DATA_MESSAGE_MAX_BYTES),
                userResponse.isBoolean() ? userResponse.booleanValue() : null,
                Utf8Text.truncateToBytes(text(record, "errorCode"), Workflow.ASK_DATA_ERROR_CODE_MAX_BYTES));
    }

    private int fillSignals(String workflowId, String raw) {
        String signals = WorkflowSignalRecorder.joined(Arrays.stream(raw.split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList());
        return signals == null ? 0 : workflowRepository.fillSignals(workflowId, signals);
    }

    private static JsonNode readTree(String raw) {
        try {
            return JsonMappers.DEFAULT.readTree(raw);
        } catch (Exception e) {
            return JsonMappers.DEFAULT.missingNode();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }
}
