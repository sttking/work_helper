package com.daquv.quvi.migration.boot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.ReportShareTargetRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.type.TypeReference;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보고서의 두 표시를 text_store(CUSTOM_REPORT) 칸에서 한 번 옮기고 칸을 지운다 — 에이전트가 저장했다는 표시
 * ({@value #LEGACY_AGENT_FIELD}, 저장한 Trigger id 또는 {@value #LEGACY_NO_TRIGGER})는 보고서 행의 컬럼으로, 지정 공유의 받는 사람
 * ({@value #LEGACY_SHARE_FIELD}, 계정 id 의 JSON 배열)은 자기 표의 행으로. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 표시나 받는 사람이 있는 보고서는 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 이미 지워진 보고서의 칸과 읽지 못하는 받는 사람 목록은 옮기지 않고
 * 지운다 — 옛 코드도 읽지 못하는 목록을 "받는 사람 없음" 으로 읽었다. 받는 사람은 목록의 순서를 그대로 지닌다. 컬럼보다 긴 Trigger id 나
 * 계정 id 가 든 칸은 옮기지 않고 옛 칸에 남기고 WARN 을 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportAgentSaveAndShareTablesMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-agent-save-and-share-tables";
    // 옛 text_store 칸의 fieldName 과 값 — 배포에 저장된 것이라 바꾸지 않는다.
    static final String LEGACY_AGENT_FIELD = "savedByAgent";
    static final String LEGACY_NO_TRIGGER = "1";
    static final String LEGACY_SHARE_FIELD = "sharedWith";

    // 새 컬럼의 폭 — 넘는 값은 담을 수 없다.
    private static final int TRIGGER_ID_BYTES = 36;
    private static final int USER_ID_BYTES = 100;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 보고서 ID 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";
    private static final TypeReference<List<String>> IDS = new TypeReference<>() {};

    private final TextStoreService textStoreService;
    private final ReportRepository reportRepository;
    private final ReportShareTargetRepository shareTargetRepository;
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
                log.info("[ReportAgentSaveAndShareTables] 보고서 표시 {}개를 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 행과 지운 칸이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[ReportAgentSaveAndShareTables] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 보고서 표시 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = inPages(tx, LEGACY_AGENT_FIELD, this::moveAgentSaves);
        moved += inPages(tx, LEGACY_SHARE_FIELD, this::moveShareTargets);
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    // 옮기지 못해 남길 칸 id 는 kept 에 넣는다 — 나머지 칸은 지운다.
    private interface PageMove {
        int move(List<String> reportIds, Map<String, String> values, Set<Long> live, Set<String> kept);
    }

    private int inPages(TransactionTemplate tx, String field, PageMove move) {
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TextStoreEntityType.CUSTOM_REPORT, field, after,
                    PAGE);
            if (ids.isEmpty()) {
                break;
            }
            Integer n = tx.execute(s -> {
                Map<String, String> values = textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT, ids, field);
                Set<String> kept = new HashSet<>();
                int done = move.move(ids, values, liveReports(ids), kept);
                ids.stream().filter(id -> !kept.contains(id))
                        .forEach(id -> textStoreService.deleteByField(TextStoreEntityType.CUSTOM_REPORT, id, field));
                return done;
            });
            moved += n == null ? 0 : n;
            after = ids.get(ids.size() - 1);
        }
        return moved;
    }

    private Set<Long> liveReports(List<String> ids) {
        List<Long> reportIds = ids.stream().map(ReportLegacyValues::parseLong).filter(id -> id != null).toList();
        return reportIds.isEmpty() ? Set.of() : new HashSet<>(reportRepository.findExistingIds(reportIds));
    }

    private int moveAgentSaves(List<String> ids, Map<String, String> values, Set<Long> live, Set<String> kept) {
        int moved = 0;
        for (String id : ids) {
            Long reportId = ReportLegacyValues.parseLong(id);
            String raw = values.get(id);
            if (reportId == null || !live.contains(reportId) || raw == null || raw.isBlank()) {
                continue;
            }
            String trigger = raw.strip();
            if (LEGACY_NO_TRIGGER.equals(trigger)) {
                trigger = null;
            } else if (Utf8Text.exceedsBytes(trigger, TRIGGER_ID_BYTES)) {
                log.warn("[ReportAgentSaveAndShareTables] Trigger id 가 컬럼({} byte)을 넘어 옮기지 않고 옛 칸에 남긴다 "
                        + "(reportId={})", TRIGGER_ID_BYTES, reportId);
                kept.add(id);
                continue;
            }
            moved += reportRepository.setAgentSavedIfAbsent(reportId, Boolean.TRUE, trigger);
        }
        return moved;
    }

    private int moveShareTargets(List<String> ids, Map<String, String> values, Set<Long> live, Set<String> kept) {
        int moved = 0;
        for (String id : ids) {
            Long reportId = ReportLegacyValues.parseLong(id);
            if (reportId == null || !live.contains(reportId) || !shareTargetRepository.findUserIds(reportId).isEmpty()) {
                continue;
            }
            List<String> targets = targets(id, values.get(id));
            if (targets.stream().anyMatch(userId -> Utf8Text.exceedsBytes(userId, USER_ID_BYTES))) {
                log.warn("[ReportAgentSaveAndShareTables] 받는 사람 id 가 컬럼({} byte)을 넘어 옮기지 않고 옛 칸에 남긴다 "
                        + "(reportId={})", USER_ID_BYTES, reportId);
                kept.add(id);
                continue;
            }
            for (int i = 0; i < targets.size(); i++) {
                shareTargetRepository.insert(reportId, targets.get(i), i);
            }
            moved += targets.isEmpty() ? 0 : 1;
        }
        return moved;
    }

    // 목록의 순서 그대로. 표기만 다른 두 id 는 대소문자를 가리지 않는 collation 에서 기본키가 겹쳐 보고서 하나를 영영 못 옮긴다 —
    // 그런 collation 에서는 같은 계정이므로 앞의 것만 둔다.
    private static List<String> targets(String reportId, String json) {
        List<String> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            List<String> ids = JsonMappers.DATE_AS_STRING.readValue(json, IDS);
            if (ids != null) {
                Set<String> seen = new HashSet<>();
                ids.stream()
                        .filter(userId -> userId != null && !userId.isBlank())
                        .filter(userId -> seen.add(userId.toLowerCase(Locale.ROOT)))
                        .forEach(out::add);
            }
        } catch (Exception e) {
            log.warn("[ReportAgentSaveAndShareTables] 받는 사람 목록 파싱 실패 — 옮기지 않고 지움 (reportId={}): {}",
                    reportId, e.toString());
        }
        return out;
    }
}
