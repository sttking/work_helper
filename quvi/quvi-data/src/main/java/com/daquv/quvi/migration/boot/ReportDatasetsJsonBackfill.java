package com.daquv.quvi.migration.boot;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 일회성 백필: 단일 dataApi 보고서가 datasetsJson 없이 flat 필드(sqlQuery/columnMetadata
 * + entity user_question/bookmark_id)에만 dataApi 를 보유하던 과거 형태를 1-element
 * datasetsJson 으로 통일한다. 통일 후 flat 컬럼(user_question/bookmark_id)이 redundant 가
 * 되어 제거 가능해진다 (저장형태 통일).
 *
 * <p><b>거버넌스</b>: CLAUDE.md 는 데이터 변경을 Liquibase changeset 으로 강제하나, 본 백필은
 * text_store 청크 재조립 + JSON 구성이 필요해 air-gap DBA SQL 로 표현 불가하다. 따라서
 * Liquibase 가 아닌 앱 레벨 1회성 러너로 처리하되, {@link TextStoreService} 의 청크 로직을
 * 재사용해 4000-byte split 컨벤션을 정확히 따른다. 멱등(이미 non-empty datasetsJson 이면
 * skip)이라 매 기동 안전하나, 운영에서는 프로퍼티로 1회만 켠다.
 *
 * <p>기본 비활성 + dry-run. 운영 절차:
 * <ol>
 *   <li>{@code quvi.migration.creport-datasets-json.enabled=true} (dry-run=true 유지) 로 기동
 *       → 보고서별 "어떤 datasetsJson 을 쓸지 + 소스" 로그만 출력, write 없음.</li>
 *   <li>로그 검토 후 {@code dry-run=false} 로 재기동 → 실제 백필.</li>
 *   <li>완료 후 두 프로퍼티 모두 제거/false.</li>
 * </ol>
 */
@Slf4j
@Component
@Order(20)
public class ReportDatasetsJsonBackfill implements ApplicationRunner {

    private final ReportRepository reportRepository;
    private final ReportDataStorageService dataStorageService;
    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;

    private final boolean enabled;
    private final boolean dryRun;

    public ReportDatasetsJsonBackfill(ReportRepository reportRepository,
                                      ReportDataStorageService dataStorageService,
                                      TextStoreService textStoreService,
                                      ObjectMapper objectMapper,
                                      @Value("${quvi.migration.creport-datasets-json.enabled:false}") boolean enabled,
                                      @Value("${quvi.migration.creport-datasets-json.dry-run:true}") boolean dryRun) {
        this.reportRepository = reportRepository;
        this.dataStorageService = dataStorageService;
        this.textStoreService = textStoreService;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.dryRun = dryRun;
    }

    private record Decision(List<DatasetInfo> datasets, String source) {}

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        log.info("[CReportBackfill] 시작 (dryRun={})", dryRun);

        int skipped = 0, written = 0, emptied = 0, manual = 0;
        List<String> failures = new ArrayList<>();

