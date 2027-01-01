package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 보고서의 SQL 이 실제로 나가는 좌표 — dataset 마다 refresh 가 그 SQL 을 보내는 곳과 같은 답이다.
 *
 * <p>dispatcher 와 설정 화면이 <b>같은</b> 좌표를 봐야 한다 — 갈리면 화면이 보여주는 상한과 실제로
 * 걸리는 상한이 달라지고, 그 어긋남은 "설정대로 안 돈다"로만 드러나 원인을 못 찾는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportRefreshTargetResolver {

    private final ReportDatasetSource reportDatasetSource;
    private final TextStoreService textStoreService;

    /**
     * refresh 가 SQL 을 보내는 좌표 전부 — 중복 없이 dataset 순서. 비었으면 하나도 해석되지 않은 것이고,
     * 자동 갱신은 좌표를 모르는 채로 돌지 않는다.
     */
    public List<DbSource> resolveAll(Report report) {
        if (report == null) return List.of();
        List<DatasetInfo> datasets = datasets(report);
        if (datasets.isEmpty()) {
            // datasetsJson 이 없는 옛 보고서 — refresh 처럼 flat 필드로 합성한 dataset 하나가 그 보고서의 전부다.
            return legacyDataset(report).flatMap(ds -> resolve(report, ds)).map(List::of).orElse(List.of());
        }
        Map<Long, DbSource> byId = new LinkedHashMap<>();
        for (DatasetInfo ds : datasets) {
            // 해석 안 되는 dataset 은 refresh 에서도 어디로도 SQL 을 보내지 않는다 — 어느 소스의 부하에도
            // 들지 않으므로 나머지로 센다. 그 하나 때문에 보고서 전체를 막으면 멀쩡한 차트까지 안 갱신된다.
            resolve(report, ds).ifPresent(c -> byId.putIfAbsent(c.getId(), c));
        }
        return new ArrayList<>(byId.values());
    }

    /** 해석 불가면 empty — id 없는 좌표도 그렇다(소스별 상한을 셀 키가 없다). */
    public Optional<DbSource> resolve(Report report, DatasetInfo ds) {
        if (report == null || ds == null) return Optional.empty();
        try {
            return reportDatasetSource.target(ds, report.getUserId(), report.getUniverseId())
                    .filter(c -> c.getId() != null);
        } catch (Exception e) {
            log.warn("[auto-refresh] dataset 실행 좌표 해석 실패 (reportId={}, bookmarkId={}): {}",
                    report.getReportId(), ds.getBookmarkId(), e.toString());
            return Optional.empty();
        }
    }

    /** 이 보고서의 dataset 들. 없거나 못 읽으면 빈 목록이다. */
    public List<DatasetInfo> datasets(Report report) {
        String json;
        try {
            json = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                    String.valueOf(report.getReportId()), "datasetsJson");
        } catch (Exception e) {
            log.warn("[auto-refresh] datasetsJson 조회 실패 (reportId={}): {}",
                    report.getReportId(), e.toString());
            return List.of();
        }
        if (json == null || json.isBlank()) return List.of();
        try {
            List<DatasetInfo> parsed = JsonMappers.DATE_AS_STRING.readValue(
                    json, new TypeReference<List<DatasetInfo>>() {});
            if (parsed == null) return List.of();
            List<DatasetInfo> out = new ArrayList<>(parsed.size());
            for (DatasetInfo ds : parsed) {
                if (ds != null) out.add(ds);
            }
            return out;
        } catch (Exception e) {
            log.warn("[auto-refresh] datasetsJson 파싱 실패 (reportId={}): {}",
                    report.getReportId(), e.toString());
            return List.of();
        }
    }

    private Optional<DatasetInfo> legacyDataset(Report report) {
        DatasetInfo single = new DatasetInfo();
        single.setBookmarkId(report.getBookmarkId());
        if (report.getBookmarkId() != null) return Optional.of(single);
        try {
            single.setSqlQuery(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                    String.valueOf(report.getReportId()), "sqlQuery"));
        } catch (Exception e) {
            log.warn("[auto-refresh] sqlQuery 조회 실패 (reportId={}): {}", report.getReportId(), e.toString());
            return Optional.empty();
        }
        // SQL 이 없으면 refresh 도 어디로도 보내지 않는다.
        return single.getSqlQuery() == null || single.getSqlQuery().isBlank()
                ? Optional.empty() : Optional.of(single);
    }
}
