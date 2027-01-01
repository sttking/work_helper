package com.daquv.quvi.service.report;

import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static com.daquv.quvi.fixture.JsonMaps.listAt;
import static com.daquv.quvi.fixture.JsonMaps.mapAt;

/**
 * Purpose: invariant — `ReportExportImportService` 의 report bundle (= 외부에 노출되는
 *          JSON envelope) format contract. 깨지면 기존 export 파일이 import 안 됨 (backward
 *          compat) + 다른 사용자에게 공유 시 data 무결성 깨짐.
 *            (1) `bundleVersion=1` envelope + `report` block (title/textFields/bookmarkPlaceholder/
 *                wasDashboard) + `bookmarks` list 형식
 *            (2) `$BOOKMARK_N` placeholder rewriting: report 의 bookmarkId 와 datasetsJson 안
 *                bookmark 참조가 모두 placeholder 로 변환되어 export 됨 (raw numeric ID 노출
 *                금지 — 다른 quvi-data 인스턴스에서 ID 충돌 차단)
 *            (3) import 시 placeholder → 새로 발급된 ID 로 remap, datasetsJson 안 ID 도 같이
 *                remap (둘이 어긋나면 chip → bookmark 참조 끊김). placeholder 가 아닌 id 는 받는
 *                환경의 남의 행을 가리킬 수 있어 싣지 않는다 — 실으면 그 보고서를 지울 때 그 행이 함께 지워진다
 *            (4) text_store 의 large field (`templateSource` > 4KB) 도 chunking 통과해 lossless
 *                roundtrip
 *            (5) `setAsDashboard=true` → `DashboardConfig` upsert / false → skip (export 한
 *                report 가 원래 dashboard 여도 importer 가 opt-out 가능 — wasDashboard 는
 *                정보 전달만)
 *            (6) Auth gate: `exportReport` 가 owner 아닌 사용자나 지금 그 Universe 에 서지 않은 사용자에게 NotFound — 운영자와 같은 접근 정책의 문(`requireWritable`).
 *                등급을 실은 호출(운영자 대리 편집)은 다른 축이라 여기서 다루지 않는다
 *
 *          Purpose: incident — `_existingDashboard_deletesAndFlushesBeforeInsert`. Hibernate 가
 *          delete+insert 를 같은 flush 에 묶어 INSERT 가 DELETE 보다 먼저 emit → `uq_dashboard
 *          _config_user_id_universe_id` violation. delete 후 `flush` 명시적으로 호출 보장 (InOrder
 *          verify). 회귀 시 dashboard 재설정이 prod 에서 실패.
 *
 *          Purpose: refactor-safety — invalid `bundleVersion` / 정의되지 않은 placeholder 사용
 *          → BusinessException (잘못된 파일을 silently 받아 corrupt report 생성 차단).
 *
 *          Purpose: invariant — 보고서 행은 데이터를 품지 않는다. 번들의 dataset 에 행(rawData)이
 *          실려 와도 import 는 그것을 dataset list 에 싣지 않는다 — refresh 가 그 list 를 다시 쓰지 않아
 *          한 번 실리면 보고서가 사는 내내 남는다. 걷힌 키(periodMode)도 저장과 같이 싣지 않는다 — 가져오기는 저장과
 *          같은 writer 로 쓴다.
 *
 *          Purpose: invariant — 가져오기와 복사는 Saved SQL 없이 문장만 든 dataset 을 남기지 않는다. 떠나온 환경의
 *          id 를 뗀 것도, 옛 보고서의 것도 그 문장 그대로의 Saved SQL 을 이 보고서가 만든 것으로 받는다 — 남으면 갱신과
 *          재실행이 번들 검사를 거치지 않은 문장을 inline SQL 로 돈다. 첨부 표 데이터셋은 다시 돌 문장이 아니라 그대로 둔다.
 *
 *          Purpose: invariant — 저장형태 통일 이전에
 *          export 된 번들(dataApi 가 flat 에만 있고 datasetsJson 이 없거나 빈 목록)의 import 는 1-element
 *          datasetsJson 으로 승격된다. 승격이 빠지면 오늘 만든 보고서가 flat-only 로 태어나
 *          이관 대상 집합이 닫히지 않는다.
 *
 *          Purpose: invariant — 가져오기와 복사가 만든 Saved SQL 은 좌표 바로잡기를 기다리지 않는다. 받는 쪽에서 유도한
 *          좌표는 그때 정한 것이라 그 자리에서 돌고, 같은 Universe 사본은 원본의 처지를 그대로 받는다 — 옛 저장이 기본 좌표에
 *          박은 원본의 사본만 원본처럼 한 번 옮겨질 수 있다.
 *
 * Rule: CR-C28, CR-I1, CR-I2, CR-I18, CR-I19, CR-I21
 */
class ReportExportImportServiceTest {

    private ReportRepository reportRepository;
    private SavedSqlRepository bookmarkRepository;
    private DashboardConfigRepository dashboardRepository;
    private FakeTextStoreService textStoreService;
    private ObjectMapper objectMapper;
    private ReportExportImportService service;
    private ReportCrudService crudService;
    private ReportAttachmentRows attachmentRows;

    // 번들은 출발 Universe 를 싣지 않는다 — 받는 사람의 Universe 로 태어난다. 둘을 다르게 두어야 그게 보인다.
    private static final Long SRC_UNIVERSE = 5L;
    private static final Long DST_UNIVERSE = 7L;

    private final AtomicLong reportIdSeq = new AtomicLong(1000);
    private final AtomicLong bookmarkIdSeq = new AtomicLong(2000);
    // Saved SQL 행의 made_by_report_id·coordinate_checked — 저장소가 mock 이라 UPDATE 문이 적은 값을 여기에 둔다.
    private final Map<Long, Long> madeByReport = new HashMap<>();
    private final Map<Long, Boolean> coordinateChecked = new HashMap<>();

