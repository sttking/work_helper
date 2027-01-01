package com.daquv.quvi.service.savedsql;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 데이터셋 정의와 Data Endpoint 의 저장 SQL 도 저장 SQL 과 같은 보관 형태(이름 해소·Code Mapping 을 마친
 * 셰이핑 전 본문)로 보관된다. 받은 그대로 두면 semantic table·semantic column 이름이 바뀐 뒤 보고서와 endpoint 가 다른 것을 가리킨다.
 * 실행 좌표가 비었으면 템플릿이 읽는 semantic table 의 소스에서, 소스가 비활성이어도 푼다. 파라미터·날짜 자리({{…}})는 풀지
 * 않는다 — 풀면 저장한 날의 값으로 굳는다.
 *
 * Rule: NR-I16
 */
class ReportDatasetAndEndpointStoredFormTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 7L;
    private static final Long COORDINATE = 3L;
    private static final Long NEW_ID = 41L;
    private static final String AUTHORED =
            "SELECT 주문금액 FROM 주문 WHERE 주문일 >= '{{start_date}}' AND 주문일 < '{{today}}' AND 접수일 = '{today}'";
    private static final String STORED_FORM =
            "SELECT ord_amt FROM sales.t_order WHERE ord_dt >= '{{start_date}}' AND ord_dt < '{{today}}' AND rcv_dt = '{today}'";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(11L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final Map<String, String> templates = new HashMap<>();
    private final SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
    private final SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final StatementSourcePlanner planner = mock(StatementSourcePlanner.class);

    @Test
    void aReportDatasetIsStoredExpandedWithItsPlacesKept() {
        SavedSqlBindingService service = service(ReportDatasetAndEndpointStoredFormTest::expand);

        SavedSqlBindingSaveResponse saved = service.save(reportDataset(AUTHORED), USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(STORED_FORM);
        assertThat(saved.getSqlTemplate()).as("화면이 받는 것도 보관한 형태다").isEqualTo(STORED_FORM);
    }

    @Test
    void theGatewayNeverSeesAPlaceItWouldFreezeToday() {
        Map<String, String> seen = new HashMap<>();
        SavedSqlBindingService service = service(sql -> {
            seen.put("sql", sql);
            return expand(sql);
        });

        service.save(reportDataset(AUTHORED), USER);

        assertThat(seen.get("sql")).doesNotContain("{{").doesNotContain("{today}");
    }

    @Test
    void aDataEndpointIsStoredExpandedWhenMadeAndWhenChanged() {
        SavedSqlBindingService service = service(ReportDatasetAndEndpointStoredFormTest::expand);

        Long id = service.saveEndpointSql(USER, COORDINATE, "월별 매출", AUTHORED, "[]");
        assertThat(templates.get(String.valueOf(id))).isEqualTo(STORED_FORM);

        SavedSql row = SavedSql.builder().userId(USER).universeId(UNIVERSE).universeSourceId(COORDINATE)
                .source(SavedSqlSource.ENDPOINT).build();
        ReflectionTestUtils.setField(row, "bookmarkId", 42L);
        when(bookmarks.findByBookmarkIdAndUserId(42L, USER)).thenReturn(Optional.of(row));
        service.updateEndpointSql(42L, USER, COORDINATE, "월별 매출", AUTHORED, "[]");
        assertThat(templates.get("42")).isEqualTo(STORED_FORM);
    }

    @Test
    void aStatementTheSingleSourceGateRefusesIsStillSavedAsWritten() {
        SavedSqlBindingService service = service(sql -> null);

        service.save(reportDataset(AUTHORED), USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(AUTHORED);
    }

    @Test
    void aPlaceTheGatewayChangedLeavesTheTemplateAsWritten() {
        SavedSqlBindingService service = service(sql -> expand(sql).replaceAll("__quvi_place_0__", "2026-01-01"));

        service.save(reportDataset(AUTHORED), USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(AUTHORED);
    }

    @Test
    void aTemplateWithoutACoordinateIsStoredExpandedOnTheDbSourceItsTablesLieOn() {
        SavedSqlBindingService service = service(ReportDatasetAndEndpointStoredFormTest::expand);
        when(universes.findSoleDbBindingIdForUniverse(UNIVERSE)).thenReturn(null);
        when(planner.deriveBinding(anyString(), eq(USER), eq(UNIVERSE))).thenReturn(COORDINATE);

        service.save(new SavedSqlBindingSaveRequest(AUTHORED, AUTHORED, "[]", "월별 매출", null, null, false, null),
                USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(STORED_FORM);
    }

    @Test
    void aTemplateWhoseTablesSpanDbSourcesIsKeptAsWritten() {
        SavedSqlBindingService service = service(ReportDatasetAndEndpointStoredFormTest::expand);
        when(universes.findSoleDbBindingIdForUniverse(UNIVERSE)).thenReturn(null);

        service.save(new SavedSqlBindingSaveRequest(AUTHORED, AUTHORED, "[]", "월별 매출", null, null, false, null),
                USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(AUTHORED);
    }

    @Test
    void aTemplateOnAnInactiveDbSourceIsStoredExpanded() {
        SavedSqlBindingService service = service(ReportDatasetAndEndpointStoredFormTest::expand);
        when(universes.dbConnectionForBinding(COORDINATE)).thenReturn(Optional.of(DbSource.builder()
                .id(11L).dbType(DbType.POSTGRESQL).databaseName("db").status(DbSource.STATUS_DEACTIVE).build()));

        service.save(reportDataset(AUTHORED), USER);

        assertThat(templates.get(String.valueOf(NEW_ID))).isEqualTo(STORED_FORM);
    }

    private static String expand(String sql) {
        return sql.replace("주문금액", "ord_amt").replace("주문일", "ord_dt").replace("접수일", "rcv_dt")
                .replace("주문", "sales.t_order");
    }

    private static SavedSqlBindingSaveRequest reportDataset(String sql) {
        return new SavedSqlBindingSaveRequest(sql, sql, "[]", "월별 매출", COORDINATE, null, false, null);
    }

    private static SemanticSqlGateway.Rewritten rewritten(String sql) {
        return new SemanticSqlGateway.Rewritten(sql, sql == null ? "거부" : null, List.of(), List.of(),
                Map.of(), Map.of(), Set.of(), null, null, null);
    }

    /** @param gate 관문이 받은 문장 → 이름 해소를 마친 문장. null 이면 거부 */
    private SavedSqlBindingService service(UnaryOperator<String> gate) {
        when(gateway.rewrite(any())).thenAnswer(inv -> rewritten(gate.apply(((SemanticSqlRequest) inv.getArgument(0)).sql())));
        when(universes.dbConnectionForBinding(COORDINATE)).thenReturn(Optional.of(CONNECTION));
        when(universes.universeIdOfBinding(COORDINATE)).thenReturn(UNIVERSE);
        // 유도되지 않는 문장이 기본이다 — mock 의 Long 기본값 0 은 있는 binding 으로 읽힌다.
        when(planner.deriveBinding(anyString(), anyString(), any())).thenReturn(null);

        when(bookmarks.save(any(SavedSql.class))).thenAnswer(inv -> {
            SavedSql b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "bookmarkId", NEW_ID);
            return b;
        });
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> templates.put(inv.getArgument(1), inv.getArgument(3))).when(textStore)
                .write(eq(TextStoreEntityType.SQL_BOOKMARK), anyString(),
                        eq(SavedSqlBindingService.FIELD_SQL_TEMPLATE), any());

        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf(USER)).thenReturn(UNIVERSE);

        DbBrowseService dbBrowse = new DbBrowseService(mock(DbSourceService.class),
                mock(UniverseSourceViewService.class), settings, mock(InformationSchemaService.class),
                mock(SqlExecutor.class), gateway, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class), mock(ReverseCodeMappingApplier.class));
        return new SavedSqlBindingService(bookmarks, mock(FormatFieldResolver.class), textStore, settings, universes,
                mock(SignalEventRecorder.class), mock(SelfStandingSqlGuard.class), mock(WorkflowRepository.class),
                mock(ReportRepository.class), dbBrowse, planner, mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class));
    }
}
