package com.daquv.quvi.migration.boot;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * text_store(SUGGESTION) 에 목록이 있는 turn 을 {@code quvi_suggestion_turn} 행으로 한 번 적는다 — 큐 읽기가 더는 text_store 를
 * Universe 접두로 훑지 않고 그 표로 찾는다. 목록 본문은 그 자리에 남는다. 다 적으면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>옛 큐 도장(entityId = universeId, "QUEUE_STAMP")은 옮기지 않고 지운다 — 도장은 "그 뒤 바뀐 것이 있나" 만 묻는 표이고, 도장이
 * 없는 큐는 담아 두지 않고 매번 읽을 뿐이다. 다음 쓰기가 새 자리에 찍는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SuggestionTurnTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "suggestion-turn-table";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_STAMP_FIELD = "QUEUE_STAMP";

    private static final int PAGE = 500;
    // 어떤 entity_id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 "> :after" 가 아무것도 고르지 않는다.
    private static final String BEFORE_ANY_ID = " ";
    private static final int WORKFLOW_ID_MAX_BYTES = 255;

    private final TextStoreService textStoreService;
    private final SuggestionTurnRepository turnRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[SuggestionTurnTable] Suggestion 목록이 있는 turn {}개를 표에 적음", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 적지 못한 turn 의 Suggestion 은 큐에 보이지 않는다.
            log.error("[SuggestionTurnTable] 적지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 적은 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        Set<String> entityIds = new LinkedHashSet<>();
        for (Suggestion.Source source : Suggestion.Source.values()) {
            String after = BEFORE_ANY_ID;
            while (true) {
                List<String> page = textStoreService.listEntityIdsWithField(
                        TextStoreEntityType.SUGGESTION, source.name(), after, PAGE);
                entityIds.addAll(page);
                if (page.size() < PAGE) break;
                after = page.get(page.size() - 1);
            }
        }
        int moved = 0;
        for (String entityId : entityIds) {
            int colon = entityId.indexOf(':');
            Long universeId = colon < 0 ? null : parseLong(entityId.substring(0, colon));
            String workflowId = colon < 0 ? "" : entityId.substring(colon + 1);
            if (universeId == null || workflowId.isEmpty()) {
                continue;
            }
            if (Utf8Text.exceedsBytes(workflowId, WORKFLOW_ID_MAX_BYTES)) {
                log.warn("[SuggestionTurnTable] {} 의 turn id 가 {} byte 를 넘어 적지 않는다", entityId, WORKFLOW_ID_MAX_BYTES);
                continue;
            }
            if (!turnRepository.existsByUniverseIdAndWorkflowId(universeId, workflowId)) {
                turnRepository.insert(universeId, workflowId);
                moved++;
            }
        }
        for (String stampKey : textStoreService.readAllByField(TextStoreEntityType.SUGGESTION, LEGACY_STAMP_FIELD).keySet()) {
            textStoreService.deleteByField(TextStoreEntityType.SUGGESTION, stampKey, LEGACY_STAMP_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String raw) {
        try {
            return Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
