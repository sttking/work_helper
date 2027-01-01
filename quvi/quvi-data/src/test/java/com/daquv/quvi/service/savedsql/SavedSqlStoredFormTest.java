package com.daquv.quvi.service.savedsql;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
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
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.user.UserNameService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장 SQL 은 화면이 보낸 문장이 아니라, SQL 편집기가 같은 소스에서 돌릴 때의 이름 해소·Code Mapping 을 마친
 * 셰이핑 전 본문으로 보관된다. 화면이 Semantic Layer 이름으로 쓴 문장을 그대로 두면 semantic table·semantic column 이름이 바뀐 뒤
 * 저장물이 다른 것을 가리킨다. 실행 좌표가 비었으면 문장이 읽는 semantic table 의 소스에서, 소스가 비활성이어도 푼다. 권한
 * 셰이핑은 보관하지 않는다 — 다시 돌릴 때 그때의 사람으로 새로 건다. 지목 없는 저장은 문장이 읽는 semantic table 이 가리키는 소스를
 * 행의 실행 좌표로 남기고, 한 소스로 좁혀지지 않을 때만 비워 둔다. 파라미터·날짜 자리({{…}})는 풀지 않는다 — 풀면 저장한 날의
 * 값으로 굳어 다시 돌릴 때마다 그날의 행이 나온다.
 *
 * Rule: NR-I16, UNI-C6
 */
class SavedSqlStoredFormTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 7L;
    private static final Long COORDINATE = 3L;
    private static final Long DERIVED = 5L;
    private static final Long NEW_ID = 41L;
    private static final Long ROW_ID = 42L;
    private static final String AUTHORED = "SELECT 주문금액 FROM 주문 WHERE 주문상태 = '완료'";
    private static final String STORED_FORM = "SELECT ord_amt FROM sales.t_order WHERE ord_st_cd = 'C01'";
    private static final String AUTHORED_WITH_PLACES =
            "SELECT 주문금액 FROM 주문 WHERE 주문일 >= '{{today - 30}}' AND 주문일 < '{today}' AND 지역 = '{{region}}'";
    private static final String STORED_WITH_PLACES =
            "SELECT ord_amt FROM sales.t_order WHERE ord_dt >= '{{today - 30}}' AND ord_dt < '{today}' AND region_cd = '{{region}}'";
    private static final String SHAPED = STORED_FORM + " AND dept = 'D1'";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(11L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final Map<String, String> texts = new HashMap<>();
    private final SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
    private final DbSourceService connections = mock(DbSourceService.class);
    private final SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
    private final StatementSourcePlanner planner = mock(StatementSourcePlanner.class);

    @Test
    void aSavedQueryWrittenInSemanticLayerNamesIsStoredExpandedAndUnshaped() {
        SavedSqlResponse saved = service(rewritten(STORED_FORM, null)).save(request(AUTHORED), USER);

        assertThat(texts.get(key(saved.id()))).isEqualTo(STORED_FORM);
        assertThat(saved.sql()).as("화면이 받는 것도 보관한 형태다").isEqualTo(STORED_FORM);
    }

    @Test
    void anEditIsStoredExpandedOnTheRowsOwnCoordinate() {
        row(null);
        texts.put(key(ROW_ID), "SELECT 1");

        service(rewritten(STORED_FORM, null)).update(ROW_ID, request(AUTHORED), USER);

        assertThat(texts.get(key(ROW_ID))).isEqualTo(STORED_FORM);
    }

    @Test
    void savingTheSameStatementAgainOverARowStoredAsWrittenIsNotAnEdit() {
        SavedSql row = row("wf-1");
        texts.put(key(ROW_ID), AUTHORED);

        service(rewritten(STORED_FORM, null)).update(ROW_ID, request(AUTHORED), USER);

        assertThat(row.getSqlEdited()).isFalse();
        assertThat(texts.get(key(ROW_ID))).isEqualTo(STORED_FORM);
    }

    @Test
    void aStatementTheEditorWouldRefuseIsNotSaved() {
        SavedSqlService service = service(rewritten(null, "이 조회가 가리키는 테이블은 지금 연결된 DB Source 에 없습니다."));

        assertThatThrownBy(() -> service.save(request(AUTHORED), USER)).isInstanceOf(BusinessException.class);
        assertThat(texts).isEmpty();
    }

    @Test
    void aSaveWithoutACoordinateIsStoredExpandedOnTheDbSourceItsTablesLieOn() {
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        onlyDerivedSourceResolves();
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(null);

        SavedSqlResponse saved = service.save(request(AUTHORED), USER);

        assertThat(texts.get(key(saved.id()))).isEqualTo(STORED_FORM);
        assertThat(saved.universeSourceId())
                .as("semantic table 이 가리키는 소스가 행의 실행 좌표다 — 비워 두면 다시 돌릴 때마다 거절된다")
                .isEqualTo(DERIVED);
    }

    @Test
    void anEditOfARowWithoutACoordinateIsStoredExpandedOnTheDbSourceItsTablesLieOn() {
        SavedSql row = SavedSql.builder().userId(USER).universeId(UNIVERSE).source(SavedSqlSource.USER).build();
        when(bookmarks.findByBookmarkIdAndUserId(ROW_ID, USER)).thenReturn(Optional.of(row));
        texts.put(key(ROW_ID), "SELECT 1");
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        onlyDerivedSourceResolves();

        service.update(ROW_ID, request(AUTHORED), USER);

        assertThat(texts.get(key(ROW_ID))).isEqualTo(STORED_FORM);
        assertThat(row.getUniverseSourceId()).isNull();
    }

    @Test
    void aStatementWhoseTablesSpanDbSourcesIsKeptAsSent() {
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(null);

        SavedSqlResponse saved = service.save(request(AUTHORED), USER);

        assertThat(texts.get(key(saved.id()))).isEqualTo(AUTHORED);
        assertThat(saved.universeSourceId()).as("한 소스로 좁혀지지 않으면 좌표는 비워 둔다").isNull();
        verifyNoInteractions(gateway);
    }

    @Test
    void aRowOnAnInactiveDbSourceCanStillBeEditedAndIsStoredExpanded() {
        row(null);
        texts.put(key(ROW_ID), "SELECT 1");
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        when(connections.dbSourceOfBinding(anyString(), any())).thenReturn(Optional.of(DbSource.builder()
                .id(11L).dbType(DbType.POSTGRESQL).databaseName("db").status(DbSource.STATUS_DEACTIVE).build()));

        service.update(ROW_ID, request(AUTHORED), USER);

        assertThat(texts.get(key(ROW_ID))).isEqualTo(STORED_FORM);
    }

    @Test
    void aUniverseWithoutADbSourceKeepsTheStatementAsSent() {
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(null);

        SavedSqlResponse saved = service.save(request(AUTHORED), USER);

        assertThat(texts.get(key(saved.id()))).isEqualTo(AUTHORED);
    }

    @Test
    void aRowOfAnotherUniverseIsNotEditedAgainstTheCurrentSemanticLayer() {
        SavedSql row = SavedSql.builder().userId(USER).universeId(UNIVERSE + 1).source(SavedSqlSource.USER).build();
        when(bookmarks.findByBookmarkIdAndUserId(ROW_ID, USER)).thenReturn(Optional.of(row));
        texts.put(key(ROW_ID), "SELECT 1");
        SavedSqlService service = service(rewritten(STORED_FORM, null));

        assertThatThrownBy(() -> service.update(ROW_ID, request(AUTHORED), USER)).isInstanceOf(BusinessException.class);
        assertThat(texts.get(key(ROW_ID))).isEqualTo("SELECT 1");
    }

    @Test
    void aSavedQueryKeepsItsPlacesWhenSavedAndWhenEdited() {
        SavedSqlService service = service(SavedSqlStoredFormTest::expandAsOfToday);

        SavedSqlResponse saved = service.save(request(AUTHORED_WITH_PLACES), USER);
        assertThat(texts.get(key(saved.id()))).isEqualTo(STORED_WITH_PLACES);

        row(null);
        texts.put(key(ROW_ID), "SELECT 1");
        service.update(ROW_ID, request(AUTHORED_WITH_PLACES), USER);
        assertThat(texts.get(key(ROW_ID))).isEqualTo(STORED_WITH_PLACES);
    }

    @Test
    void aPlaceTheExpansionWouldChangeLeavesTheStatementAsWritten() {
        // 리터럴 밖의 자리 — sentinel 이 컬럼 이름으로 읽혀 한정된다.
        String bare = "SELECT 주문금액 FROM 주문 WHERE 주문일 = {{today}}";
        SavedSqlService service = service(sql -> expandAsOfToday(sql).replace("= __quvi", "= t_order.__quvi"));

        SavedSqlResponse saved = service.save(request(bare), USER);

        assertThat(texts.get(key(saved.id()))).isEqualTo(bare);
    }

    @Test
    void aStatementWithPlacesTheEditorWouldRefuseIsNotSaved() {
        SavedSqlService service = service(sql -> null);

        assertThatThrownBy(() -> service.save(request(AUTHORED_WITH_PLACES), USER))
                .isInstanceOf(BusinessException.class);
        assertThat(texts).isEmpty();
    }

    /** 관문처럼 날짜 자리를 오늘 값으로 메우고 이름을 푼다. */
    private static String expandAsOfToday(String sql) {
        return GoldSqlTemplateResolver.resolveWithTrace(sql).sql()
                .replace("주문금액", "ord_amt").replace("주문일", "ord_dt").replace("지역", "region_cd")
                .replace("주문", "sales.t_order");
    }

    private void onlyDerivedSourceResolves() {
        when(planner.deriveBinding(AUTHORED, USER, UNIVERSE)).thenReturn(DERIVED);
        when(connections.dbSourceOfBinding(anyString(), any())).thenReturn(Optional.empty());
        when(connections.dbSourceOfBinding(USER, DERIVED)).thenReturn(Optional.of(CONNECTION));
    }

    private SavedSql row(String workflowId) {
        SavedSql row = SavedSql.builder().userId(USER).universeId(UNIVERSE).universeSourceId(COORDINATE)
                .source(SavedSqlSource.USER).workflowId(workflowId).sqlEdited(false).build();
        when(bookmarks.findByBookmarkIdAndUserId(ROW_ID, USER)).thenReturn(Optional.of(row));
        return row;
    }

    private static SavedSqlSaveRequest request(String sql) {
        return new SavedSqlSaveRequest("월별 매출", sql, null, null, false, null);
    }

    private static String key(Long id) {
        return String.valueOf(id);
    }

    private static SemanticSqlGateway.Rewritten rewritten(String sql, String rejectReason) {
        return new SemanticSqlGateway.Rewritten(sql, rejectReason, List.of(), List.of(), Map.of(),
                Map.of(), Set.of(), null, null, null);
    }

    /** @param gate 관문이 받은 문장 → 이름 해소를 마친 문장. null 이면 거부 */
    private SavedSqlService service(UnaryOperator<String> gate) {
        SavedSqlService service = service(rewritten(STORED_FORM, null));
        when(gateway.rewrite(any())).thenAnswer(inv -> {
            String sql = gate.apply(((SemanticSqlRequest) inv.getArgument(0)).sql());
            return rewritten(sql, sql == null ? "거부" : null);
        });
        return service;
    }

    private SavedSqlService service(SemanticSqlGateway.Rewritten gateAnswer) {
        when(connections.dbSourceOfBinding(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(COORDINATE);
        // 유도되지 않는 문장이 기본이다 — mock 의 Long 기본값 0 은 있는 binding 으로 읽힌다.
        when(planner.deriveBinding(anyString(), anyString(), any())).thenReturn(null);
        when(gateway.rewrite(any())).thenReturn(gateAnswer);
        // 실행 국면까지 갔다면 셰이핑본이 나온다 — 그것이 보관되면 안 된다.
        when(gateway.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of(SHAPED), null, true, null, List.of(), false, false, List.of(), List.of(),
                List.of(), Set.of(), STORED_FORM, List.of()));

        when(bookmarks.save(any(SavedSql.class))).thenAnswer(inv -> {
            SavedSql b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "bookmarkId", NEW_ID);
            return b;
        });
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> texts.put(inv.getArgument(1), inv.getArgument(3))).when(textStore)
                .write(eq(TextStoreEntityType.SQL_BOOKMARK), anyString(),
                        eq(SavedSqlBindingService.FIELD_SQL_TEMPLATE), any());
        when(textStore.read(eq(TextStoreEntityType.SQL_BOOKMARK), anyString(),
                eq(SavedSqlBindingService.FIELD_SQL_TEMPLATE))).thenAnswer(inv -> texts.get(inv.getArgument(1)));

        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf(USER)).thenReturn(UNIVERSE);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);

        DbBrowseService dbBrowse = new DbBrowseService(connections, mock(UniverseSourceViewService.class), settings,
                mock(InformationSchemaService.class), mock(SqlExecutor.class), gateway,
                mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), mock(AccessShapingService.class),
                mock(ReverseCodeMappingApplier.class));
        return new SavedSqlService(bookmarks, mock(UserNameService.class), textStore, settings,
                mock(UniverseShareGate.class), connections, mock(SignalEventRecorder.class),
                mock(WorkflowRepository.class), mock(SelfStandingSqlGuard.class),
                mock(SavedSqlBindingService.class), dbBrowse, planner);
    }
}
