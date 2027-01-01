package com.daquv.quvi.migration.boot;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 분석 근거 tag 를 text_store(WORKFLOW, {@value #LEGACY_KEYS_FIELD})의 tag 줄에서 turn·tag 마다의 행으로 한 번 옮기고 옛 칸을
 * 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 이미 tag 행이 있는 turn 은 새 코드가 다시 적은
 * 것이라 옛 줄을 옮기지 않고 지우기만 한다.
 *
 * <p>함정: 안 옮기면 업그레이드 전의 기록이 분석 근거·Trace 의 tag 거르기(항목·질문 묶음·옛 발화의 Universe)에서 모두 빠진다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 tag 가 옮겨지지 못한다. 모든
 * instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisEvidenceTagTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "analysis-evidence-tag-table";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_KEYS_FIELD = "analysisEvidenceKeys";

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 workflowId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final AnalysisEvidenceStore analysisEvidenceStore;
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
                log.info("[AnalysisEvidenceTagTable] turn {}개의 분석 근거 tag 를 표로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 값과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[AnalysisEvidenceTagTable] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 turn 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(
                    TextStoreEntityType.WORKFLOW, LEGACY_KEYS_FIELD, after, PAGE);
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

    private int movePage(List<String> ids) {
        Map<String, List<String>> tagsByWorkflowId = new LinkedHashMap<>();
        textStoreService.readBatch(TextStoreEntityType.WORKFLOW, ids, LEGACY_KEYS_FIELD)
                .forEach((id, joined) -> tagsByWorkflowId.put(id, tagsOf(joined)));
        int moved = analysisEvidenceStore.restoreTags(tagsByWorkflowId);
        for (String id : ids) {
            textStoreService.deleteByField(TextStoreEntityType.WORKFLOW, id, LEGACY_KEYS_FIELD);
        }
        return moved;
    }

    // 옛 줄은 줄바꿈으로 tag 를 가르고, 조각을 채우던 빈 줄이 섞여 있다.
    static List<String> tagsOf(String joined) {
        if (joined == null) {
            return List.of();
        }
        return Arrays.stream(joined.split("\n")).map(String::trim).filter(t -> !t.isEmpty()).distinct().toList();
    }
}