        for (Report report : reportRepository.findAll()) {
            Long reportId = report.getReportId();
            String id = String.valueOf(reportId);
            try {
                String existing = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, id, "datasetsJson");
                if (isNonEmptyArray(existing)) {
                    skipped++;
                    continue;
                }

                Decision decision = decide(report);
                if (decision == null) {
                    manual++;
                    continue;
                }
                List<DatasetInfo> result = decision.datasets();
                String datasetsJson = objectMapper.writeValueAsString(result);

                if (dryRun) {
                    log.info("[CReportBackfill][dry-run] reportId={} → elements={} source={} json={}",
                            reportId, result.size(), decision.source(), truncate(datasetsJson));
                } else {
                    textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, id, "datasetsJson", datasetsJson);
                    log.info("[CReportBackfill] reportId={} 백필 완료 (elements={}, source={})",
                            reportId, result.size(), decision.source());
                }
                if (result.isEmpty()) emptied++; else written++;

            } catch (Exception e) {
                log.error("[CReportBackfill] reportId={} 백필 실패", reportId, e);
                failures.add(id + " — " + e.getMessage());
            }
        }

        log.info("[CReportBackfill] 완료 (dryRun={}) — written={}, emptied={}, manual={}, skipped={}, failed={}",
                dryRun, written, emptied, manual, skipped, failures.size());
        if (!failures.isEmpty()) {
            // 백필 실패는 기동을 막지 않는다 — 멱등이라 재기동으로 재시도 가능. 단 로그로 명확히 남긴다.
            log.warn("[CReportBackfill] 실패 보고서: {}", failures);
        }
    }

    /** null — 자동 백필 대상이 아님(수동 검토). */
    private Decision decide(Report report) {
        Long reportId = report.getReportId();
        String id = String.valueOf(reportId);

        // 데이터 저장소(ds:N:meta)에서 label/columnMetadata 복원 (sparse, null slot 보존).
        List<DatasetInfo> stored = dataStorageService.getAllDatasets(reportId);
        long nonNull = stored.stream().filter(Objects::nonNull).count();
        if (nonNull > 1) {
            // 멀티 dataApi 인데 datasetsJson 이 없음 → flat 에는 sql/bookmark 1쌍뿐이라
            // per-dataApi 바인딩을 복원할 수 없다. 자동 백필 대상 아님 — 수동 검토.
            log.warn("[CReportBackfill] reportId={} 멀티({})인데 datasetsJson 없음 — 수동 검토 필요, skip",
                    reportId, nonNull);
            return null;
        }

        String flatSql = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, id, "sqlQuery");
        String flatColMeta = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, id, "columnMetadata");
        // userQuestion 은 text_store(CUSTOM_REPORT) 로 이전됨 — 컬럼 아님.
        String flatUserQuestion = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, id, "userQuestion");

        if (nonNull == 1) {
            // ds:0 데이터 있음 — sparse 구조 보존하며 비저장 필드(질문/sql/bookmark)를 flat 에서 채움.
            for (DatasetInfo ds : stored) {
                if (ds == null) continue;
                ds.setUserQuestion(flatUserQuestion);
                ds.setSqlQuery(flatSql);
                ds.setBookmarkId(report.getBookmarkId());
                if (ds.getColumnMetadata() == null) ds.setColumnMetadata(flatColMeta);
                if (ds.getLabel() == null) ds.setLabel(ReportService.chipLabel(flatUserQuestion));
                ds.setRows(null, null); // datasetsJson 은 메타만 — rawData 제외
            }
            return new Decision(stored, "storage+flat");
        }
        if (flatSql != null && !flatSql.isBlank()) {
            // 데이터는 아직 없고(refresh 대기) flat 에 dataApi 정의만 있음 — 1-element 구성.
            return new Decision(List.of(buildFromFlat(report, flatUserQuestion, flatSql, flatColMeta)), "flat");
        }
        if (report.getBookmarkId() != null) {
            return new Decision(List.of(buildFromFlat(report, flatUserQuestion, null, flatColMeta)),
                    "flat(bookmark-only)");
        }
        // dataApi 정의가 어디에도 없음 — 빈 보고서. 빈 배열로 명시(missing→empty).
        return new Decision(List.of(), "none(empty)");
    }

    private DatasetInfo buildFromFlat(Report report, String userQuestion,
                                      String flatSql, String flatColMeta) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(ReportService.chipLabel(userQuestion));
        ds.setUserQuestion(userQuestion);
        ds.setSqlQuery(flatSql);
        ds.setColumnMetadata(flatColMeta);
        ds.setBookmarkId(report.getBookmarkId());
        return ds;
    }

    private boolean isNonEmptyArray(String json) {
        if (json == null || json.isBlank()) return false;
        try {
            List<Object> parsed = objectMapper.readValue(json, new TypeReference<>() {});
            return parsed != null && !parsed.isEmpty();
        } catch (Exception e) {
            return false; // 파싱 불가 → 손상된 값 → 백필 대상
        }
    }

    private String truncate(String s) {
        if (s == null) return null;
        return s.length() <= 500 ? s : s.substring(0, 500) + "...(" + s.length() + ")";
    }
}
