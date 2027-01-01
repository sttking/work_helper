package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService.ReportSqlContent;
import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

// bookmarkId는 DB autoincrement라 환경 간 이식 불가 — export 시 $BOOKMARK_N으로 치환, import 시 역치환.
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportExportImportService {

    private static final int CURRENT_BUNDLE_VERSION = 1;
    private static final String PLACEHOLDER_PREFIX = "$BOOKMARK_";

    private final ReportRepository reportRepository;
    private final SavedSqlRepository bookmarkRepository;
    private final DashboardConfigRepository dashboardRepository;
    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final ReportCrudService crudService;
    private final ReportDatasetSource reportDatasetSource;
    private final SelfStandingSqlGuard selfStandingSqlGuard;
    private final SavedSqlBindingService savedSqlBindingService;
    private final ReportAttachmentRows attachmentRows;

    // 사본은 원본의 좌표와 함께 그 좌표가 바로잡기를 기다리는지도 받는다 — 옛 저장이 기본 좌표에 박은 원본의 사본은 원본처럼
    // 한 번 옮겨질 수 있어야 하고, 좌표를 정해 저장한 원본의 사본은 원본처럼 그 좌표에 머문다.
    private record CarriedCoordinate(Long universeSourceId, boolean checked) {
    }

    @Transactional(readOnly = true)
    public Map<String, Object> exportReport(Long reportId, String userId) {
        return exportReport(reportId, userId, false);
    }

    /**
     * 번들에는 저장 SQL 이 문장 그대로 실린다 — 그래서 <b>읽을 수 있는 사람</b>이 아니라 <b>고칠 수
     * 있는 사람</b>의 창구다(공유는 화면을 열지 코드를 열지 않는다). 운영자가 대신 고쳐 주는
     * 보고서도 같은 이유로 열린다 — 화면에서 내보내기 버튼이 서는 조건과 같아야 눌러 보고 거절당하는
     * 자리가 안 생긴다.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> exportReport(Long reportId, String userId, boolean operator) {
        // 운영자와 소유자가 같은 문을 지난다 — 소유자 조회만 하면 다른 Universe 로 옮긴 사람이 떠나온 Universe 의 자기 보고서를 아직 내보낸다.
        Report report = crudService.requireWritable(reportId, new ReportActor(userId, operator));
        return buildBundle(report);
    }

    /** 번들과, placeholder 마다 그 Saved SQL 의 id — id 는 이 배포 안에서만 뜻이 있어 번들에는 싣지 않는다. */
    public record OwnerExport(Map<String, Object> bundle, Map<String, Long> savedSqlIds) {
    }

    /**
     * 소유자 자신의 보고서를 제자리에서 읽는다 — 운영자 대리는 없다. 번들은 {@link #exportReport} 와 같고, 그 곁에 각 Saved SQL 의
     * id 를 준다: 같은 배포 안에서 그 Saved SQL 을 그대로 다시 쓰는 쪽(보고서를 앱으로 옮기기)이 문장·파라미터·저장된 좌표를
     * quvi-data 의 기록에서 읽게 하기 위해서다.
     */
    @Transactional(readOnly = true)
    public OwnerExport exportForOwner(Long reportId, String userId) {
        Report report = crudService.requireWritable(reportId, ReportActor.owner(userId));
        Map<String, Long> ids = new LinkedHashMap<>();
        Map<String, Object> bundle = buildBundle(report, null, ids);
        return new OwnerExport(bundle, ids);
    }

    /**
     * 남이 범위에 올린 보고서를 <b>내 것으로</b> 가져온다 — 공유가 읽기만 여는 자리에서, 고치고 싶은
     * 사람이 지나가는 유일한 문이다.
     *
     * <p>내보내기·가져오기를 그대로 태운다. 그래서 사본은 <b>자기 bookmark 를 새로 갖고</b>, 이후
     * 갱신·수정·삭제가 전부 복사한 사람의 것이 된다 — 원본을 물고 있으면 원본이 지워질 때 사본이
     * 함께 죽고, 사본의 갱신이 남의 저장물을 건드린다.
     *
     * <p><b>데이터 스냅샷은 따라오지 않는다</b>(가져오기와 같다). 원본의 숫자는 올린 사람 권한으로
     * 조회된 것이라, 그대로 복사하면 복사한 사람이 자기 권한으로는 못 볼 행을 자기 보고서 안에
     * 영구히 갖게 된다. 사본의 숫자는 호출자가 곧바로 도는 refresh 가 <b>복사한 사람 권한으로</b>
     * 채운다(가져오기의 auto-refresh 와 같은 계약).
     */
    @Transactional
    public Long copyReport(Long reportId, String userId) {
        Report source = crudService.requireVisible(reportId, ReportActor.owner(userId));
        Map<String, CarriedCoordinate> coordinates = new HashMap<>();
        Map<String, Object> bundle = buildBundle(source, coordinates);
        @SuppressWarnings("unchecked")
        Map<String, Object> reportBlock = (Map<String, Object>) bundle.get("report");
        reportBlock.put("title", copyTitle(stringOr(reportBlock.get("title"), null)));
        // 같은 Universe 에 남는 사본은 원본이 박아 둔 좌표를 그대로 든다 — 테이블로 다시 유도하면 원본이 돈 turn 에서 박힌 좌표
        // (테이블로는 유도되지 않는다)를 잃고 비거나 다른 소스가 된다. 번들(파일)에는 싣지 않는다: 환경 간 이식이 안 된다.
        boolean sameUniverse = Objects.equals(settingService.universeIdOf(userId), source.getUniverseId());
        return importReport(bundle, userId, false, sameUniverse ? coordinates : Map.of());
    }

    // 번들의 파라미터는 선언과 같은 허용 목록·값 모양을 지난다 — 들이면 네 type 밖의 값이 실행에서 SERVER_RELATIVE 로 조용히 읽혀
    // 그 자리가 비거나 엉뚱한 날짜가 된다.
    private void requireValidParameters(Map<String, Object> bm) {
        try {
            SavedSqlParameters.requireStoredShape(objectMapper, stringOr(bm.get("formatFieldsJson"), null),
                    stringOr(bm.get("sqlTemplate"), null));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "번들의 저장된 SQL 파라미터가 올바르지 않습니다: " + e.getMessage());
        }
    }

    /** 제목이 겹치면 목록에서 원본과 사본을 구별할 수 없다. 컬럼 상한(500)에 맞춰 자른다. */
    private static String copyTitle(String title) {
        String base = (title == null || title.isBlank()) ? "보고서" : title;
        String suffix = " (사본)";
        int room = 500 - suffix.length();
        return (base.length() > room ? base.substring(0, room) : base) + suffix;
    }

    /**
     * bookmark·text_store 를 <b>보고서 소유자 기준</b>으로 모아 번들을 만든다. 내보내기에서는 그
     * 소유자가 곧 호출자지만, 복사에서는 남이다.
     */
    private Map<String, Object> buildBundle(Report report) {
        return buildBundle(report, null, null);
    }

    private Map<String, Object> buildBundle(Report report, Map<String, CarriedCoordinate> coordinates) {
        return buildBundle(report, coordinates, null);
    }

    /**
     * @param coordinates null 이 아니면 placeholder 마다 원본 Saved SQL 의 좌표를 담는다 — 복사만 쓴다
     * @param savedSqlIds null 이 아니면 placeholder 마다 원본 Saved SQL 의 id 를 담는다 — 제자리에서 앱으로 옮기는 읽기만 쓴다
     */
    private Map<String, Object> buildBundle(Report report, Map<String, CarriedCoordinate> coordinates,
                                            Map<String, Long> savedSqlIds) {
        Long reportId = report.getReportId();
        String userId = report.getUserId();

        String idStr = String.valueOf(reportId);
        Map<String, String> text = textStoreService.readBatchMultiField(
                        TextStoreEntityType.CUSTOM_REPORT, List.of(idStr), ReportCrudService.TEXT_FIELDS)
                .getOrDefault(idStr, Collections.emptyMap());

        Set<Long> bookmarkIds = new LinkedHashSet<>();
        if (report.getBookmarkId() != null) {
            bookmarkIds.add(report.getBookmarkId());
        }
        List<Object> datasetsRaw = parseDatasetsForExport(text.get("datasetsJson"));
        collectBookmarkIds(datasetsRaw, bookmarkIds);

        // placeholder 는 찾은 행에만 준다 — 건너뛴 id 에 주면 bookmarks 에 없는 placeholder 가 datasetsJson·bookmarkPlaceholder 에
        // 남아 그 번들의 가져오기와 복사가 매번 거부된다. 건너뛴 dataset 은 id 를 떼고 나가 가져오기가 그 문장으로 Saved SQL 을 새로 단다.
        Map<Long, String> idToPlaceholder = new LinkedHashMap<>();
        List<Map<String, Object>> bookmarksOut = new ArrayList<>();
        for (Long bid : bookmarkIds) {
            SavedSql b = bookmarkRepository.findByBookmarkIdAndUserId(bid, userId).orElse(null);
            if (b == null) {
                log.warn("Export skip dangling bookmark: reportId={}, bookmarkId={}", reportId, bid);
                continue;
            }
            String placeholder = PLACEHOLDER_PREFIX + idToPlaceholder.size();
            idToPlaceholder.put(bid, placeholder);
            if (savedSqlIds != null) {
                savedSqlIds.put(placeholder, bid);
            }
            if (coordinates != null && b.getUniverseSourceId() != null) {
                coordinates.put(placeholder, new CarriedCoordinate(b.getUniverseSourceId(),
                        savedSqlBindingService.isCoordinateChecked(bid)));
            }
            ReportSqlContent content = savedSqlBindingService.reportSqlContentOf(b);
            Map<String, Object> bm = new LinkedHashMap<>();
            bm.put("placeholder", placeholder);
            bm.put("originalQuestion", content.originalQuestion());
            bm.put("formatFieldsJson", content.formatFieldsJson());
            bm.put("sqlTemplate", content.sqlTemplate());
            bm.put("originalSql", content.originalSql());
            bm.put("parameterOrigin", content.parameterOrigin() != null ? content.parameterOrigin().name() : null);
            bookmarksOut.add(bm);
        }

        String rewrittenDatasets = rewriteDatasetsForExport(datasetsRaw, idToPlaceholder);

        boolean wasDashboard = findDashboard(userId, report.getUniverseId())
                .map(d -> reportId.equals(d.getReportId()))
                .orElse(false);

        Map<String, Object> textFieldsOut = new LinkedHashMap<>();
        textFieldsOut.put("sqlQuery", text.get("sqlQuery"));
        textFieldsOut.put("columnMetadata", text.get("columnMetadata"));
        textFieldsOut.put("formatFieldsJson", text.get("formatFieldsJson"));
        textFieldsOut.put("templateSource", text.get("templateSource"));
        textFieldsOut.put("datasetsJson", rewrittenDatasets);

        Map<String, Object> reportOut = new LinkedHashMap<>();
        reportOut.put("title", report.getTitle());
        reportOut.put("userQuestion", text.get("userQuestion"));
        reportOut.put("bookmarkPlaceholder", idToPlaceholder.get(report.getBookmarkId()));
        reportOut.put("wasDashboard", wasDashboard);
        reportOut.put("textFields", textFieldsOut);

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", CURRENT_BUNDLE_VERSION);
        bundle.put("exportedAt", LocalDateTime.now().toString());
        bundle.put("sourceUniverse", universeService.nameOf(report.getUniverseId()));
        bundle.put("report", reportOut);
        bundle.put("bookmarks", bookmarksOut);
        return bundle;
    }

    @Transactional
    public Long importReport(Map<String, Object> bundle, String userId, boolean setAsDashboard) {
        return importReport(bundle, userId, setAsDashboard, Map.of());
    }

    private Long importReport(Map<String, Object> bundle, String userId, boolean setAsDashboard,
                              Map<String, CarriedCoordinate> coordinates) {
        validateBundleVersion(bundle);

        // 번들이 떠나온 Universe 가 아니라 받는 사람의 Universe 로 태어난다 — 번들은 universe 를 싣지 않고,
        // 실었더라도 그 id 는 환경 간 이식이 안 된다(bookmarkId 와 같은 이유).
        Long universeId = settingService.requireUniverseIdOf(userId);

        Map<String, Object> reportBlock = expectMap(bundle.get("report"), "report");
        List<Map<String, Object>> bookmarksIn = expectList(bundle.get("bookmarks"), "bookmarks");

        // 번들은 손으로 고칠 수 있는 파일이고, 복사는 이 판정이 생기기 전에 저장된 문장도 싣는다 — 하나라도 자립하지 못하면
        // 행을 만들기 전에 통째로 거부한다.
        for (Map<String, Object> bm : bookmarksIn) {
            selfStandingSqlGuard.requireSelfStanding(userId, null, null, stringOr(bm.get("originalSql"), null));
            selfStandingSqlGuard.requireSelfStanding(userId, null, null, stringOr(bm.get("sqlTemplate"), null));
            requireValidParameters(bm);
        }

        Map<String, Long> placeholderToId = new HashMap<>();
        for (Map<String, Object> bm : bookmarksIn) {
            String placeholder = stringOr(bm.get("placeholder"), null);
            if (placeholder == null || placeholder.isBlank()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "bookmarks entry에 placeholder가 누락되었습니다.");
            }
            String originalSql = stringOr(bm.get("originalSql"), null);
            // 번들은 소스 좌표를 싣지 않는다(환경 간 이식이 안 된다) — 받는 쪽 SL 로 SQL 의 테이블에서 유도하고, 테이블이 답하지
            // 않으면 Universe 의 하나뿐인 DB Source 로 유도한다. 소스가 여럿이라 그래도 안 되면 비워 둔다. 같은 Universe 의
            // 사본은 원본의 좌표를 든다.
            CarriedCoordinate carried = coordinates.get(placeholder);
            Long newId = savedSqlBindingService.createImportedReportSql(userId, universeId,
                    carried != null ? carried.universeSourceId() : derivedCoordinate(originalSql, userId, universeId),
                    new ReportSqlContent(stringOr(bm.get("sqlTemplate"), null), originalSql,
                            stringOr(bm.get("originalQuestion"), null), stringOr(bm.get("formatFieldsJson"), null),
                            // 이 칸이 생기기 전 번들·손으로 고친 값은 칸이 없는 행이 된다 — 읽는 쪽이 출처로 정한다.
                            SavedSqlBindingService.parseOrigin(stringOr(bm.get("parameterOrigin"), null))));
            // 유도한 좌표는 지금 정한 것이다 — 바로잡기가 다시 유도하면 Semantic Layer 가 바뀐 뒤 다른 소스로 옮겨 간다.
            if (carried == null || carried.checked()) {
                savedSqlBindingService.markCoordinateChecked(newId);
            }
            placeholderToId.put(placeholder, newId);
        }

        String bookmarkPlaceholder = stringOr(reportBlock.get("bookmarkPlaceholder"), null);
        Long newBookmarkId = null;
        if (bookmarkPlaceholder != null && !bookmarkPlaceholder.isBlank()) {
            newBookmarkId = placeholderToId.get(bookmarkPlaceholder);
            if (newBookmarkId == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "report.bookmarkPlaceholder가 bookmarks에 정의되어 있지 않습니다: " + bookmarkPlaceholder);
            }
        }

        Report newReport = Report.builder()
                .userId(userId)
                .universeId(universeId)
                .title(stringOr(reportBlock.get("title"), null))
                .bookmarkId(newBookmarkId)
                .build();
        Report saved = reportRepository.save(newReport);
        // 번들이 만든 bookmark 는 이 보고서가 만든 것이다 — 기록이 없으면 같은 소유자의 다른 보고서가 받을 수 있다.
        placeholderToId.values().forEach(id -> savedSqlBindingService.recordMadeByReport(id, saved.getReportId()));

        Map<String, Object> textFields = expectMap(reportBlock.get("textFields"), "report.textFields");
        ReportSaveRequest text = new ReportSaveRequest();
        // userQuestion 은 번들에서 report block 에 실린다(textFields 가 아님).
        text.setUserQuestion(stringOr(reportBlock.get("userQuestion"), null));
        text.setSqlQuery(stringOr(textFields.get("sqlQuery"), null));
        text.setColumnMetadata(stringOr(textFields.get("columnMetadata"), null));
        text.setFormatFieldsJson(stringOr(textFields.get("formatFieldsJson"), null));
        text.setTemplateSource(stringOr(textFields.get("templateSource"), null));
        text.setDatasetsJson(rewriteDatasetsForImport(stringOr(textFields.get("datasetsJson"), null), placeholderToId));
        // 저장형태 통일 이전에 export 된 번들은 dataApi 를 flat 에만 싣고 datasetsJson 이 비어 있다. 승격을 Saved SQL 을
        // 다는 일보다 먼저 한다 — 승격된 flat 문장도 Saved SQL 을 받아야 한다. 저장의 writer 가 한 번 더 승격하지만 이미
        // 목록이 있으니 그대로 지난다.
        text.setDatasetsJson(bindStatementsToSavedSql(
                ReportCrudService.promoteFlatToDatasets(objectMapper, text, newBookmarkId, saved.getReportId()),
                userId, universeId, saved.getReportId()));
        ReportCrudService.writeTextFields(textStoreService, objectMapper, saved.getReportId(), text, newBookmarkId);

        if (setAsDashboard) {
            findDashboard(userId, universeId)
                    .ifPresent(existing -> {
                        dashboardRepository.delete(existing);
                        dashboardRepository.flush();
                    });
            dashboardRepository.save(DashboardConfig.builder()
                    .userId(userId)
                    .universeId(universeId)
                    .reportId(saved.getReportId())
                    .build());
        }

        return saved.getReportId();
    }

    // Saved SQL 없이 문장만 든 dataset(옛 보고서, 떠나온 환경의 id 를 뗀 것)에 문장 그대로의 Saved SQL 을 만들어 단다 — 달지
    // 않으면 갱신·재실행이 dataset list 의 문장을 번들 검사도 거치지 않은 채 inline SQL 로 돈다. 첨부 표 데이터셋은 다시 돌
    // 문장이 아니라 그대로 두고, 그 판정은 저장과 같이 받는 사람의 turn 으로 한다.
    @SuppressWarnings("unchecked")
    private String bindStatementsToSavedSql(String datasetsJson, String userId, Long universeId, Long reportId) {
        List<Object> datasets = parseDatasetsLenient(datasetsJson, reportId);
        if (datasets == null) return datasetsJson;
        List<Map<String, Object>> unbound = new ArrayList<>();
        for (Object ds : datasets) {
            if (!(ds instanceof Map)) continue;
            Map<String, Object> dsMap = (Map<String, Object>) ds;
            String sql = stringOr(dsMap.get("sqlQuery"), null);
            if (dsMap.get("bookmarkId") != null || sql == null || sql.isBlank()) continue;
            if (attachmentRows.isAttachment(attachmentProbe(dsMap, sql), userId)) continue;
            unbound.add(dsMap);
        }
        if (unbound.isEmpty()) return datasetsJson;
        // 번들의 Saved SQL 과 같은 검사 — 하나라도 자립하지 못하면 가져오기 전체가 거부된다(같은 트랜잭션이라 앞서 만든 행도 걷힌다).
        for (Map<String, Object> dsMap : unbound) {
            selfStandingSqlGuard.requireSelfStanding(userId, null, null, stringOr(dsMap.get("sqlQuery"), null));
        }
        for (Map<String, Object> dsMap : unbound) {
            String sql = stringOr(dsMap.get("sqlQuery"), null);
            Long id = savedSqlBindingService.createImportedReportSql(userId, universeId,
                    derivedCoordinate(sql, userId, universeId),
                    new ReportSqlContent(sql, sql, stringOr(dsMap.get("userQuestion"), null), "[]", null));
            savedSqlBindingService.markCoordinateChecked(id);
            savedSqlBindingService.recordMadeByReport(id, reportId);
            dsMap.put("bookmarkId", id);
        }
        try {
            return objectMapper.writeValueAsString(datasets);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "datasetsJson 직렬화 실패: " + e.getMessage());
        }
    }

    private static DatasetInfo attachmentProbe(Map<String, Object> dsMap, String sql) {
        DatasetInfo ds = new DatasetInfo();
        ds.setSqlQuery(sql);
        if (dsMap.get("sourceWorkflowId") instanceof String workflowId) ds.setSourceWorkflowId(workflowId);
        if (dsMap.get("sourceIndex") instanceof Number index) ds.setSourceIndex(index.intValue());
        return ds;
    }

    private Long derivedCoordinate(String sql, String userId, Long universeId) {
        Long derived = reportDatasetSource.derive(sql, userId, universeId);
        return derived != null ? derived : universeService.findSoleDbBindingIdForUniverse(universeId);
    }

    private Optional<DashboardConfig> findDashboard(String userId, Long universeId) {
        return dashboardRepository.findByUserIdAndUniverseId(userId, universeId);
    }

    private void validateBundleVersion(Map<String, Object> bundle) {
        Object v = (bundle == null) ? null : bundle.get("bundleVersion");
        if (!(v instanceof Number n) || n.intValue() > CURRENT_BUNDLE_VERSION
                || n.intValue() < 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지원하지 않는 bundle version: " + v);
        }
    }

    // 저장된 목록을 못 읽는 것을 "dataset 없음" 으로 보면 chip 과 Saved SQL 이 빠진 번들이 성공으로 나가고 복사본도 그렇게 태어난다.
    private List<Object> parseDatasetsForExport(String datasetsJson) {
        if (datasetsJson == null || datasetsJson.isBlank()) return null;
        try {
            return objectMapper.readValue(datasetsJson, new TypeReference<>() {});
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "datasetsJson 파싱 실패로 내보낼 수 없습니다: " + e.getMessage());
        }
    }

    private List<Object> parseDatasetsLenient(String datasetsJson, Long reportId) {
        if (datasetsJson == null || datasetsJson.isBlank()) return null;
        try {
            return objectMapper.readValue(datasetsJson, new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("datasetsJson 파싱 실패 (reportId={}): {}", reportId, e.toString());
            return null;
        }
    }

    private void collectBookmarkIds(List<Object> datasetsRaw, Set<Long> out) {
        if (datasetsRaw == null) return;
        for (Object ds : datasetsRaw) {
            if (!(ds instanceof Map<?, ?> dsMap)) continue;
            Object bm = dsMap.get("bookmarkId");
            if (bm instanceof Number n) out.add(n.longValue());
        }
    }

    @SuppressWarnings("unchecked")
    private String rewriteDatasetsForExport(List<Object> datasetsRaw, Map<Long, String> idToPlaceholder) {
        if (datasetsRaw == null) return null;
        try {
            List<Object> rewritten = new ArrayList<>(datasetsRaw.size());
            for (Object ds : datasetsRaw) {
                if (!(ds instanceof Map)) {
                    rewritten.add(ds);
                    continue;
                }
                Map<String, Object> dsMap = new LinkedHashMap<>((Map<String, Object>) ds);
                // CrudService가 저장 시 strip하지만 과거 누락된 row를 한 번 더 방어.
                dsMap.remove("rawData");
                Object bm = dsMap.get("bookmarkId");
                if (bm instanceof Number n) {
                    dsMap.put("bookmarkId", idToPlaceholder.get(n.longValue()));
                }
                rewritten.add(dsMap);
            }
            return objectMapper.writeValueAsString(rewritten);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "datasetsJson export 직렬화 실패: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private String rewriteDatasetsForImport(String datasetsJson, Map<String, Long> placeholderToId) {
        if (datasetsJson == null || datasetsJson.isBlank()) return datasetsJson;
        try {
            List<Object> datasets = objectMapper.readValue(datasetsJson, new TypeReference<>() {});
            List<Object> rewritten = new ArrayList<>(datasets.size());
            for (Object ds : datasets) {
                if (!(ds instanceof Map)) {
                    rewritten.add(ds);
                    continue;
                }
                Map<String, Object> dsMap = new LinkedHashMap<>((Map<String, Object>) ds);
                // 옛 export·손으로 고친 번들은 행을 실을 수 있다 — 여기서 실리면 refresh 도 걷지 않는다.
                dsMap.remove("rawData");
                Object bm = dsMap.get("bookmarkId");
                if (bm instanceof String s && s.startsWith(PLACEHOLDER_PREFIX)) {
                    Long newId = placeholderToId.get(s);
                    if (newId == null) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "datasetsJson에 정의되지 않은 placeholder: " + s);
                    }
                    dsMap.put("bookmarkId", newId);
                } else if (bm != null) {
                    // placeholder 가 아닌 값은 떠나온 환경의 id 다 — 받는 환경에서는 다른 사람의 행을 가리킬
                    // 수 있고, 그대로 두면 이 보고서를 지울 때 그 행이 함께 지워진다.
                    dsMap.put("bookmarkId", null);
                }
                rewritten.add(dsMap);
            }
            return objectMapper.writeValueAsString(rewritten);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "datasetsJson 파싱/직렬화 실패: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> expectMap(Object o, String name) {
        if (!(o instanceof Map)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "bundle." + name + " 누락 또는 형식 오류");
        }
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> expectList(Object o, String name) {
        if (o == null) return Collections.emptyList();
        if (!(o instanceof List)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "bundle." + name + " 형식 오류");
        }
        return (List<Map<String, Object>>) o;
    }

    private String stringOr(Object o, String fallback) {
        return (o instanceof String s) ? s : fallback;
    }
}
