package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportDraftRepository;
import com.daquv.quvi.repository.ReportValueSlotRepository;
import com.daquv.quvi.repository.ReportViewerSlotRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 dataset 칸의 등록을 text_store 칸에서 칸마다의 행으로 한 번 옮기고 옛 칸을 지운다 — 초안(CUSTOM_REPORT_DATA_DRAFT 의
 * 소유자·쓰기 시각), 사람 칸(CUSTOM_REPORT_DATA_VIEWER 의 문장 지문·쓰기 시각), 값 칸(CUSTOM_REPORT_DATA_VALUES 의 지문). 칸의 행은
 * 그대로 둔다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 쓰기 시각이 없는 초안은 지금을 받는다: 배포 직전에 열린 화면의 초안을 바로
 * 거두지 않고 유예 시간 뒤에 거둔다(옛 정리도 그렇게 했다). 칸 id 의 모양이 맞지 않는 칸은 등록하지 않는다.
 */
@Slf4j
@Component
// 사람 칸의 고지를 그 등록 행으로 옮기는 ReportAccessNoticesColumnMigration(61)보다 먼저 돈다.
@Order(60)
@RequiredArgsConstructor
public class ReportSlotTablesMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-slot-tables";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다. 쓰기 시각은 epoch millis 다.
    static final String LEGACY_OWNER = "_owner";
    static final String LEGACY_WRITTEN = "_written";
    static final String LEGACY_SRC = "_src";

    // 새 지문 컬럼의 폭 — 넘는 옛 지문은 없는 것으로 친다(그 칸은 다음 열람이 다시 채운다).
    private static final int SRC_STAMP_MAX = 64;
    private static final int PAGE = TextStoreService.IN_CHUNK;

    private final TextStoreService textStoreService;
    private final ReportDraftRepository draftRepository;
    private final ReportViewerSlotRepository viewerRepository;
    private final ReportValueSlotRepository valueRepository;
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
                log.info("[ReportSlotTables] 보고서 dataset 칸 {}개를 등록함", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 등록과 지운 칸이 함께 커밋되고, 등록된 칸은 다시 덮지 않는다.
            log.error("[ReportSlotTables] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 등록한 칸 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        moved += inPages(tx, TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, this::moveDrafts);
        moved += inPages(tx, TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, this::moveViewerSlots);
        moved += inPages(tx, TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, this::moveValueSlots);
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private interface PageMove {
        int move(List<String> entityIds);
    }

    private int inPages(TransactionTemplate tx, TextStoreEntityType type, PageMove move) {
        List<String> ids = textStoreService.listEntityIdsByPrefix(type, "");
        int moved = 0;
        for (int i = 0; i < ids.size(); i += PAGE) {
            List<String> page = ids.subList(i, Math.min(i + PAGE, ids.size()));
            Integer n = tx.execute(s -> move.move(page));
            moved += n == null ? 0 : n;
        }
        return moved;
    }

    private int moveDrafts(List<String> draftIds) {
        TextStoreEntityType type = TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT;
        Map<String, String> owners = textStoreService.readBatch(type, draftIds, LEGACY_OWNER);
        Map<String, String> written = textStoreService.readBatch(type, draftIds, LEGACY_WRITTEN);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int moved = 0;
        for (String draftId : draftIds) {
            if (!draftRepository.existsByDraftId(draftId)) {
                LocalDateTime at = ReportLegacyValues.epochMillisUtc(written.get(draftId));
                draftRepository.insert(draftId, blankToNull(owners.get(draftId)), at == null ? now : at);
                moved++;
            }
            textStoreService.deleteByField(type, draftId, LEGACY_OWNER);
            textStoreService.deleteByField(type, draftId, LEGACY_WRITTEN);
        }
        return moved;
    }

    // 칸 id 는 "{reportId}:{userId}" — 사람 id 에는 ':' 가 없다.
    private int moveViewerSlots(List<String> entityIds) {
        TextStoreEntityType type = TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER;
        Map<String, String> stamps = textStoreService.readBatch(type, entityIds, LEGACY_SRC);
        Map<String, String> written = textStoreService.readBatch(type, entityIds, LEGACY_WRITTEN);
        int moved = 0;
        for (String id : entityIds) {
            int colon = id.indexOf(':');
            Long reportId = colon < 0 ? null : ReportLegacyValues.parseLong(id.substring(0, colon));
            String userId = colon < 0 ? "" : id.substring(colon + 1);
            if (reportId != null && !userId.isEmpty() && !viewerRepository.existsByReportIdAndUserId(reportId, userId)) {
                viewerRepository.insert(reportId, userId, stamp(stamps.get(id)),
                        ReportLegacyValues.epochMillisUtc(written.get(id)), null);
                moved++;
            }
            textStoreService.deleteByField(type, id, LEGACY_SRC);
            textStoreService.deleteByField(type, id, LEGACY_WRITTEN);
        }
        return moved;
    }

    // 칸 id 는 "{owner}:{userId}:{datasetIdx}" — owner 는 보고서 id 이거나 "d" 를 붙인 초안 id 이고, 어느 토막에도 ':' 가 없다.
    private int moveValueSlots(List<String> entityIds) {
        TextStoreEntityType type = TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES;
        Map<String, String> stamps = textStoreService.readBatch(type, entityIds, LEGACY_SRC);
        int moved = 0;
        for (String id : entityIds) {
            int first = id.indexOf(':');
            int last = id.lastIndexOf(':');
            Long idx = first > 0 && last > first + 1 ? ReportLegacyValues.parseLong(id.substring(last + 1)) : null;
            if (idx != null && idx >= 0 && idx <= Integer.MAX_VALUE) {
                String owner = id.substring(0, first);
                String userId = id.substring(first + 1, last);
                if (!valueRepository.existsByOwnerKeyAndUserIdAndDatasetIdx(owner, userId, idx.intValue())) {
                    valueRepository.insert(owner, userId, idx.intValue(), stamp(stamps.get(id)));
                    moved++;
                }
            }
            textStoreService.deleteByField(type, id, LEGACY_SRC);
            textStoreService.deleteByField(type, id, LEGACY_WRITTEN);
        }
        return moved;
    }

    // 지문이 칸보다 길면 깨진 값이다 — 비워 두면 다음 열람이 그 사람 권한으로 다시 돌아 새 지문을 적으므로 버려도 잃는 것이 없다.
    private static String stamp(String raw) {
        String s = blankToNull(raw);
        if (s != null && s.length() > SRC_STAMP_MAX) {
            log.warn("보고서 칸 지문이 칸보다 길어 비워 둔다 — 다음 열람이 다시 적는다 (길이 {})", s.length());
            return null;
        }
        return s;
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
