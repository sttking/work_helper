package com.daquv.quvi.migration.boot;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.ReportViewerSlotRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 칸의 권한 셰이핑 고지를 text_store 칸({@value #LEGACY_FIELD})에서 그 칸의 행으로 한 번 옮기고 옛 칸을 지운다 — 소유자 스냅샷
 * (CUSTOM_REPORT_DATA)은 보고서 행에, 사람 칸(CUSTOM_REPORT_DATA_VIEWER)은 그 칸의 등록 행에. 다 옮기면 끝 표시를 남기고 그 뒤 기동은
 * 아무것도 읽지 않는다.
 *
 * <p>행에 이미 고지가 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 읽지 못하는 값과 주인 행이 없는 칸은 옛 코드도 고지 없이 읽었으므로
 * 옮기지 않고 지운다. 컬럼을 넘는 값은 옮기지 않고 옛 칸에 남기고 WARN 을 남긴다 — 사람 칸은 지문도 비워 다음 열람이 그 사람 권한으로
 * 다시 돌아 고지를 다시 적는다.
 *
 * <p>함정: 사람 칸의 등록 행을 세우는 {@link ReportSlotTablesMigration} 이 끝난 뒤에만 돈다 — 먼저 돌면 등록 행이 없어 고지를 버리고,
 * 뒤이어 선 등록 행의 칸이 셰이핑된 행을 고지 없이 보인다. 그 보정이 끝나지 않은 기동은 건너뛴다.
 */
@Slf4j
@Component
@Order(61)
@RequiredArgsConstructor
public class ReportAccessNoticesColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-access-notices-column";
    // 옛 text_store 칸의 fieldName(JSON 문자열 목록) — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "_notices";

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 칸 id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final ReportRepository reportRepository;
    private final ReportViewerSlotRepository viewerRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        if (!startupCorrections.done(ReportSlotTablesMigration.MARKER_ID)) {
            log.warn("[ReportAccessNoticesColumn] 보고서 칸의 등록 행이 아직 서지 않아 다음 기동으로 미룬다");
            return;
        }
        try {
            int moved = migrate();
            if (moved > 0) {
                log.info("[ReportAccessNoticesColumn] 보고서 칸 {}개의 권한 셰이핑 고지를 행으로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 값과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[ReportAccessNoticesColumn] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 칸 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        moved += inPages(tx, TextStoreEntityType.CUSTOM_REPORT_DATA, this::moveOwners);
        moved += inPages(tx, TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, this::moveViewers);
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    // 옮겼거나 버릴 칸 id 를 kept 에서 빼고 남는 것만 지운다 — 컬럼을 넘어 남긴 칸은 kept 에 든다.
    private interface PageMove {
        int move(List<String> entityIds, Map<String, String> notices, Set<String> kept);
    }

    private int inPages(TransactionTemplate tx, TextStoreEntityType type, PageMove move) {
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(type, LEGACY_FIELD, after, PAGE);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer n = tx.execute(s -> {
                Set<String> kept = new HashSet<>();
                int page = move.move(ids, textStoreService.readBatch(type, ids, LEGACY_FIELD), kept);
                ids.stream().filter(id -> !kept.contains(id))
                        .forEach(id -> textStoreService.deleteByField(type, id, LEGACY_FIELD));
                return page;
            });
            moved += n == null ? 0 : n;
            after = ids.get(ids.size() - 1);
        }
    }

    private int moveOwners(List<String> entityIds, Map<String, String> notices, Set<String> kept) {
        int moved = 0;
        for (String id : entityIds) {
            Long reportId = ReportLegacyValues.parseLong(id);
            String raw = notices.get(id);
            String value = column(raw, "reportId=" + id);
            if (reportId != null && value != null) {
                moved += reportRepository.setAccessNoticesIfAbsent(reportId, value);
            } else if (reportId != null && unmovable(raw)) {
                kept.add(id);
            }
        }
        return moved;
    }

    // 칸 id 는 "{reportId}:{userId}" — 사람 id 에는 ':' 가 없다.
    private int moveViewers(List<String> entityIds, Map<String, String> notices, Set<String> kept) {
        int moved = 0;
        for (String id : entityIds) {
            int colon = id.indexOf(':');
            Long reportId = colon < 0 ? null : ReportLegacyValues.parseLong(id.substring(0, colon));
            String userId = colon < 0 ? "" : id.substring(colon + 1);
            if (reportId == null || userId.isEmpty()) {
                continue;
            }
            String raw = notices.get(id);
            String value = column(raw, "viewer=" + id);
            if (value != null) {
                moved += viewerRepository.setAccessNoticesIfAbsent(reportId, userId, value);
            } else if (unmovable(raw)) {
                viewerRepository.forgetSrcStamp(reportId, userId);
                kept.add(id);
            }
        }
        return moved;
    }

    /** 컬럼에 둘 값. 고지가 없거나 읽지 못하거나 컬럼을 넘으면 null. */
    private String column(String raw, String logSuffix) {
        if (!hasNotices(raw)) {
            return null;
        }
        if (tooLong(raw)) {
            log.warn("[ReportAccessNoticesColumn] 고지가 컬럼({} byte)을 넘어 옮기지 않고 옛 칸에 남긴다 — {}",
                    ReportDataStorageService.ACCESS_NOTICES_MAX_BYTES, logSuffix);
            return null;
        }
        return raw;
    }

    // 읽히는 고지인데 컬럼을 넘는다 — 옮기지 않고 옛 칸에 남긴다.
    private boolean unmovable(String raw) {
        return hasNotices(raw) && tooLong(raw);
    }

    private boolean hasNotices(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        try {
            List<String> parsed = objectMapper.readValue(raw, new TypeReference<List<String>>() {});
            return parsed != null && !parsed.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean tooLong(String raw) {
        return raw != null && Utf8Text.exceedsBytes(raw, ReportDataStorageService.ACCESS_NOTICES_MAX_BYTES);
    }
}
