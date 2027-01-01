package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * turn 이 만든 보고서·다룬 보고서·Column Label 을 정한 SQL 항목 번호를 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번
 * 옮기고 옛 칸을 지운다. 칸마다 한 쪽씩 커밋한다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않고
 * 지운다 — 옛 코드도 그 값으로 아무것도 찾지 못했다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-owned-columns";

    // 옛 text_store 칸의 fieldName 과 값의 접두 — 배포에 저장된 값이라 바꾸지 않는다.
    static final String MADE_FIELD = "reportMade";
    static final String SUBJECT_FIELD = "reportDataRef";
    static final String SUBJECT_PREFIX = "report:";
    static final String LABELS_INDEX_FIELD = "decidedColumnLabelsIndex";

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
            log.info("[WorkflowOwnedColumns] turn 의 보고서·라벨 항목 값 {}개를 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 옮긴 쪽은 옛 칸이 지워졌고, 비어 있는 컬럼만 채우므로 다시 돌아도 같다.
            log.error("[WorkflowOwnedColumns] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    int migrate() {
        int moved = move(MADE_FIELD, WorkflowOwnedColumnsMigration::parseLong, workflowRepository::fillMadeReport);
        moved += move(SUBJECT_FIELD, WorkflowOwnedColumnsMigration::subjectReportId,
                workflowRepository::fillSubjectReport);
        moved += move(LABELS_INDEX_FIELD, WorkflowOwnedColumnsMigration::parseInt,
                workflowRepository::fillDecidedLabelsIndex);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private <T> int move(String field, Function<String, T> parse, BiFunction<String, T, Integer> fill) {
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
                    T value = parse.apply(e.getValue());
                    if (value != null) {
                        n += fill.apply(e.getKey(), value);
                    }
                }
                textStoreRepository.deleteByEntityTypeAndEntityIdInAndFieldName(TYPE.code(), ids, field);
                return n;
            });
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
    }

    // 다룬 보고서는 "report:{id}" 로 적었다 — 다른 좌표는 보고서가 아니라 옛 코드도 건너가지 못했다.
    private static Long subjectReportId(String raw) {
        return raw != null && raw.startsWith(SUBJECT_PREFIX) ? parseLong(raw.substring(SUBJECT_PREFIX.length())) : null;
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseInt(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Integer.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
