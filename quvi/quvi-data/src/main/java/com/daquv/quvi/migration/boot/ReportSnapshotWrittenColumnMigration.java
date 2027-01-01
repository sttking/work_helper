package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 소유자 스냅샷이 마지막으로 바뀐 시각을 text_store(CUSTOM_REPORT_DATA, {@value #LEGACY_FIELD}) 칸에서 보고서 행의 컬럼으로 한 번
 * 옮기고 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 읽지 못하는 값과 이미 지워진 보고서의 칸은 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportSnapshotWrittenColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-snapshot-written-column";
    // 옛 text_store 칸의 fieldName(epoch millis) — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "_written";

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 보고서 ID 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final ReportRepository reportRepository;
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
                log.info("[ReportSnapshotWrittenColumn] 보고서 {}개의 스냅샷 시각을 행의 컬럼으로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 값과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[ReportSnapshotWrittenColumn] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 보고서 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(
                    TextStoreEntityType.CUSTOM_REPORT_DATA, LEGACY_FIELD, after, PAGE);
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

    private int movePage(List<String> reportIds) {
        Map<String, String> stamps = textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT_DATA, reportIds,
                LEGACY_FIELD);
        int moved = 0;
        for (String id : reportIds) {
            Long reportId = ReportLegacyValues.parseLong(id);
            LocalDateTime at = ReportLegacyValues.epochMillisUtc(stamps.get(id));
            if (reportId != null && at != null) {
                moved += reportRepository.setSnapshotWrittenAtIfAbsent(reportId, at);
            }
            textStoreService.deleteByField(TextStoreEntityType.CUSTOM_REPORT_DATA, id, LEGACY_FIELD);
        }
        return moved;
    }
}