    @BeforeEach
    void setUp() {
        reportRepository = mock(ReportRepository.class);
        bookmarkRepository = mock(SavedSqlRepository.class);
        when(bookmarkRepository.setMadeByReportId(any(), any())).thenAnswer(inv -> {
            madeByReport.put(inv.getArgument(0), inv.getArgument(1));
            return 1;
        });
        when(bookmarkRepository.madeByReportIdOf(any())).thenAnswer(inv -> madeByReport.get(inv.<Long>getArgument(0)));
        when(bookmarkRepository.setCoordinateChecked(any(), any())).thenAnswer(inv -> {
            coordinateChecked.put(inv.getArgument(0), inv.getArgument(1));
            return 1;
        });
        when(bookmarkRepository.coordinateCheckedOf(any()))
                .thenAnswer(inv -> coordinateChecked.get(inv.<Long>getArgument(0)));
        dashboardRepository = mock(DashboardConfigRepository.class);
        textStoreService = new FakeTextStoreService();
        objectMapper = new ObjectMapper();
        SettingService settingService = mock(SettingService.class);
        when(settingService.requireUniverseIdOf("bob")).thenReturn(DST_UNIVERSE);
        crudService = mock(ReportCrudService.class);
        attachmentRows = mock(ReportAttachmentRows.class);
        // 내보내기의 문은 접근 정책(소유자 + 지금 선 Universe)이다 — 여기서는 정책이 쓰는 같은 조회로 대신한다.
        when(crudService.requireWritable(anyLong(), any())).thenAnswer(inv ->
                reportRepository.findByReportIdAndUserIdAndUniverseId(
                        inv.getArgument(0), inv.<ReportActor>getArgument(1).userId(), SRC_UNIVERSE)
                        .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND)));
        service = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                textStoreService, objectMapper, settingService, mock(UniverseService.class),
                crudService, mock(ReportDatasetSource.class),
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), bindingService(settingService),
                attachmentRows);

        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> {
            Report r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "reportId", reportIdSeq.incrementAndGet());
            return r;
        });
        when(bookmarkRepository.save(any(SavedSql.class))).thenAnswer(inv -> {
            SavedSql b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "bookmarkId", bookmarkIdSeq.incrementAndGet());
            return b;
        });
    }

    // ===== single-bookmark report =====

    @Test
    void roundtrip_singleBookmark_preservesAllFields() throws Exception {
        Long sourceReportId = 100L;
        Long sourceBookmarkId = 500L;
        String sourceUser = "alice";
        Long sourceUniverse = SRC_UNIVERSE;

        Report srcReport = givenReport(sourceReportId, sourceUser, sourceUniverse,
                "월별 매출", "2025년 월별 매출 보여줘", sourceBookmarkId);
        SavedSql srcBookmark = givenBookmark(sourceBookmarkId, sourceUser, sourceUniverse,
                "2025년 월별 매출", "{\"fields\":[]}");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "100", "sqlQuery", "SELECT * FROM sales");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "100", "columnMetadata", "[{\"name\":\"m\"}]");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "100", "formatFieldsJson", "[]");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "100", "templateSource", "<div>view-spec</div>");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "100", "datasetsJson", "[]");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "500", "sqlTemplate", "SELECT {month}, sum(amt) FROM sales");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "500", "originalSql", "SELECT month, sum(amt) FROM sales");

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, sourceUser, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(sourceBookmarkId, sourceUser))
                .thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId(sourceUser, sourceUniverse))
                .thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(sourceReportId, sourceUser);

        assertThat(bundle.get("bundleVersion")).isEqualTo(1);
        Map<String, Object> reportBlock = mapAt(bundle, "report");
        assertThat(reportBlock.get("title")).isEqualTo("월별 매출");
        assertThat(reportBlock.get("bookmarkPlaceholder")).isEqualTo("$BOOKMARK_0");
        assertThat(reportBlock.get("wasDashboard")).isEqualTo(false);

        List<Map<String, Object>> bookmarks = listAt(bundle, "bookmarks");
        assertThat(bookmarks).hasSize(1);
        assertThat(bookmarks.get(0).get("placeholder")).isEqualTo("$BOOKMARK_0");
        assertThat(bookmarks.get(0).get("sqlTemplate")).isEqualTo("SELECT {month}, sum(amt) FROM sales");

        Long newReportId = service.importReport(bundle, "bob", false);
        assertThat(newReportId).isNotEqualTo(sourceReportId);

        ArgumentCaptor<Report> reportSaved = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(reportSaved.capture());
        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());

        Report saved = reportSaved.getValue();
        assertThat(saved.getTitle()).isEqualTo("월별 매출");
        assertThat(saved.getUserId()).isEqualTo("bob");
        assertThat(saved.getUniverseId()).isEqualTo(DST_UNIVERSE);
        assertThat(saved.getBookmarkId()).isEqualTo(bookmarkSaved.getValue().getBookmarkId());

        String newReportIdStr = String.valueOf(newReportId);
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, newReportIdStr, "sqlQuery"))
                .isEqualTo("SELECT * FROM sales");
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, newReportIdStr, "templateSource"))
                .isEqualTo("<div>view-spec</div>");
        // 빈 dataset list 와 flat 을 실은 번들도 dataset 을 flat 에만 남기지 않는다.
        List<Map<String, Object>> importedDs = importedDatasets(newReportId);
        assertThat(importedDs).hasSize(1);
        assertThat(importedDs.get(0).get("sqlQuery")).isEqualTo("SELECT * FROM sales");
        assertThat(((Number) importedDs.get(0).get("bookmarkId")).longValue())
                .isEqualTo(bookmarkSaved.getValue().getBookmarkId());

        String newBookmarkIdStr = String.valueOf(bookmarkSaved.getValue().getBookmarkId());
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, newBookmarkIdStr, "sqlTemplate"))
                .isEqualTo("SELECT {month}, sum(amt) FROM sales");
        assertThat(madeByReport.get(Long.valueOf(newBookmarkIdStr)))
                .as("가져온 저장된 SQL 은 가져온 보고서가 만든 것으로 남는다 — 같은 소유자의 다른 보고서가 받지 못한다")
                .isEqualTo(Long.valueOf(newReportIdStr));

        verify(dashboardRepository, never()).save(any());
    }

    // Purpose: invariant — 가져온 Saved SQL 은 보고서가 만든 것이고, 파라미터를 누가 정했는지를 원본과 같게 든다. 빠지면
    //          사람이 정한 파라미터가 받는 쪽에서 분석이 만든 것으로 읽힌다.
    @Test
    void roundtrip_carriesParameterOrigin_andImportsAsReportMade() {
        Report srcReport = givenReport(120L, "alice", SRC_UNIVERSE, "t", "q", 520L);
        SavedSql srcBookmark = givenBookmark(520L, "alice", SRC_UNIVERSE, "q", "[]");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "520", "sqlTemplate", "SELECT 1 FROM sales");
        ReflectionTestUtils.setField(srcBookmark, "parameterOrigin", ParameterOrigin.PERSON.name());
        when(reportRepository.findByReportIdAndUserIdAndUniverseId(120L, "alice", SRC_UNIVERSE)).thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(520L, "alice")).thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        service.importReport(service.exportReport(120L, "alice"), "bob", false);

        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());
        SavedSql imported = bookmarkSaved.getValue();
        assertThat(imported.getSource()).isEqualTo(SavedSqlSource.REPORT.name());
        assertThat(imported.getParameterOrigin()).isEqualTo(ParameterOrigin.PERSON.name());
    }

    @Test
    void import_unknownParameterOrigin_leavesTheSlotEmpty() {
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "sqlTemplate", "SELECT 1 FROM sales", "originalSql", "SELECT 1 FROM sales",
                        "parameterOrigin", "NOT_AN_ORIGIN")));

        service.importReport(bundle, "bob", false);

        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());
        assertThat(bookmarkSaved.getValue().getParameterOrigin())
                .as("모르는 값은 값이 없는 것과 같다 — 읽는 쪽이 출처로 정한다").isNull();
    }

    // ===== copy keeps the original's coordinate =====

    @Test
    void copyInTheSameUniverse_carriesTheOriginalsCoordinate_notARederivedOne() {
        Report srcReport = givenReport(110L, "alice", SRC_UNIVERSE, "월별 매출", "q", 510L);
        SavedSql srcBookmark = givenBookmark(510L, "alice", SRC_UNIVERSE, "q", "[]");
        ReflectionTestUtils.setField(srcBookmark, "universeSourceId", 42L);
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "110", "datasetsJson", "[]");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "510", "originalSql", "SELECT 1 FROM sales");
        when(bookmarkRepository.findByBookmarkIdAndUserId(510L, "alice")).thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId("alice", SRC_UNIVERSE)).thenReturn(Optional.empty());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("carol")).thenReturn(SRC_UNIVERSE);
        when(settings.requireUniverseIdOf("carol")).thenReturn(SRC_UNIVERSE);
        ReportCrudService crud = mock(ReportCrudService.class);
        when(crud.requireVisible(110L, ReportActor.owner("carol"))).thenReturn(srcReport);
        ReportExportImportService copier = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                textStoreService, objectMapper, settings, mock(UniverseService.class),
                crud, mock(ReportDatasetSource.class),
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), bindingService(settings),
                attachmentRows);

        copier.copyReport(110L, "carol");

        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());
        assertThat(bookmarkSaved.getValue().getUniverseSourceId()).isEqualTo(42L);
        when(reportRepository.findByReportIdAndUserIdAndUniverseId(110L, "alice", SRC_UNIVERSE)).thenReturn(Optional.of(srcReport));
        assertThat(listAt(service.exportReport(110L, "alice"), "bookmarks").get(0))
                .as("파일 번들에는 좌표가 실리지 않는다").doesNotContainValue(42L);
    }

    @Test
    void copyInTheSameUniverse_ofARowAwaitingTheCoordinateRepair_awaitsItToo() {
        assertThat(copiedRowIsChecked(false)).isFalse();
    }

    @Test
    void copyInTheSameUniverse_ofARowWhoseCoordinateWasSet_staysAtThatCoordinate() {
        assertThat(copiedRowIsChecked(true)).isTrue();
    }

    private boolean copiedRowIsChecked(boolean originalChecked) {
        Report srcReport = givenReport(111L, "alice", SRC_UNIVERSE, "월별 매출", "q", 511L);
        SavedSql srcBookmark = givenBookmark(511L, "alice", SRC_UNIVERSE, "q", "[]");
        ReflectionTestUtils.setField(srcBookmark, "universeSourceId", 42L);
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "111", "datasetsJson", "[]");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "511", "originalSql", "SELECT 1 FROM sales");
        when(bookmarkRepository.findByBookmarkIdAndUserId(511L, "alice")).thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId("alice", SRC_UNIVERSE)).thenReturn(Optional.empty());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("carol")).thenReturn(SRC_UNIVERSE);
        when(settings.requireUniverseIdOf("carol")).thenReturn(SRC_UNIVERSE);
        ReportCrudService crud = mock(ReportCrudService.class);
        when(crud.requireVisible(111L, ReportActor.owner("carol"))).thenReturn(srcReport);
        SavedSqlBindingService bindings = bindingService(settings);
        if (originalChecked) {
            bindings.markCoordinateChecked(511L);
        }
        ReportExportImportService copier = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                textStoreService, objectMapper, settings, mock(UniverseService.class),
                crud, mock(ReportDatasetSource.class),
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), bindings,
                attachmentRows);

        copier.copyReport(111L, "carol");

        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());
        return bindings.isCoordinateChecked(bookmarkSaved.getValue().getBookmarkId());
    }

    @Test
    void import_derivedCoordinate_isNotLeftForTheCoordinateRepair() {
        importedCoordinate(9L);

        ArgumentCaptor<SavedSql> saved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(saved.capture());
        assertThat(bindingService(mock(SettingService.class)).isCoordinateChecked(saved.getValue().getBookmarkId()))
                .as("유도는 Semantic Layer 를 따른다 — 바로잡기가 나중에 다시 유도하면 가져올 때 정한 좌표가 움직인다")
                .isTrue();
    }

    // Purpose: invariant — 가져온 Saved SQL 은 유도가 성립하면 그 좌표를 든다. 참조 테이블이 답하지 않아도 Universe 의
    //          DB Source 가 하나면 그것이 유도의 답이고, 소스가 여럿일 때만 좌표가 빈 행이 된다.
    @Test
    void import_tablesGiveNoAnswer_inASingleSourceUniverse_recordsThatDbSource() {
        assertThat(importedCoordinate(9L)).isEqualTo(9L);
    }

    @Test
    void import_tablesGiveNoAnswer_inAUniverseOfSeveralSources_leavesTheCoordinateEmpty() {
        assertThat(importedCoordinate(null)).isNull();
    }

    private Long importedCoordinate(Long soleDbSource) {
        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf("bob")).thenReturn(DST_UNIVERSE);
        UniverseService universes = mock(UniverseService.class);
        when(universes.findSoleDbBindingIdForUniverse(DST_UNIVERSE)).thenReturn(soleDbSource);
        // 참조 테이블이 Semantic Layer 에 없다 — 테이블로는 유도되지 않는다.
        ReportDatasetSource datasetSource = mock(ReportDatasetSource.class);
        when(datasetSource.derive(anyString(), anyString(), anyLong())).thenReturn(null);
        ReportExportImportService importer = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                textStoreService, objectMapper, settings, universes,
                crudService, datasetSource,
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), bindingService(settings),
                attachmentRows);
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "sqlTemplate", "SELECT 1 FROM raw_sales", "originalSql", "SELECT 1 FROM raw_sales")));

        importer.importReport(bundle, "bob", false);

        ArgumentCaptor<SavedSql> saved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(saved.capture());
        return saved.getValue().getUniverseSourceId();
    }

    // ===== multi-dataset placeholder rewriting =====

    @Test
    void roundtrip_multiDataset_rewritesBookmarkIdsInsideDatasetsJson() throws Exception {
        Long sourceReportId = 200L;
        Long bm1 = 501L;
        Long bm2 = 502L;
        String user = "alice";

        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE,
                "두 데이터셋", "보여줘", bm1);
        SavedSql sbm1 = givenBookmark(bm1, user, SRC_UNIVERSE, "Q1", "[]");
        SavedSql sbm2 = givenBookmark(bm2, user, SRC_UNIVERSE, "Q2", "[]");
        String datasetsJson = objectMapper.writeValueAsString(List.of(
                Map.of("label", "left", "bookmarkId", bm1),
                Map.of("label", "right", "bookmarkId", bm2)
        ));
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "200", "datasetsJson", datasetsJson);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "501", "sqlTemplate", "SELECT 1");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "502", "sqlTemplate", "SELECT 2");

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(bm1, user)).thenReturn(Optional.of(sbm1));
        when(bookmarkRepository.findByBookmarkIdAndUserId(bm2, user)).thenReturn(Optional.of(sbm2));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);

        Map<String, Object> reportBlock = mapAt(bundle, "report");
        Map<String, Object> textFields = mapAt(reportBlock, "textFields");
        String exportedDatasets = (String) textFields.get("datasetsJson");
        // Placeholders must appear, raw numeric IDs must not
        assertThat(exportedDatasets).contains("$BOOKMARK_0").contains("$BOOKMARK_1");
        assertThat(exportedDatasets).doesNotContain(String.valueOf(bm1));
        assertThat(exportedDatasets).doesNotContain(String.valueOf(bm2));

        List<Map<String, Object>> bookmarks = listAt(bundle, "bookmarks");
        assertThat(bookmarks).hasSize(2);

        Long newReportId = service.importReport(bundle, "bob", false);

        String imported = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(newReportId), "datasetsJson");
        List<Map<String, Object>> importedDs = objectMapper.readValue(imported, new TypeReference<>() {});
        assertThat(importedDs).hasSize(2);
        // bookmark ids in datasets must be remapped to new Long IDs (not strings, not old IDs)
        assertThat(importedDs.get(0).get("bookmarkId")).isInstanceOf(Number.class);
        assertThat(importedDs.get(1).get("bookmarkId")).isInstanceOf(Number.class);
        assertThat(((Number) importedDs.get(0).get("bookmarkId")).longValue()).isNotEqualTo(bm1);
        assertThat(((Number) importedDs.get(1).get("bookmarkId")).longValue()).isNotEqualTo(bm2);
        assertThat(importedDs.get(0).get("bookmarkId")).isNotEqualTo(importedDs.get(1).get("bookmarkId"));
    }

    // Purpose: invariant — 번들이 쓰는 placeholder 는 모두 bookmarks 에 정의된다. 찾지 못한 Saved SQL(지워졌거나 남의 것)을
    //          가리키는 dataset 은 id 를 떼고 나가고, 가져오기가 그 문장으로 Saved SQL 을 새로 단다 — placeholder 를 남기면
    //          그 번들의 가져오기와 복사가 매번 거부된다.
    @Test
    void roundtrip_datasetWhoseSavedSqlIsGone_leavesNoUndefinedPlaceholderAndGetsASavedSqlOfItsStatement() throws Exception {
        Report srcReport = givenReport(210L, "alice", SRC_UNIVERSE, "두 데이터셋", "보여줘", 601L);
        SavedSql kept = givenBookmark(602L, "alice", SRC_UNIVERSE, "Q2", "[]");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "210", "datasetsJson", objectMapper.writeValueAsString(List.of(
                Map.of("label", "gone", "sqlQuery", "SELECT a FROM sales", "bookmarkId", 601L),
                Map.of("label", "kept", "sqlQuery", "SELECT b FROM sales", "bookmarkId", 602L))));
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "602", "originalSql", "SELECT b FROM sales");
        when(reportRepository.findByReportIdAndUserIdAndUniverseId(210L, "alice", SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(601L, "alice")).thenReturn(Optional.empty());
        when(bookmarkRepository.findByBookmarkIdAndUserId(602L, "alice")).thenReturn(Optional.of(kept));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(210L, "alice");

        assertThat(listAt(bundle, "bookmarks")).extracting(bm -> bm.get("placeholder")).containsExactly("$BOOKMARK_0");
        Map<String, Object> reportBlock = mapAt(bundle, "report");
        assertThat(reportBlock.get("bookmarkPlaceholder")).isNull();
        List<Map<String, Object>> exportedDs = objectMapper.readValue(
                (String) mapAt(reportBlock, "textFields").get("datasetsJson"), new TypeReference<>() {});
        assertThat(exportedDs).extracting(ds -> ds.get("bookmarkId")).containsExactly(null, "$BOOKMARK_0");

        Long newReportId = service.importReport(bundle, "bob", false);

        List<Map<String, Object>> importedDs = importedDatasets(newReportId);
        assertThat(importedDs).allSatisfy(ds -> assertThat(ds.get("bookmarkId")).isInstanceOf(Number.class));
        String goneId = String.valueOf(((Number) importedDs.get(0).get("bookmarkId")).longValue());
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, goneId, "originalSql"))
                .isEqualTo("SELECT a FROM sales");
        assertThat(madeByReport.get(Long.valueOf(goneId))).isEqualTo(newReportId);
        assertThat(importedDs.get(0).get("bookmarkId")).isNotEqualTo(importedDs.get(1).get("bookmarkId"));
    }

    @Test
    void copy_ofAReportWhoseSavedSqlIsGone_succeeds() throws Exception {
        Report srcReport = givenReport(220L, "alice", SRC_UNIVERSE, "월별 매출", "q", 611L);
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "220", "datasetsJson", objectMapper.writeValueAsString(List.of(
                Map.of("label", "d", "sqlQuery", "SELECT amt FROM sales", "bookmarkId", 611L))));
        when(bookmarkRepository.findByBookmarkIdAndUserId(611L, "alice")).thenReturn(Optional.empty());
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("carol")).thenReturn(SRC_UNIVERSE);
        when(settings.requireUniverseIdOf("carol")).thenReturn(SRC_UNIVERSE);
        ReportCrudService crud = mock(ReportCrudService.class);
        when(crud.requireVisible(220L, ReportActor.owner("carol"))).thenReturn(srcReport);
        ReportExportImportService copier = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                textStoreService, objectMapper, settings, mock(UniverseService.class),
                crud, mock(ReportDatasetSource.class),
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), bindingService(settings),
                attachmentRows);

        Long copyId = copier.copyReport(220L, "carol");

        List<Map<String, Object>> copiedDs = importedDatasets(copyId);
        String id = String.valueOf(((Number) copiedDs.get(0).get("bookmarkId")).longValue());
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, id, "originalSql"))
                .isEqualTo("SELECT amt FROM sales");
    }

    @Test
    void exportReport_unparseableStoredDatasetsJson_isRefusedInsteadOfExportingWithoutDatasets() {
        // incident: 저장된 datasetsJson 을 못 읽으면 chip 과 Saved SQL 이 빠진 번들이 성공으로 나가고, 복사본도 그렇게 태어났다.
        Long reportId = 210L;
        String user = "alice";
        Report src = givenReport(reportId, user, SRC_UNIVERSE, "깨진 목록", "보여줘", null);
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "210", "datasetsJson", "[{\"bookmarkId\": 501");
        when(reportRepository.findByReportIdAndUserIdAndUniverseId(reportId, user, SRC_UNIVERSE)).thenReturn(Optional.of(src));

        assertThatThrownBy(() -> service.exportReport(reportId, user))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INTERNAL_ERROR));
    }

    // ===== 저장형태 통일 이전 번들 =====

    @Test
    void import_legacyBundleWithoutDatasetsJson_promotesFlatToOneElement() throws Exception {
        Long sourceReportId = 300L;
        Long sourceBookmarkId = 700L;
        String user = "alice";

        // 저장형태 통일 이전 보고서 — dataApi 가 flat 에만 있고 datasetsJson 이 없다.
        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE,
                "옛 보고서", "작년 매출 보여줘", sourceBookmarkId);
        SavedSql srcBookmark = givenBookmark(sourceBookmarkId, user, SRC_UNIVERSE, "작년 매출", "[]");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "300", "sqlQuery", "SELECT * FROM sales");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "300", "columnMetadata", "[{\"name\":\"amt\"}]");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, "700", "sqlTemplate", "SELECT * FROM sales");

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(sourceBookmarkId, user))
                .thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);
        Map<String, Object> reportBlock = (Map<String, Object>) bundle.get("report");
        Map<String, Object> textFields = (Map<String, Object>) reportBlock.get("textFields");
        assertThat(textFields.get("datasetsJson")).isNull();

        Long newReportId = service.importReport(bundle, "bob", false);

        // 오늘 만들어지는 보고서는 flat-only 로 태어나지 않는다 — 이관 대상 집합이 다시 열리면
        // flat 을 걷을 시점이 오지 않는다.
        String imported = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(newReportId), "datasetsJson");
        List<Map<String, Object>> importedDs = objectMapper.readValue(imported, new TypeReference<>() {});
        assertThat(importedDs).hasSize(1);
        assertThat(importedDs.get(0).get("sqlQuery")).isEqualTo("SELECT * FROM sales");
        assertThat(importedDs.get(0).get("userQuestion")).isEqualTo("작년 매출 보여줘");
        // bookmark 는 import 가 새로 만든 것이어야 한다 (원본 id 가 그대로 실리면 환경 간 dangling).
        assertThat(((Number) importedDs.get(0).get("bookmarkId")).longValue())
                .isNotEqualTo(sourceBookmarkId);
    }

    @Test
    void import_emptyDatasetListWithAFlatStatement_promotesItAndGivesItASavedSql() throws Exception {
        Map<String, Object> bundle = bundleWithDatasets(List.of());
        Map<String, Object> reportBlock = (Map<String, Object>) bundle.get("report");
        reportBlock.put("userQuestion", "지점별 매출");
        ((Map<String, Object>) reportBlock.get("textFields")).put("sqlQuery", "SELECT amt FROM sales");

        Long newReportId = service.importReport(bundle, "bob", false);

        // 빈 목록을 목록으로 받으면 dataset 이 flat 에만 남고, Saved SQL 없는 문장이 갱신에서 inline SQL 로 돈다.
        List<Map<String, Object>> importedDs = importedDatasets(newReportId);
        assertThat(importedDs).hasSize(1);
        assertThat(importedDs.get(0).get("sqlQuery")).isEqualTo("SELECT amt FROM sales");
        String bookmarkId = String.valueOf(((Number) importedDs.get(0).get("bookmarkId")).longValue());
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, bookmarkId, "originalSql"))
                .isEqualTo("SELECT amt FROM sales");
        assertThat(madeByReport.get(Long.valueOf(bookmarkId))).isEqualTo(newReportId);
    }

    // ===== large text roundtrip =====

    @Test
    void roundtrip_largeTemplateSource_preservedExactly() {
        Long sourceReportId = 400L;
        Long sourceBookmarkId = 600L;
        String user = "alice";

        // > 4KB to ensure multi-chunk path inside TextStoreService is exercised
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5000; i++) sb.append("x");
        String huge = sb.toString();

        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE,
                "큰 보고서", "?", sourceBookmarkId);
        SavedSql srcBookmark = givenBookmark(sourceBookmarkId, user, SRC_UNIVERSE, "?", "[]");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, "400", "templateSource", huge);

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(bookmarkRepository.findByBookmarkIdAndUserId(sourceBookmarkId, user))
                .thenReturn(Optional.of(srcBookmark));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);
        Long newReportId = service.importReport(bundle, "bob", false);

        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(newReportId), "templateSource"))
                .isEqualTo(huge);
    }

    // ===== dashboard flag =====

    @Test
    void importReport_setAsDashboardTrue_upsertsDashboard() {
        Long sourceReportId = 500L;
        String user = "alice";

        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE, "t", "q", null);

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(dashboardRepository.findByUserIdAndUniverseId(any(), any())).thenReturn(Optional.empty());

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);
        service.importReport(bundle, "bob", true);

        ArgumentCaptor<DashboardConfig> cfg = ArgumentCaptor.forClass(DashboardConfig.class);
        verify(dashboardRepository).save(cfg.capture());
        assertThat(cfg.getValue().getUserId()).isEqualTo("bob");
        assertThat(cfg.getValue().getUniverseId()).isEqualTo(DST_UNIVERSE);
    }

    @Test
    void importReport_setAsDashboardTrue_existingDashboard_deletesAndFlushesBeforeInsert() {
        // Regression: prior bug — Hibernate batched delete+insert in the same flush
        // and emitted INSERT before DELETE, violating uq_quvi_dashboard_config_user_id_universe_id.
        // Guard: delete must be flushed before the new save.
        Long sourceReportId = 550L;
        String user = "alice";

        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE, "t", "q", null);
        DashboardConfig existing = DashboardConfig.builder()
                .userId("bob").universeId(DST_UNIVERSE).reportId(999L).build();
        ReflectionTestUtils.setField(existing, "configId", 77L);

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(dashboardRepository.findByUserIdAndUniverseId(user, SRC_UNIVERSE))
                .thenReturn(Optional.empty());
        when(dashboardRepository.findByUserIdAndUniverseId("bob", DST_UNIVERSE))
                .thenReturn(Optional.of(existing));

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);
        service.importReport(bundle, "bob", true);

        InOrder order = inOrder(dashboardRepository);
        order.verify(dashboardRepository).delete(existing);
        order.verify(dashboardRepository).flush();
        order.verify(dashboardRepository).save(any(DashboardConfig.class));
    }

    @Test
    void importReport_setAsDashboardFalse_skipsDashboardEvenIfWasDashboard() {
        Long sourceReportId = 600L;
        String user = "alice";

        Report srcReport = givenReport(sourceReportId, user, SRC_UNIVERSE, "t", "q", null);
        DashboardConfig srcDash = DashboardConfig.builder()
                .userId(user).universeId(SRC_UNIVERSE).reportId(sourceReportId).build();

        when(reportRepository.findByReportIdAndUserIdAndUniverseId(sourceReportId, user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcReport));
        when(dashboardRepository.findByUserIdAndUniverseId(user, SRC_UNIVERSE))
                .thenReturn(Optional.of(srcDash));

        Map<String, Object> bundle = service.exportReport(sourceReportId, user);
        Map<String, Object> reportBlock = mapAt(bundle, "report");
        assertThat(reportBlock.get("wasDashboard")).isEqualTo(true);

        // importer opts out
        service.importReport(bundle, "bob", false);
        verify(dashboardRepository, never()).save(any());
    }

    // ===== validation =====

    // Purpose: invariant — 번들의 Saved SQL 파라미터는 선언과 같은 허용 목록·값 모양을 지난다(CR-I3). 네 type 밖의 값은
    //          거절된다 — 들이면 실행이 SERVER_RELATIVE 로 조용히 읽어 그 자리가 비거나 엉뚱한 날짜가 된다.
    @Test
    void importReport_parameterOutsideTheTypeWhitelist_isRefusedNamingIt() {
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "sqlTemplate", "SELECT * FROM sales WHERE ym = '{{period}}'",
                        "originalSql", "SELECT * FROM sales WHERE ym = '2025-01'",
                        "formatFieldsJson", "[{\"fieldName\":\"period\",\"type\":\"MONTH_PICKER\",\"originalValue\":\"2025-01\"}]")));

        assertThatThrownBy(() -> service.importReport(bundle, "bob", false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("period");
        verify(bookmarkRepository, never()).save(any());
    }

    @Test
    void importReport_validStoredParameters_areAccepted() {
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "sqlTemplate", "SELECT * FROM sales WHERE ym = '{{period}}'",
                        "originalSql", "SELECT * FROM sales WHERE ym = '2025-01'",
                        "formatFieldsJson", "[{\"fieldName\":\"period\",\"type\":\"DATE\",\"originalValue\":\"2025-01\"}]")));

        service.importReport(bundle, "bob", false);

        verify(bookmarkRepository).save(any());
    }

    // Purpose: invariant — 제품이 저장한 모양은 다시 들어온다. Data Endpoint 복사본은 선언 없는 날짜 자리({{today}})를, 분석 결과는
    //          템플릿이 쓰지 않는 SERVER_RELATIVE 항목을 그대로 저장하므로, 선언의 자리 맞물림 규칙을 번들에 대면 복사가 막힌다.
    @Test
    void importReport_endpointAndAnalysisShapedParameters_areAccepted() {
        Map<String, Object> endpointCopy = Map.of("placeholder", "$BOOKMARK_0",
                "sqlTemplate", "SELECT * FROM sales WHERE dt = '{{today}}' AND branch = '{{branch}}'",
                "originalSql", "SELECT * FROM sales WHERE dt = '20250101' AND branch = 'A'",
                "formatFieldsJson", "[{\"fieldName\":\"branch\",\"type\":\"STRING_ENUM\",\"originalValue\":\"A\","
                        + "\"values\":[\"A\",\"B\"]}]");
        Map<String, Object> analyzed = Map.of("placeholder", "$BOOKMARK_1",
                "sqlTemplate", "SELECT * FROM sales WHERE ym BETWEEN '{{period_start}}' AND '{{period_end}}'",
                "originalSql", "SELECT * FROM sales WHERE ym BETWEEN '202401' AND '202403'",
                "formatFieldsJson", "[{\"fieldName\":\"period\",\"type\":\"DATE_RANGE\","
                        + "\"originalValue\":\"[\\\"202401\\\",\\\"202403\\\"]\"},"
                        + "{\"fieldName\":\"today\",\"type\":\"SERVER_RELATIVE\",\"originalValue\":\"20250101\"}]");
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(endpointCopy, analyzed));

        service.importReport(bundle, "bob", false);

        verify(bookmarkRepository, times(2)).save(any());
    }

    @Test
    void importReport_unquotedStringEnum_isRefused() {
        Map<String, Object> bundle = Map.of("bundleVersion", 1,
                "report", Map.of("title", "t", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "sqlTemplate", "SELECT * FROM sales WHERE branch = {{branch}}",
                        "originalSql", "SELECT * FROM sales WHERE branch = A",
                        "formatFieldsJson", "[{\"fieldName\":\"branch\",\"type\":\"STRING_ENUM\","
                                + "\"originalValue\":\"A\",\"values\":[\"A\"]}]")));

        assertThatThrownBy(() -> service.importReport(bundle, "bob", false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("branch");
        verify(bookmarkRepository, never()).save(any());
    }

    @Test
    void importReport_invalidBundleVersion_throws() {
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("bundleVersion", 999);
        bad.put("report", new LinkedHashMap<>());
        bad.put("bookmarks", new ArrayList<>());

        assertThatThrownBy(() -> service.importReport(bad, "bob", false))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void importReport_missingPlaceholder_throws() {
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", 1);
        Map<String, Object> reportBlock = new LinkedHashMap<>();
        reportBlock.put("title", "x");
        reportBlock.put("bookmarkPlaceholder", "$BOOKMARK_99");  // not defined
        reportBlock.put("textFields", new LinkedHashMap<>());
        bundle.put("report", reportBlock);
        bundle.put("bookmarks", new ArrayList<>());

        assertThatThrownBy(() -> service.importReport(bundle, "bob", false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("bookmarkPlaceholder");
    }

    @Test
    void importReport_numericBookmarkIdInDatasets_isReplacedByASavedSqlOfItsStatement() throws Exception {
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", 1);
        Map<String, Object> reportBlock = new LinkedHashMap<>();
        reportBlock.put("title", "x");
        Map<String, Object> textFields = new LinkedHashMap<>();
        textFields.put("datasetsJson", objectMapper.writeValueAsString(
                List.of(Map.of("label", "d", "sqlQuery", "SELECT 1", "bookmarkId", 123))));
        reportBlock.put("textFields", textFields);
        bundle.put("report", reportBlock);
        bundle.put("bookmarks", new ArrayList<>());

        Long newReportId = service.importReport(bundle, "bob", false);

        String imported = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(newReportId), "datasetsJson");
        List<Map<String, Object>> importedDs = objectMapper.readValue(imported, new TypeReference<>() {});
        Long bookmarkId = ((Number) importedDs.get(0).get("bookmarkId")).longValue();
        assertThat(bookmarkId).isNotEqualTo(123L);
        assertThat(importedDs.get(0).get("sqlQuery")).isEqualTo("SELECT 1");
        assertThat(madeByReport.get(bookmarkId)).isEqualTo(newReportId);
    }

    @Test
    void importReport_datasetWithOnlyAStatement_getsAFixedSavedSqlMadeByThisReport() throws Exception {
        Long newReportId = service.importReport(bundleWithDatasets(List.of(
                Map.of("label", "d", "userQuestion", "지점별 매출", "sqlQuery", "SELECT amt FROM sales"))), "bob", false);

        List<Map<String, Object>> importedDs = importedDatasets(newReportId);
        Long bookmarkId = ((Number) importedDs.get(0).get("bookmarkId")).longValue();
        String id = String.valueOf(bookmarkId);
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, id, "originalSql"))
                .isEqualTo("SELECT amt FROM sales");
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, id, "sqlTemplate"))
                .isEqualTo("SELECT amt FROM sales");
        assertThat(textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, id, "originalQuestion"))
                .isEqualTo("지점별 매출");
        assertThat(madeByReport.get(Long.valueOf(id))).isEqualTo(newReportId);
        ArgumentCaptor<SavedSql> bookmarkSaved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(bookmarkSaved.capture());
        assertThat(bookmarkSaved.getValue().getUserId()).isEqualTo("bob");
        assertThat(bookmarkSaved.getValue().getUniverseId()).isEqualTo(DST_UNIVERSE);
    }

    @Test
    void importReport_datasetStatementThatReadsLoadedTables_isRefused() throws Exception {
        Map<String, Object> bundle = bundleWithDatasets(List.of(Map.of("label", "d", "sqlQuery",
                "SELECT s.branch_id FROM federation_sales s JOIN federation_targets t ON s.branch_id = t.branch_id")));

        assertThatThrownBy(() -> service.importReport(bundle, "bob", false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_sales");
        verify(bookmarkRepository, never()).save(any(SavedSql.class));
    }

    @Test
    void importReport_attachmentDataset_keepsItsStatementWithoutASavedSql() throws Exception {
        when(attachmentRows.isAttachment(any(), eq("bob"))).thenReturn(true);

        Long newReportId = service.importReport(bundleWithDatasets(List.of(Map.of("label", "d",
                "sqlQuery", "SELECT * FROM upload_t", "sourceWorkflowId", "wf-1", "sourceIndex", 0))), "bob", false);

        assertThat(importedDatasets(newReportId).get(0).get("bookmarkId")).isNull();
        verify(bookmarkRepository, never()).save(any(SavedSql.class));
    }

    private Map<String, Object> bundleWithDatasets(List<Map<String, Object>> datasets) throws Exception {
        Map<String, Object> textFields = new LinkedHashMap<>();
        textFields.put("datasetsJson", objectMapper.writeValueAsString(datasets));
        Map<String, Object> reportBlock = new LinkedHashMap<>();
        reportBlock.put("title", "x");
        reportBlock.put("textFields", textFields);
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", 1);
        bundle.put("report", reportBlock);
        bundle.put("bookmarks", new ArrayList<>());
        return bundle;
    }

    private List<Map<String, Object>> importedDatasets(Long reportId) throws Exception {
        return objectMapper.readValue(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(reportId), "datasetsJson"), new TypeReference<>() {});
    }

    @Test
    void importReport_rawDataInDatasets_isNotStoredOnReport() throws Exception {
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", 1);
        Map<String, Object> reportBlock = new LinkedHashMap<>();
        reportBlock.put("title", "x");
        Map<String, Object> textFields = new LinkedHashMap<>();
        Map<String, Object> rawData = Map.of(
                "columns", List.of(Map.of("name", "amt")),
                "rows", List.of(List.of(100), List.of(200)));
        textFields.put("datasetsJson", objectMapper.writeValueAsString(
                List.of(Map.of("label", "d", "sqlQuery", "SELECT 1", "rawData", rawData))));
        reportBlock.put("textFields", textFields);
        bundle.put("report", reportBlock);
        bundle.put("bookmarks", new ArrayList<>());

        Long newReportId = service.importReport(bundle, "bob", false);

        String imported = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(newReportId), "datasetsJson");
        List<Map<String, Object>> importedDs = objectMapper.readValue(imported, new TypeReference<>() {});
        // 저장과 같은 writer 를 지나 빈 칸(null)으로 남는다 — 행이 없으면 된다.
        assertThat(importedDs.get(0).get("rawData")).isNull();
        assertThat(importedDs.get(0).get("label")).isEqualTo("d");
        assertThat(importedDs.get(0).get("sqlQuery")).isEqualTo("SELECT 1");
    }

    @Test
    void importReport_retiredPeriodModeKey_isDroppedLikeSave() throws Exception {
        Long newReportId = service.importReport(bundleWithDatasets(List.of(
                Map.of("label", "A", "sqlQuery", "SELECT 1", "periodMode", "ROLLING"))), "bob", false);

        List<Map<String, Object>> importedDs = importedDatasets(newReportId);
        assertThat(importedDs.get(0)).doesNotContainKey("periodMode");
        assertThat(importedDs.get(0).get("label")).isEqualTo("A");
    }

    @Test
    void exportReport_otherUserReport_throwsNotFound() {
        when(reportRepository.findByReportIdAndUserIdAndUniverseId(eq(999L), anyString(), eq(SRC_UNIVERSE)))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.exportReport(999L, "alice"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void exportReport_ownerWhoMovedOutOfTheReportsUniverse_throwsNotFound() {
        // Universe 를 묻지 않는 소유자 조회는 다른 Universe 로 옮긴 사람에게 떠나온 Universe 의 자기 보고서를 내준다 — 접근 정책의 문을 지난다.
        doThrow(new BusinessException(ExceptionMessage.NOT_FOUND)).when(crudService).requireWritable(100L, ReportActor.owner("alice"));

        assertThatThrownBy(() -> service.exportReport(100L, "alice"))
                .isInstanceOf(BusinessException.class);
        verify(reportRepository, never()).findByReportIdAndUserIdAndUniverseId(anyLong(), anyString(), anyLong());
    }

    // ===== helpers =====

    private SavedSqlBindingService bindingService(SettingService settings) {
        return new SavedSqlBindingService(bookmarkRepository, mock(FormatFieldResolver.class), textStoreService,
                settings, mock(UniverseService.class), mock(SignalEventRecorder.class),
                new SelfStandingSqlGuard(mock(Nl2sqlResultStorageService.class), mock(SemanticService.class)), mock(WorkflowRepository.class),
                reportRepository, mock(DbBrowseService.class), mock(StatementSourcePlanner.class),
                mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class));
    }

    private Report givenReport(Long id, String userId, Long universeId,
                                     String title, String userQuestion, Long bookmarkId) {
        Report r = Report.builder()
                .userId(userId).universeId(universeId).title(title)
                .bookmarkId(bookmarkId).build();
        ReflectionTestUtils.setField(r, "reportId", id);
        // userQuestion 은 컬럼이 아니라 text_store(CUSTOM_REPORT) 에 있다 (v1.10.6).
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(id),
                "userQuestion", userQuestion);
        return r;
    }

    private SavedSql givenBookmark(Long id, String userId, Long universeId,
                                      String originalQuestion, String formatFieldsJson) {
        SavedSql b = SavedSql.builder()
                .userId(userId).universeId(universeId).build();
        ReflectionTestUtils.setField(b, "bookmarkId", id);
        // originalQuestion 은 컬럼이 아니라 text_store(SQL_BOOKMARK) 에 있다 (v1.10.6).
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(id),
                "originalQuestion", originalQuestion);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(id),
                "formatFields", formatFieldsJson);
        return b;
    }

    /** In-memory replacement for TextStoreService. Honors null/empty == delete semantics. */
    private static class FakeTextStoreService extends TextStoreService {
        private final Map<String, Map<String, String>> storage = new HashMap<>();

        FakeTextStoreService() {
            super(null);
        }

        @Override
        public void write(TextStoreEntityType entityType, String entityId, String fieldName, String text) {
            String key = entityType.code() + ":" + entityId;
            Map<String, String> fields = storage.computeIfAbsent(key, k -> new HashMap<>());
            if (text == null || text.isEmpty()) {
                fields.remove(fieldName);
            } else {
                fields.put(fieldName, text);
            }
        }

        @Override
        public void writeBatchFields(TextStoreEntityType entityType, String entityId,
                                     Map<String, String> textByFieldName) {
            textByFieldName.forEach((field, text) -> write(entityType, entityId, field, text));
        }

        @Override
        public String read(TextStoreEntityType entityType, String entityId, String fieldName) {
            Map<String, String> fields = storage.get(entityType.code() + ":" + entityId);
            return fields == null ? null : fields.get(fieldName);
        }

        @Override
        public Map<String, Map<String, String>> readBatchMultiField(
                TextStoreEntityType entityType, List<String> entityIds, List<String> fieldNames) {
            Map<String, Map<String, String>> result = new LinkedHashMap<>();
            for (String id : entityIds) {
                Map<String, String> fields = storage.getOrDefault(entityType.code() + ":" + id, Collections.emptyMap());
                Map<String, String> filtered = new LinkedHashMap<>();
                for (String fn : fieldNames) {
                    if (fields.containsKey(fn)) filtered.put(fn, fields.get(fn));
                }
                if (!filtered.isEmpty()) result.put(id, filtered);
            }
            return result;
        }
    }
}
