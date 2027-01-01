package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SupportCallLinkRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.SupportCallRecorder;
import com.daquv.quvi.service.workflow.SupportCallRecorder.Relation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Support Call 이 대상으로 한 turn 을 text_store(WORKFLOW) 의 두 칸 — 호출 쪽 {@value #LEGACY_SUBJECT_FIELD} 칸(정본)과 대상 쪽
 * {@value #LEGACY_INDEX_PREFIX} 색인 칸 — 에서 호출마다의 행으로 한 번 옮기고 두 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤
 * 기동은 아무것도 읽지 않는다.
 *
 * <p>정본만 읽는다 — 옛 코드도 정본이 같은 대상을 가리킬 때만 색인을 인정했다. 이미 행이 있으면 덮지 않는다(새 코드가 먼저 쓴
 * 값이다). 읽을 수 없던 정본은 옛 코드도 없는 것으로 읽었으므로 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SupportCallLinkTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "support-call-link-table";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_SUBJECT_FIELD = "supportOf";
    static final String LEGACY_INDEX_PREFIX = "supportCall:";
    // 옛 색인 칸 이름은 호출 id 에서 하이픈을 뺀 앞 18자다 — field_name 폭에 맞춘 것이었다.
    private static final int LEGACY_INDEX_KEY_LENGTH = 18;

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 workflowId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final SupportCallLinkRepository linkRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            if (moved > 0) {
                log.info("[SupportCallLinkTable] Support Call {}개의 대상 turn 을 표로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 행과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[SupportCallLinkTable] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 호출 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(
                    TextStoreEntityType.WORKFLOW, LEGACY_SUBJECT_FIELD, after, PAGE);
            if (ids.isEmpty()) {
                break;
            }
            Integer page = tx.execute(s -> movePage(ids));
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private int movePage(List<String> callIds) {
        Map<String, String> bodies = textStoreService.readBatch(TextStoreEntityType.WORKFLOW, callIds,
                LEGACY_SUBJECT_FIELD);
        int moved = 0;
        for (String callId : callIds) {
            String[] lines = bodies.getOrDefault(callId, "").split("\n", -1);
            String subjectId = lines[0].strip();
            Relation relation = lines.length > 1 ? SupportCallRecorder.relationOf(lines[1]) : null;
            if (!subjectId.isEmpty()) {
                String indexKey = legacyIndexKey(callId);
                if (indexKey != null) {
                    textStoreService.deleteByField(TextStoreEntityType.WORKFLOW, subjectId, indexKey);
                }
                if (relation != null && !subjectId.equals(callId)
                        && linkRepository.findByCallWorkflowId(callId).isEmpty()) {
                    linkRepository.insert(callId, subjectId, relation.name());
                    moved++;
                }
            }
            textStoreService.deleteByField(TextStoreEntityType.WORKFLOW, callId, LEGACY_SUBJECT_FIELD);
        }
        return moved;
    }

    static String legacyIndexKey(String callWorkflowId) {
        String hex = callWorkflowId.replace("-", "");
        return hex.length() < LEGACY_INDEX_KEY_LENGTH ? null
                : LEGACY_INDEX_PREFIX + hex.substring(0, LEGACY_INDEX_KEY_LENGTH);
    }
}
