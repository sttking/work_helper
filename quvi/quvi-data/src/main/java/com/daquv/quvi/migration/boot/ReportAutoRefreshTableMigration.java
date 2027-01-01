package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 자동 갱신의 정책과 실행 상태를 text_store(CUSTOM_REPORT, {@value #LEGACY_FIELD}) 의 JSON 한 칸에서 보고서마다의 행으로 한
 * 번 옮기고 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 읽을 수 없던 칸과 이미 지워진 보고서의 칸은 옛 코드도 정책 없음
 * (꺼짐)으로 읽었으므로 옮기지 않고 지운다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 남긴 정책이 옮겨지지 못한다. 모든
 * instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportAutoRefreshTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-auto-refresh-table";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "refreshPolicy";

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 보고서 ID 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final ReportAutoRefreshRepository autoRefreshRepository;
    private final ReportRepository reportRepository;
    private final RefreshPolicyStore policyStore;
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
                log.info("[ReportAutoRefreshTable] 보고서 {}개의 자동 갱신 정책을 표로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 행과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[ReportAutoRefreshTable] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 보고서 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(
                    TextStoreEntityType.CUSTOM_REPORT, LEGACY_FIELD, after, PAGE);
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
        Map<String, String> bodies = textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT, reportIds,
                LEGACY_FIELD);
        int moved = 0;
        for (String id : reportIds) {
            ReportRefreshPolicy policy = parse(id, bodies.get(id));
            Long reportId = policy == null ? null : idOf(id);
            if (reportId != null && reportRepository.existsById(reportId)
                    && autoRefreshRepository.findByReportId(reportId).isEmpty()) {
                store(reportId, policy);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.CUSTOM_REPORT, id, LEGACY_FIELD);
        }
        return moved;
    }

    private void store(Long reportId, ReportRefreshPolicy policy) {
        try {
            policyStore.writeReportPolicy(reportId, policy);
        } catch (BusinessException e) {
            // 감시 목록이 칸을 넘는다 — 못 옮기면 기동마다 같은 자리에서 멈추므로 목록만 비우고 나머지는 옮긴다.
            log.warn("[ReportAutoRefreshTable] 감시 목록이 저장 칸을 넘어 비우고 옮김 (reportId={})", reportId);
            policy.setProbes(List.of());
            policyStore.writeReportPolicy(reportId, policy);
        }
    }

    private static ReportRefreshPolicy parse(String id, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, ReportRefreshPolicy.class);
        } catch (Exception e) {
            log.warn("[ReportAutoRefreshTable] 정책 파싱 실패 — 옮기지 않고 지움 (reportId={}): {}", id, e.toString());
            return null;
        }
    }

    private static Long idOf(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
