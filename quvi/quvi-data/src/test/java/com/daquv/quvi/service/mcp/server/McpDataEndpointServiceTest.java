package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.report.ReportWorkflowTracker;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.report.ReportDatasetMasker;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.service.report.RefreshSourceSlots;
import com.daquv.quvi.service.report.ReportWatermarkProbe;
import com.daquv.quvi.service.report.ReportWatermarkSuggester;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedStream;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — Data Endpoint는 부를 때마다 그 사람으로 다시 돌고(주인이 남긴 결과를 주인이 읽을 때 말고는), 남의 것은 없는 것과 같고, 실행 실패는
 * 빈 결과가 아니라 오류이며, 행은 가린 채 상한 안에서 나간다. 결과는 힙에 모으지 않는다 — 앞 limit 행만 들고 행 수는 끝까지
 * 세며, 기준 이상의 결과는 largeResult 로 표시한다. Access Rule 이 들어간 결과는 그렇다고 알리되 규칙 식·물리 이름은 내지 않는다.
 *
 * <p>파라미터를 든 endpoint 는 호출마다 받은 값으로, 빠진 값은 기본값으로 돈다. 맞지 않는 값은 다른 값으로 대신하지 않고
 * 거절하며 아무것도 돌지 않는다. 목록 값은 저장할 때 정한 것만, 글자는 선언한 길이 이하로 리터럴을 깰 글자 없이 따옴표 안의 자리에만,
 * 정수는 선언한 범위 안의 것만 따옴표 밖의 자리에 들어간다. 고쳐도 id 는 그대로이고,
 * 돌지 않는 정의로는 고쳐지지 않는다. 저장 SQL 이 생기기 전에 만든 endpoint 는 제 SQL 그대로 돈다. 직접 쓴 SELECT 는
 * ExecuteSql 이 열린 사람에게서만 받는다 — 닫힌 사람의 SELECT 는 만들기도 고치기도 거절되고 아무것도 돌지 않는다. 답 항목은
 * 데이터 표면의 AskData 로 시작한 제 turn 의 것만 받는다 — 채팅으로 선 제 turn 의 항목은 거절되고 아무것도 돌지 않는다.
 *
 * <p>실패는 거절(DB 의 문장 거부 포함)이면 그 문장을, 그 밖이면 원문 대신 일반 문장과 오류 ID 를 낸다. 권한 셰이핑의 거부(table
 * 거부·열람 컬럼 제한·규칙 적용 불가)는 실행 실패가 아니라 ExecuteSql 과 같은 등급 봉투로 낸다. Query Guard 의 BLOCK 도 실행
 * 실패가 아니라 거절이다 — 근거와 이 DB Source 에서 통과한 가장 가까운 안전 SQL 을 싣는다. Guard Rule 이 막은 거절만은 시간 초과
 * 예측이 아니라 규칙 거절 code 로, 어긴 규칙의 사유만 근거로 낸다.
 *
 * <p>만들기·고치기·부르기의 결과는 그때 돈 문장의 절별 분해를 싣는다 — Column Label 용 deep 키는 뺀다.
 *
 * <p>주인의 예약 갱신(배경 갱신)은 보고서 자동 갱신의 규칙을 지킨다 — 배포의 창 밖이면, 그 DB Source 의 배경 갱신이 보고서의 것과 함께 센
 * 상한에 찼으면, 감시 대상 가운데 그 endpoint 가 읽는 것의 watermark 가 남긴 결과의 것과 같으면 돌지 않고 까닭을 내며 남긴 결과는 그대로다.
 * 사람의 새로고침은 그 규칙을 받지 않는다. 예약 갱신은 주인만, 값 없이 부른다.
 *
 * <p>저장 SQL 이 돌 소스는 보고서 데이터셋 실행과 같은 해석으로 정한다 — 부르는 사람이 지금 선 Universe 가 아니라 저장한
 * Universe 로 확인하고 유도하며, 유도되지 않으면 거절한다. 그와 별개로 부르는 사람이 저장한 Universe 에 지금 서 있지 않으면
 * 아무것도 돌지 않고 거절되며, 남긴 결과도 읽지 못한다. 저장하면 좌표가 비는 정의는 만들기·고치기에서 표본을 돌리기 전에 거절된다.
 *
 * <p>공유받은 사람은 소유자의 문장과 DB Source 를 자기 자신으로 돌린다 — 소유자로 돌지 않는다. 공유받지 않은 사람에게는 없는
 * endpoint 와 같고, 공유받은 사람은 고치지도 지우지도 못하며, 공유를 내리면 다시 없는 것이 된다. Universe 전체 공유는 운영자만 열고,
 * 그 Universe 에 지금 선 사람만 부른다. 지정 공유는 그 Universe 의 계정에게만 열린다. 공유받은 도구는 제 도구 뒤에 서고, 이미 선
 * 이름과 겹치면 이름을 바꾸지 않고 목록에서만 빠진다 — 그래도 endpointId 로는 부른다. 만들기·고치기의 결과도 목록처럼 공유
 * 범위를 싣고, 받는 사람 목록은 소유자에게만 간다.
 *
 * <p>보고서의 Saved SQL 로 만든 endpoint 는 그 Saved SQL 의 문장·선언·저장된 DB Source 를 그대로 쓴다 — 호출자 자신의 보고서가 만든
 * 것만, 다른 정의와 함께 주지 않고, ExecuteSql 이 닫혀 있어도 받는다.
 *
 * <p>옮긴 보고서의 dataset 이 된 endpoint 는 남긴 결과 칸의 표시로 그 보고서를 가리키고, 소유자의 첫 읽기가 그 보고서의 저장된 행을 가린 채
 * 결과로 남긴다 — SQL 을 돌리지 않는다. 남의 보고서·공유받은 사람·고친 정의·달라진 열·읽지 못한 행은 이 길을 타지 않고 돈다.
 *
 * Rule: AR-I17, AS-I9, AS-I16, MF-I8, MSF-DC4, MSF-ID11, MSF-IR1, MSF-IR2, MSF-IR3, MSF-IR8, MSF-IR9, MSF-IR11, MSF-IR12, QB-I9, SS-I9, UNI-C15, UNI-I3, YJ-Q005, YJ-Q049
 */
class McpDataEndpointServiceTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";
    private static final String CAROL = "carol";
    private static final String DAVE = "dave";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("amount", ColumnType.INTEGER));

    private final Map<String, String> memory = new HashMap<>();
    private final Map<Long, Object[]> savedSql = new HashMap<>();
    private final EndpointRowsInMemory rows = new EndpointRowsInMemory();
    private final List<String> ranSql = new ArrayList<>();
    // 실행 코어가 받은 신원 — 셰이핑·마스킹은 이 사람으로 걸린다.
    private final List<String> ranAs = new ArrayList<>();
    // 저장 SQL 의 해석이 내는 소스 — 기록된 좌표의 것, 좌표가 비었을 때 저장한 Universe 의 하나뿐인 것(없으면 null)
    private final DbSource recordedSource = mock(DbSource.class);
    private DbSource soleSourceOfSavedUniverse;
    private final Map<String, Long> standsIn = new HashMap<>(Map.of(ALICE, 1L, BOB, 1L));
    private DbSourceService connections;
    private ReportDatasetSource coordinates;
    private FederationQueryExecutor executor;
    private SavedSqlBindingService bookmarks;
    private McpDataEndpointStore store;
    private McpDataEndpointService service;
    private McpDataPlaneService dataPlane;
    private Nl2sqlResultStorageService resultStorage;
    private AskDataStore askDataStore;
    private WorkflowRepository turnRows;
    private final SavedSqlRepository savedSqlRows = mock(SavedSqlRepository.class);
    private final ExecutorService otherCaller = Executors.newSingleThreadExecutor();
    private Runnable whileSqlRuns = () -> { };
    // 실행 코어가 그 문장을 푼 절별 분해 — null 이면 분해하지 못한 문장이다.
    private JsonNode ranBreakdown;

    @AfterEach
    void tearDown() {
        otherCaller.shutdownNow();
    }

    @BeforeEach
    void setUp() {
        TextStoreService text = mock(TextStoreService.class);
        doAnswer(i -> memory.put(key(i.getArgument(0), i.getArgument(1), i.getArgument(2)), i.getArgument(3)))
                .when(text).write(any(), anyString(), anyString(), anyString());
        when(text.read(any(), anyString(), anyString()))
                .thenAnswer(i -> memory.get(key(i.getArgument(0), i.getArgument(1), i.getArgument(2))));
        when(text.readBatch(any(), anyList(), anyString())).thenAnswer(i -> {
            Map<String, String> found = new HashMap<>();
            for (String id : i.<List<String>>getArgument(1)) {
                String value = memory.get(key(i.getArgument(0), id, i.getArgument(2)));
                if (value != null) {
                    found.put(id, value);
                }
            }
            return found;
        });
        when(text.readBatchMultiField(any(), anyList(), anyList())).thenAnswer(i -> {
            Map<String, Map<String, String>> found = new HashMap<>();
            for (String id : i.<List<String>>getArgument(1)) {
                for (String field : i.<List<String>>getArgument(2)) {
                    String value = memory.get(key(i.getArgument(0), id, field));
                    if (value != null) {
                        found.computeIfAbsent(id, k -> new HashMap<>()).put(field, value);
                    }
                }
            }
            return found;
        });
        doAnswer(i -> {
            String prefix = i.getArgument(0) + "|" + i.getArgument(1) + "|";
            memory.keySet().removeIf(k -> k.startsWith(prefix));
            return null;
        }).when(text).deleteByEntity(any(), anyString());
        doAnswer(i -> memory.remove(key(i.getArgument(0), i.getArgument(1), i.getArgument(2))) != null)
                .when(text).deleteByField(any(), anyString(), anyString());

        connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), eq(7L))).thenReturn(Optional.of(mock(DbSource.class)));

        coordinates = mock(ReportDatasetSource.class);
        when(coordinates.forSave(anyString(), anyString(), any(), any(), any())).thenReturn(7L);

        executor = mock(FederationQueryExecutor.class);
        bookmarks = savedSqlInMemory();
        store = new McpDataEndpointStore(rows.repository, rows.toolNames, rows.shareTargets, text, bookmarks);
        dataPlane = mock(McpDataPlaneService.class);
        when(dataPlane.executeSqlOpenTo(anyString())).thenReturn(true);
        resultStorage = mock(Nl2sqlResultStorageService.class);
        turnRows = AskDataTurnMarks.inMemory();
        askDataStore = new AskDataStore(text, null, turnRows);
        service = serviceWith(0L);
    }

    private McpDataEndpointService serviceWith(long largeResultRows) {
        McpDataEndpointService built = new McpDataEndpointService(store,
                new McpDataEndpointSqlSource(resultStorage, askDataStore,
                        new SequenceComposer(resultStorage, executor), dataPlane,
                        new SelfStandingSqlGuard(resultStorage, mock(SemanticService.class)), savedSqlRows, bookmarks),
                connections, new MaskedHeadRunner(executor, new ReportDatasetMasker(null)), MAPPER, bookmarks, new FormatFieldResolver(MAPPER),
                coordinates, new TransactionTemplate(mock(PlatformTransactionManager.class)), settings(), mock(LeaseService.class),
                largeResultRows);
        built.setSigningKey(new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null));
        return built;
    }

    private SettingService settings() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenAnswer(i -> standsIn.get((String) i.getArgument(0)));
        return settings;
    }

    // 저장 SQL 의 Data Endpoint 몫 — 소유자별로 갈리고, 지우면 사라진다.
    private SavedSqlBindingService savedSqlInMemory() {
        SavedSqlBindingService bookmarks = mock(SavedSqlBindingService.class);
        when(bookmarks.saveEndpointSql(anyString(), any(), any(), anyString(), anyString())).thenAnswer(i -> {
            long id = rows.create(i.getArgument(0), i.getArgument(1), i.getArgument(2));
            savedSql.put(id, new Object[] {i.getArgument(0),
                    new SavedSqlBindingService.EndpointSql(id, i.getArgument(3), i.getArgument(4), i.getArgument(1),
                            standsIn.get((String) i.getArgument(0)))});
            return id;
        });
        doAnswer(i -> {
            Long id = i.getArgument(0);
            rows.repoint(id, i.getArgument(2), i.getArgument(3));
            savedSql.put(id, new Object[] {i.getArgument(1),
                    new SavedSqlBindingService.EndpointSql(id, i.getArgument(4), i.getArgument(5), i.getArgument(2),
                            standsIn.get((String) i.getArgument(1)))});
            return null;
        }).when(bookmarks).updateEndpointSql(any(), anyString(), any(), any(), anyString(), anyString());
        when(bookmarks.endpointSql(any(), anyString())).thenAnswer(i -> {
            Object[] row = savedSql.get((Long) i.getArgument(0));
            return row != null && row[0].equals(i.getArgument(1))
                    ? Optional.of((SavedSqlBindingService.EndpointSql) row[1]) : Optional.empty();
        });
        doAnswer(i -> {
            Object[] row = savedSql.get((Long) i.getArgument(0));
            if (row != null && row[0].equals(i.getArgument(1))) {
                savedSql.remove((Long) i.getArgument(0));
            }
            rows.remove(i.getArgument(0), i.getArgument(1));
            return null;
        }).when(bookmarks).deleteEndpointSql(any(), anyString());
        when(bookmarks.resolveExecutionTarget(any(), anyString())).thenAnswer(i -> {
            Object[] row = savedSql.get((Long) i.getArgument(0));
            if (row == null || !row[0].equals(i.getArgument(1))) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND);
            }
            if (((SavedSqlBindingService.EndpointSql) row[1]).universeSourceId() != null) {
                return recordedSource;
            }
            if (soleSourceOfSavedUniverse == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "어느 DB Source 에서 돌릴지 알 수 없습니다.");
            }
            return soleSourceOfSavedUniverse;
        });
        return bookmarks;
    }

    // 2026-11-05 테스트다큐브 #2859: Access Rule 로 0행이 된 CallDataEndpoint 응답에 고지가 없어 데이터 없음과 구분되지 않았다.
    @Test
    void aResultAnAccessRuleNarrowedSaysSoWithoutTheRuleExpression() throws Exception {
        List<AccessShaper.AppliedRule> applied = List.of(new AccessShaper.AppliedRule(
                "SALES_MONTHLY", "WHERE", "STORE_CD = '00002'", "매출", "대전 매출만"));
        feed(rows(row("kim", 1)), Map.of(), false, applied);
        JsonNode saved = MAPPER.readTree(text(service.save(ALICE, Map.of("question", "q", "sql", "select 1"), "wf")));
        assertThat(saved.path("notices").path("access").path(0).asText()).contains("권한 범위");
        assertThat(saved.path("accessRules").path(0).path("table").asText()).isEqualTo("매출");

        feed(rows(), Map.of(), false, applied);
        JsonNode run = runOk(ALICE, saved.path("endpointId").asText(), null);
        assertThat(run.path("rowCount").asLong()).isZero();
        assertThat(run.path("notices").path("access").path(0).asText()).contains("권한 범위");
        assertThat(run.path("accessRules").path(0).path("type").asText()).isEqualTo("WHERE");
        assertThat(run.path("accessRules").path(0).path("description").asText()).isEqualTo("대전 매출만");
        assertThat(run.toString()).doesNotContain("STORE_CD", "SALES_MONTHLY");

        returnRows(rows());
        JsonNode plain = runOk(ALICE, saved.path("endpointId").asText(), null);
        assertThat(plain.has("notices")).isFalse();
        assertThat(plain.has("accessRules")).isFalse();
    }

    @Test
    void createUpdateAndCallCarryTheBreakdownOfTheSqlTheyRanWithoutTheDeepKey() throws Exception {
        ObjectNode breakdown = MAPPER.createObjectNode();
        breakdown.putArray("filters").addObject().put("column", "region").put("op", "=").put("value", "east");
        breakdown.put("partial", false);
        breakdown.putObject("deep").putArray("metrics");
        ranBreakdown = breakdown;
        returnRows(rows(row("kim", 1)));
        String sql = "select name, amount from t where region = 'east'";

        JsonNode saved = MAPPER.readTree(text(service.save(ALICE, Map.of("question", "q", "sql", sql), "wf")));
        String endpointId = saved.path("endpointId").asText();
        JsonNode updated = MAPPER.readTree(text(service.update(ALICE, Map.of("endpointId", endpointId, "sql", sql),
                "wf")));
        JsonNode called = runOk(ALICE, endpointId, null);

        for (JsonNode result : List.of(saved, updated, called)) {
            JsonNode shown = result.path("queryBreakdown");
            assertThat(shown.path("filters").path(0).path("column").asText()).as(result.toString()).isEqualTo("region");
            assertThat(shown.has("partial")).isTrue();
            assertThat(shown.has("deep")).isFalse();
        }
        assertThat(breakdown.has("deep")).as("the executor's breakdown is not edited in place").isTrue();

        ranBreakdown = null;
        assertThat(runOk(ALICE, endpointId, null).has("queryBreakdown")).isFalse();
    }

    // 보고서를 앱으로 옮길 때: 문장의 테이블로 좌표를 다시 유도하면 소스가 여럿인 Universe 에서 보고서와 다른 DB 로 간다.
    @Test
    void anEndpointMadeFromASavedSqlRunsOnTheDbSourceThatSavedSqlWasSavedOn() throws Exception {
        SavedSql report = mock(SavedSql.class);
        when(report.getBookmarkId()).thenReturn(41L);
        when(report.getUniverseSourceId()).thenReturn(9L);
        when(report.resolveSource()).thenReturn(SavedSqlSource.REPORT);
        when(savedSqlRows.findByBookmarkIdAndUserId(41L, ALICE)).thenReturn(Optional.of(report));
        // 보고서가 이미 돌리던 SQL 을 옮기는 것이라 ExecuteSql 이 닫혀 있어도 받는다.
        when(dataPlane.executeSqlOpenTo(ALICE)).thenReturn(false);
        when(bookmarks.reportSqlContentOf(report)).thenReturn(new SavedSqlBindingService.ReportSqlContent(
                "select name, amount from t where m = '{{month}}' and d <= {{this_month}}",
                "select name, amount from t where m = '2026-01'", "Sales by month",
                "[{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"2026-01\"},"
                        + "{\"fieldName\":\"this_month\",\"type\":\"SERVER_RELATIVE\",\"originalValue\":\"\"}]", null));
        when(connections.dbSourceForTurn(anyString(), eq(9L))).thenReturn(Optional.of(mock(DbSource.class)));
        returnRows(rows(row("kim", 1)));

        JsonNode saved = service.save(ALICE, Map.of("question", "Sales by month", "savedSqlId", 41), "wf");

        assertThat(saved.path("isError").asBoolean()).as(text(saved)).isFalse();
        long made = savedSql.keySet().iterator().next();
        SavedSqlBindingService.EndpointSql stored = (SavedSqlBindingService.EndpointSql) savedSql.get(made)[1];
        // 문장의 테이블이 가리키는 소스(7)가 아니라 그 Saved SQL 에 저장된 소스(9)다.
        assertThat(stored.universeSourceId()).isEqualTo(9L);
        assertThat(stored.sqlTemplate()).contains("{{month}}");
        // 서버가 매번 계산하는 날짜식 자리는 선언으로 옮기지 않는다.
        assertThat(stored.formatFieldsJson()).contains("month").doesNotContain("SERVER_RELATIVE");
    }

    @Test
    void aSavedSqlIdIsOneOfTheCallersReportsAndGivenAlone() throws Exception {
        assertThat(text(service.save(ALICE, Map.of("question", "q", "savedSqlId", 77), "wf")))
                .contains("not a Saved SQL of one of your reports");
        assertThat(text(service.save(ALICE, Map.of("question", "q", "savedSqlId", 77, "sql", "select 1"), "wf")))
                .contains("give 'savedSqlId' alone");
        // 대화에서 저장한 것은 ExecuteSql 관문을 지나지 않은 문장일 수 있다 — 보고서가 만든 것만 받는다.
        SavedSql fromChat = mock(SavedSql.class);
        when(fromChat.resolveSource()).thenReturn(SavedSqlSource.USER);
        when(savedSqlRows.findByBookmarkIdAndUserId(78L, ALICE)).thenReturn(Optional.of(fromChat));
        assertThat(text(service.save(ALICE, Map.of("question", "q", "savedSqlId", 78), "wf")))
                .contains("not a Saved SQL of one of your reports");
        assertThat(savedSql).isEmpty();
        assertThat(ranSql).isEmpty();
    }

    @Test
    void aDataEndpointRunsAgainOnEveryCallAndNothingIsCached() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");

        returnRows(rows(row("kim", 1)));
        assertThat(runOk(ALICE, endpointId, null).path("rows").path(0).path("amount").asInt()).isEqualTo(1);
        returnRows(rows(row("kim", 2)));
        assertThat(runOk(ALICE, endpointId, null).path("rows").path(0).path("amount").asInt()).isEqualTo(2);
    }

    @Test
    void theOwnerReadsTheKeptRowsWithoutARun_andARefreshReplacesThemOnlyWhenItRuns() throws Exception {
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from t");

        JsonNode first = snapshotCall(ALICE, id, "read", null);
        assertThat(first.path("fromSnapshot").asBoolean()).isFalse();
        int runs = ranSql.size();

        returnRows(rows(row("kim", 2)));
        JsonNode kept = snapshotCall(ALICE, id, "read", null);
        assertThat(kept.path("fromSnapshot").asBoolean()).isTrue();
        assertThat(kept.path("rows").path(0).path("amount").asInt()).isEqualTo(1);
        assertThat(ranSql).as("reading the kept rows runs nothing").hasSize(runs);

        JsonNode refreshed = snapshotCall(ALICE, id, "refresh", null);
        assertThat(refreshed.path("rows").path(0).path("amount").asInt()).isEqualTo(2);
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(2);

        doThrow(new RuntimeException("db down")).when(executor)
                .executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
        JsonNode failed = service.run(ALICE, Map.of("endpointId", id, "snapshot", "refresh"), "wf");
        assertThat(failed.path("isError").asBoolean()).isTrue();
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt())
                .as("a failed refresh keeps the last result").isEqualTo(2);
    }

    @Test
    void aSharedCallerNeverGetsTheOwnersKeptRows_andAChangedDefinitionIsNotReadFromThem() throws Exception {
        sharing(Set.of());
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from t");
        snapshotCall(ALICE, id, "read", null);
        share(ALICE, id, "USERS", List.of(BOB));

        returnRows(rows(row("kim", 3)));
        JsonNode bobs = snapshotCall(BOB, id, "read", null);
        assertThat(bobs.path("fromSnapshot").asBoolean()).isFalse();
        assertThat(bobs.path("rows").path(0).path("amount").asInt()).isEqualTo(3);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(BOB);
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt())
                .as("the shared caller's run did not replace the owner's").isEqualTo(1);

        service.update(ALICE, Map.of("endpointId", id, "sql", "select name, amount from u"), "wf");
        returnRows(rows(row("lee", 4)));
        JsonNode changed = snapshotCall(ALICE, id, "read", null);
        assertThat(changed.path("fromSnapshot").asBoolean()).isFalse();
        assertThat(changed.path("rows").path(0).path("name").asText()).isEqualTo("lee");
    }

    @Test
    void theKeptRowsAreCutToTheLimitAsked_andAnUnknownSnapshotModeRunsNothing() throws Exception {
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            many.add(row("n" + i, i));
        }
        returnRows(rows(many));
        String id = saveOk(ALICE, "select name, amount from t");
        snapshotCall(ALICE, id, "read", null);

        JsonNode two = snapshotCall(ALICE, id, "read", 2);
        assertThat(two.path("fromSnapshot").asBoolean()).isTrue();
        assertThat(two.path("rows")).hasSize(2);
        assertThat(two.path("truncated").asBoolean()).isTrue();
        assertThat(two.path("rowCount").asInt()).isEqualTo(5);

        int runs = ranSql.size();
        assertThat(text(service.run(ALICE, Map.of("endpointId", id, "snapshot", "latest"), "wf"))).contains("'snapshot'");
        assertThat(ranSql).hasSize(runs);
    }

    // 읽기가 닿는 끝까지 — 한 부름(1000)보다 큰 결과를 창으로 나누어 읽고, 이어 붙이면 결과 전체다.
    private List<Object[]> numbered(int count) {
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            many.add(row("n" + i, i));
        }
        return many;
    }

    private JsonNode windowCall(String userId, Map<String, Object> args) throws Exception {
        JsonNode run = service.run(userId, new HashMap<>(args), "wf");
        assertThat(run.path("isError").asBoolean()).as(text(run)).isFalse();
        return conforming(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, MAPPER.readTree(text(run)));
    }

    @Test
    void aResultOverOneCallIsCutIntoWindowsOfTheOwnersKeptRows_withoutRunningTheSqlAgain() throws Exception {
        returnRows(rows(numbered(2500)));
        String id = saveOk(ALICE, "select name, amount from t");
        int runs = ranSql.size();

        JsonNode first = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 0));
        assertThat(ranSql).as("nothing was kept yet, so the first window ran and kept the rows").hasSize(runs + 1);
        assertThat(first.path("rows")).hasSize(1000);
        assertThat(first.path("rowCount").asInt()).isEqualTo(2500);
        assertThat(first.path("truncated").asBoolean()).isTrue();
        assertThat(first.path("offset").asInt()).isZero();
        String resultId = first.path("resultId").asText();
        assertThat(resultId).isNotBlank();

        JsonNode second = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 1000));
        JsonNode third = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 2000));
        assertThat(ranSql).as("the other windows are cut from the kept rows").hasSize(runs + 1);
        assertThat(second.path("fromSnapshot").asBoolean()).isTrue();
        assertThat(second.path("rows").path(0).path("name").asText()).isEqualTo("n1000");
        assertThat(second.path("truncated").asBoolean()).isTrue();
        assertThat(third.path("rows")).hasSize(500);
        assertThat(third.path("rows").path(499).path("name").asText()).isEqualTo("n2499");
        assertThat(third.path("truncated").asBoolean()).isFalse();
        assertThat(second.path("resultId").asText()).isEqualTo(resultId);
        assertThat(third.path("resultId").asText()).isEqualTo(resultId);
    }

    @Test
    void whenTheKeptResultChangesBetweenWindowsTheResultIdChanges() throws Exception {
        returnRows(rows(numbered(1500)));
        String id = saveOk(ALICE, "select name, amount from t");
        String before = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "offset", 0))
                .path("resultId").asText();

        Thread.sleep(5);
        returnRows(rows(numbered(1500)));
        windowCall(ALICE, Map.of("endpointId", id, "snapshot", "refresh", "offset", 0));
        JsonNode next = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "offset", 1000));

        assertThat(next.path("resultId").asText()).isNotEqualTo(before);
    }

    @Test
    void aKeptResultThatHoldsFewerRowsThanTheWindowNeedsIsRunAndKeptAgain() throws Exception {
        returnRows(rows(numbered(2500)));
        String id = saveOk(ALICE, "select name, amount from t");
        windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "offset", 0));
        // Rows kept before a read reached 10000 rows held only the first 1000 of a larger result.
        ObjectNode held = (ObjectNode) MAPPER.readTree(store.snapshot(id));
        ArrayNode first1000 = MAPPER.createArrayNode();
        held.path("payload").path("rows").forEach(r -> {
            if (first1000.size() < 1000) {
                first1000.add(r);
            }
        });
        ((ObjectNode) held.get("payload")).set("rows", first1000);
        store.keepSnapshot(id, MAPPER.writeValueAsString(held), null);
        int runs = ranSql.size();

        JsonNode page0 = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 0));
        assertThat(ranSql).as("the first 1000 rows are all it holds, and window 0 needs no more").hasSize(runs);
        assertThat(page0.path("fromSnapshot").asBoolean()).isTrue();

        JsonNode page1 = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 1000));
        assertThat(ranSql).hasSize(runs + 1);
        assertThat(page1.path("fromSnapshot").asBoolean()).isFalse();
        assertThat(page1.path("rows").path(0).path("name").asText()).isEqualTo("n1000");
        assertThat(page1.path("resultId").asText()).isNotEqualTo(page0.path("resultId").asText());
    }

    // 값을 넣었거나 주인이 아닌 부름은 남긴 결과가 없다 — 쪽마다 다시 돌고, 모든 행의 서명이 쪽들이 한 결과의 것인지를 가른다.
    @Test
    void windowsOfARunThatKeepsNothingCarryASignatureOfTheWholeResult_andItChangesWhenTheDataOrItsOrderDoes()
            throws Exception {
        sharing(Set.of());
        returnRows(rows(numbered(2500)));
        String id = saveOk(ALICE, "select name, amount from t");
        share(ALICE, id, "USERS", List.of(BOB));
        int runs = ranSql.size();

        JsonNode p0 = windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 0));
        JsonNode p1 = windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 1000));
        JsonNode p2 = windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 2000));
        assertThat(ranSql).as("each window runs the SQL").hasSize(runs + 3);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(BOB);
        assertThat(p1.path("rows").path(0).path("name").asText()).isEqualTo("n1000");
        assertThat(p2.path("rows")).hasSize(500);
        assertThat(p0.path("rowCount").asInt()).isEqualTo(2500);
        assertThat(p0.path("truncated").asBoolean()).isTrue();
        assertThat(p2.path("truncated").asBoolean()).isFalse();
        String signature = p0.path("resultId").asText();
        assertThat(signature).hasSize(32);
        assertThat(p1.path("resultId").asText()).isEqualTo(signature);
        assertThat(p2.path("resultId").asText()).isEqualTo(signature);
        assertThat(p0.path("fromSnapshot").asBoolean()).isFalse();

        List<Object[]> changed = numbered(2500);
        changed.set(1700, row("moved", 1700));
        returnRows(rows(changed));
        assertThat(windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 2000))
                .path("resultId").asText()).as("a value moved outside this window").isNotEqualTo(signature);

        List<Object[]> reordered = numbered(2500);
        Object[] swap = reordered.get(3);
        reordered.set(3, reordered.get(4));
        reordered.set(4, swap);
        returnRows(rows(reordered));
        assertThat(windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 2000))
                .path("resultId").asText()).as("the rows came in another order").isNotEqualTo(signature);

        returnRows(rows(numbered(2500)));
        assertThat(windowCall(BOB, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 2000))
                .path("resultId").asText()).as("the same result again").isEqualTo(signature);
    }

    @Test
    void aWindowOfARunIsMaskedLikeTheFirstPage_whereverItStands() throws Exception {
        feed(rows(numbered(1200)), Map.of(0, MaskFormat.FULL), false);
        String id = saveOk(ALICE, "select name, amount from t");

        JsonNode late = windowCall(ALICE, Map.of("endpointId", id, "limit", 1000, "offset", 1000));

        assertThat(late.path("rows")).hasSize(200);
        assertThat(late.toString()).doesNotContain("n1100");
        assertThat(late.path("rows").path(0).path("amount").asInt()).isEqualTo(1000);
    }

    @Test
    void aCallReachesOnlyTheFirstTenThousandRows_andNamingAnOffsetBeyondItRunsNothing() throws Exception {
        returnRows(rows(numbered(10_500)));
        String id = saveOk(ALICE, "select name, amount from t");

        JsonNode edge = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 9500));
        assertThat(edge.path("rows")).hasSize(500);
        assertThat(edge.path("rowCount").asInt()).isEqualTo(10_500);
        assertThat(edge.path("truncated").asBoolean()).as("rows exist past the end a call reaches").isTrue();
        int runs = ranSql.size();

        for (Object offset : List.of(10_000, 12_000, -1)) {
            JsonNode refused = service.run(ALICE, Map.of("endpointId", id, "snapshot", "read", "offset", offset), "wf");
            assertThat(refused.path("isError").asBoolean()).as(String.valueOf(offset)).isTrue();
            assertThat(text(refused)).contains("'offset'").contains("Nothing ran");
        }
        assertThat(ranSql).hasSize(runs);
        assertThat(service.run(ALICE, Map.of("endpointId", id, "offset", "x"), "wf").path("isError").asBoolean()).isTrue();
        assertThat(text(service.run(ALICE, Map.of("endpointId", id, "snapshot", "scheduled", "offset", 0), "wf")))
                .contains("scheduled");
        assertThat(ranSql).hasSize(runs);
    }

    @Test
    void aCallWithoutAnOffsetAnswersAsBefore_noOffsetNoResultId() throws Exception {
        returnRows(rows(numbered(2500)));
        String id = saveOk(ALICE, "select name, amount from t");

        JsonNode plain = runOk(ALICE, id, 1000);
        JsonNode kept = snapshotCall(ALICE, id, "read", 1000);

        for (JsonNode answer : List.of(plain, kept)) {
            assertThat(answer.has("offset")).isFalse();
            assertThat(answer.has("resultId")).isFalse();
            assertThat(answer.path("rows")).hasSize(1000);
            assertThat(answer.path("truncated").asBoolean()).isTrue();
            assertThat(answer.path("rowCount").asInt()).isEqualTo(2500);
        }
    }

    // 예약 갱신의 규칙 — 창은 이 시각(서버 시계 UTC 03:00 = KST 12:00)에 대해 고른다.
    private static final Clock NOON_KST = Clock.fixed(Instant.parse("2026-12-18T03:00:00Z"), ZoneOffset.UTC);
    private final ReportWatermarkSuggester suggester = mock(ReportWatermarkSuggester.class);
    private final ReportWatermarkProbe probe = mock(ReportWatermarkProbe.class);

    private RefreshSourceSlots scheduledRules(String window) {
        RefreshPolicyStore policies = new RefreshPolicyStore(mock(ReportAutoRefreshRepository.class), 60, 1, 3000, window);
        RefreshSourceSlots slots = new RefreshSourceSlots(policies);
        service.setScheduledRefresh(new DataEndpointScheduledRefresh(policies, slots, suggester, probe, NOON_KST));
        when(recordedSource.getId()).thenReturn(42L);
        return slots;
    }

    @Test
    void aScheduledRefreshOutsideTheDeploymentsHoursRunsNothing_butAPersonsRefreshStillRuns() throws Exception {
        scheduledRules("22:00-06:00");
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from t");
        snapshotCall(ALICE, id, "read", null);
        int runs = ranSql.size();

        returnRows(rows(row("kim", 2)));
        JsonNode skipped = snapshotCall(ALICE, id, "scheduled", 1);
        assertThat(skipped.path("skipped").asText()).contains("22:00-06:00");
        assertThat(skipped.has("rows")).isFalse();
        assertThat(ranSql).hasSize(runs);
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(1);

        assertThat(snapshotCall(ALICE, id, "refresh", null).path("rows").path(0).path("amount").asInt()).isEqualTo(2);
    }

    @Test
    void aScheduledRefreshWaitsItsTurnOnABusyDbSource_inTheCountReportsUseToo() throws Exception {
        RefreshSourceSlots slots = scheduledRules("");
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from t");
        assertThat(slots.tryReserve(List.of(42L))).as("a report's auto refresh holds the source").isTrue();
        int runs = ranSql.size();

        JsonNode skipped = snapshotCall(ALICE, id, "scheduled", 1);
        assertThat(skipped.path("skipped").asText()).contains("1 background refreshes");
        assertThat(ranSql).hasSize(runs);

        slots.release(List.of(42L));
        returnRows(rows(row("kim", 2)));
        JsonNode ran = snapshotCall(ALICE, id, "scheduled", 1);
        assertThat(ran.has("skipped")).isFalse();
        assertThat(ran.path("rows").path(0).path("amount").asInt()).isEqualTo(2);
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(2);
        assertThat(slots.tryReserve(List.of(42L))).as("the refresh gave its slot back").isTrue();
    }

    @Test
    void aScheduledRefreshRunsOnlyWhenTheWatchedTablesItReadsChanged() throws Exception {
        scheduledRules("");
        when(suggester.candidates(any(), anyString(), any())).thenReturn(List.of(
                new ReportWatermarkSuggester.Candidate("SALES.ORDERS", "MAX(updated_at)", "Orders", null, 42L)));
        String[] watermark = {"a"};
        when(probe.measureTargets(anyList(), anyList(), any(), any()))
                .thenAnswer(i -> new ReportWatermarkProbe.Result(watermark[0], List.of()));
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from sales.orders");
        Map<String, Object> scheduled = Map.of("endpointId", id, "snapshot", "scheduled", "limit", 1,
                "watched", List.of("sales.orders"));

        assertThat(service.run(ALICE, scheduled, "wf").path("isError").asBoolean()).isFalse();
        int runs = ranSql.size();
        returnRows(rows(row("kim", 2)));
        JsonNode unchanged = MAPPER.readTree(text(service.run(ALICE, scheduled, "wf")));
        assertThat(unchanged.path("skipped").asText()).contains("have not changed");
        assertThat(ranSql).hasSize(runs);

        watermark[0] = "b";
        JsonNode changed = MAPPER.readTree(text(service.run(ALICE, scheduled, "wf")));
        assertThat(changed.path("rows").path(0).path("amount").asInt()).isEqualTo(2);
        assertThat(store.keptWatermark(id)).as("the Data Endpoint's own column holds it").isEqualTo("b");
        assertThat(store.snapshot(id)).doesNotContain("\"watermark\"");

        // A person's refresh keeps rows no watermark was measured for, so the next scheduled run runs.
        snapshotCall(ALICE, id, "refresh", 1);
        assertThat(store.keptWatermark(id)).isNull();
        returnRows(rows(row("kim", 3)));
        JsonNode afterRefresh = MAPPER.readTree(text(service.run(ALICE, scheduled, "wf")));
        assertThat(afterRefresh.path("rows").path(0).path("amount").asInt()).isEqualTo(3);

        // An endpoint that reads none of the watched tables runs on every schedule.
        JsonNode other = MAPPER.readTree(text(service.run(ALICE, Map.of("endpointId", id, "snapshot", "scheduled",
                "watched", List.of("stock")), "wf")));
        assertThat(other.has("skipped")).isFalse();
    }

    @Test
    void aScheduledRefreshIsTheOwnersAlone_withoutValues() throws Exception {
        scheduledRules("");
        sharing(Set.of());
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from t");
        share(ALICE, id, "USERS", List.of(BOB));
        int runs = ranSql.size();

        assertThat(text(service.run(BOB, Map.of("endpointId", id, "snapshot", "scheduled"), "wf")))
                .contains("only the endpoint's owner");
        assertThat(service.run(ALICE, Map.of("endpointId", id, "snapshot", "scheduled",
                "params", Map.of("x", "1")), "wf").path("isError").asBoolean()).isTrue();
        assertThat(text(service.run(ALICE, Map.of("endpointId", id, "snapshot", "scheduled", "watched", "t"), "wf")))
                .contains("'watched'");
        assertThat(ranSql).hasSize(runs);
    }

    private JsonNode snapshotCall(String userId, String endpointId, String mode, Integer limit) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("endpointId", endpointId, "snapshot", mode));
        if (limit != null) {
            args.put("limit", limit);
        }
        JsonNode run = service.run(userId, args, "wf");
        assertThat(run.path("isError").asBoolean()).as(text(run)).isFalse();
        return conforming(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, MAPPER.readTree(text(run)));
    }

    private static final String MARK_OF_REPORT_7 = "{\"seedFrom\":{\"reportId\":7,\"dataset\":0}}";
    private final ReportRepository reportRepository = mock(ReportRepository.class);
    private final ReportDataStorageService reportStorage = mock(ReportDataStorageService.class);

    // 보고서 7 의 0번 dataset 이 저장해 둔 행 — 소유자와 열, 가릴 열 판정까지.
    private void reportStored(String owner, List<Object[]> stored, int total, Map<Integer, MaskFormat> userMask) {
        Report report = mock(Report.class);
        when(report.getUserId()).thenReturn(owner);
        when(reportRepository.findById(7L)).thenReturn(Optional.of(report));
        when(reportStorage.getDatasetPage(eq(7L), eq(0), eq(0), anyInt())).thenReturn(ReportDatasetPageDto.builder()
                .reportId(7L).datasetIdx(0).totalRows(total).columns(COLUMNS).rows(stored).userMask(userMask)
                .operatorMask(Map.of()).build());
        when(reportStorage.snapshotWrittenAt(7L)).thenReturn(Instant.parse("2026-12-01T00:00:00Z"));
        when(reportStorage.readOwnerNotices(7L)).thenReturn(List.of());
        service.setReportRows(new DataEndpointReportRows(reportRepository, reportStorage, new ReportDatasetMasker(null),
                MAPPER));
    }

    // 2026-12-19 #11057: 옮긴 앱의 첫 값이 보고서가 마지막으로 보여 주던 행이 아니라 주인 권한으로 새로 돈 행이라 값이 달랐다.
    @Test
    void aMovedReportsStoredRowsAreTheOwnersFirstValue_maskedAndWithoutARun() throws Exception {
        returnRows(rows(row("lee", 99)));
        String id = saveOk(ALICE, "select name, amount from t");
        store.keepSnapshot(id, MARK_OF_REPORT_7, null);
        reportStored(ALICE, rowList(row("kimminsu", 5)), 1, Map.of(0, MaskFormat.FULL));
        int runs = ranSql.size();

        JsonNode first = snapshotCall(ALICE, id, "read", null);

        assertThat(first.path("fromSnapshot").asBoolean()).isTrue();
        assertThat(first.path("rowCount").asInt()).isEqualTo(1);
        assertThat(first.path("truncated").asBoolean()).isFalse();
        assertThat(first.path("executedAt").asText()).isEqualTo("2026-12-01T00:00:00Z");
        assertThat(first.path("rows").path(0).path("name").asText()).as("masked the way a run is").doesNotContain("kimminsu");
        assertThat(first.path("rows").path(0).path("amount").asInt()).isEqualTo(5);
        assertThat(ranSql).as("nothing ran").hasSize(runs);

        // The stored rows became the kept result: the next read is the kept result, and a refresh replaces it as any.
        returnRows(rows(row("lee", 99)));
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(5);
        assertThat(ranSql).hasSize(runs);
        assertThat(snapshotCall(ALICE, id, "refresh", null).path("rows").path(0).path("amount").asInt()).isEqualTo(99);
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(99);
    }

    @Test
    void aMarkIsReadOnlyForTheOwnerOfTheReport_andNeverForAnotherCaller() throws Exception {
        sharing(Set.of());
        returnRows(rows(row("lee", 99)));
        String id = saveOk(ALICE, "select name, amount from t");
        store.keepSnapshot(id, MARK_OF_REPORT_7, null);
        reportStored(BOB, rowList(row("kim", 5)), 1, Map.of());

        JsonNode notHers = snapshotCall(ALICE, id, "read", null);
        assertThat(notHers.path("fromSnapshot").asBoolean()).as("the report is another person's").isFalse();
        assertThat(notHers.path("rows").path(0).path("amount").asInt()).isEqualTo(99);

        store.keepSnapshot(id, MARK_OF_REPORT_7, null);
        reportStored(ALICE, rowList(row("kim", 5)), 1, Map.of());
        share(ALICE, id, "USERS", List.of(BOB));
        JsonNode bobs = snapshotCall(BOB, id, "read", null);
        assertThat(bobs.path("fromSnapshot").asBoolean()).isFalse();
        assertThat(bobs.path("rows").path(0).path("amount").asInt()).as("the shared caller runs it as themselves")
                .isEqualTo(99);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(BOB);
        assertThat(store.snapshot(id)).as("and the owner's mark is untouched").isEqualTo(MARK_OF_REPORT_7);
    }

    @Test
    void storedRowsAboveOneCallAreReadInWindowsOfOneResult_keptAsFarAsTheCapWithTheTotalSaid() throws Exception {
        returnRows(rows(row("lee", 99)));
        String id = saveOk(ALICE, "select name, amount from t");
        store.keepSnapshot(id, MARK_OF_REPORT_7, null);
        List<Object[]> stored = new ArrayList<>();
        for (int i = 0; i < McpDataEndpointService.MAX_READ_ROWS; i++) {
            stored.add(row("n" + i, i));
        }
        reportStored(ALICE, stored, 15_000, Map.of());
        int runs = ranSql.size();

        JsonNode first = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 0));
        JsonNode last = windowCall(ALICE, Map.of("endpointId", id, "snapshot", "read", "limit", 1000, "offset", 9500));

        assertThat(first.path("rows")).hasSize(1000);
        assertThat(first.path("rowCount").asInt()).isEqualTo(15_000);
        assertThat(first.path("truncated").asBoolean()).isTrue();
        assertThat(first.path("resultId").asText()).as("windows join by one result id").isNotBlank()
                .isEqualTo(last.path("resultId").asText());
        assertThat(last.path("rows")).hasSize(500);
        assertThat(last.path("rows").path(499).path("name").asText()).isEqualTo("n9999");
        assertThat(last.path("truncated").asBoolean()).as("rows follow past the cap").isTrue();
        assertThat(ranSql).as("windows are cut from the kept rows").hasSize(runs);
    }

    @Test
    void aMarkIsNotReadAfterTheDefinitionChanged_orWhenItsColumnsOrRowsAreGone() throws Exception {
        returnRows(rows(row("lee", 99)));
        String id = saveOk(ALICE, "select name, amount from t");
        reportStored(ALICE, rowList(row("kim", 5)), 1, Map.of());

        store.keepSnapshot(id, MARK_OF_REPORT_7, null);
        service.update(ALICE, Map.of("endpointId", id, "sql", "select name, amount from u"), "wf");
        assertThat(store.snapshot(id)).as("a changed sentence is not the report's").isNull();
        assertThat(snapshotCall(ALICE, id, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(99);

        String other = saveOk(ALICE, "select name, amount from v");
        store.keepSnapshot(other, "{\"seedFrom\":{\"reportId\":7,\"dataset\":0,\"columns\":[\"x\"]}}", null);
        assertThat(snapshotCall(ALICE, other, "read", null).path("fromSnapshot").asBoolean())
                .as("the dataset slot now holds other columns").isFalse();

        String gone = saveOk(ALICE, "select name, amount from w");
        store.keepSnapshot(gone, MARK_OF_REPORT_7, null);
        reportStored(ALICE, rowList(), 0, Map.of());
        assertThat(snapshotCall(ALICE, gone, "read", null).path("rows").path(0).path("amount").asInt()).isEqualTo(99);

        String broken = saveOk(ALICE, "select name, amount from x");
        store.keepSnapshot(broken, MARK_OF_REPORT_7, null);
        when(reportStorage.getDatasetPage(eq(7L), eq(0), eq(0), anyInt())).thenThrow(new IllegalStateException("gone"));
        JsonNode fresh = snapshotCall(ALICE, broken, "read", null);
        assertThat(fresh.path("isError").asBoolean()).as("a report that cannot be read does not fail the read").isFalse();
        assertThat(fresh.path("rows").path(0).path("amount").asInt()).isEqualTo(99);
    }

    @Test
    void anotherUsersEndpointIsUnknownToCallAndToDelete() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");

        JsonNode run = service.run(BOB, Map.of("endpointId", endpointId), "wf");
        JsonNode delete = service.delete(BOB, Map.of("endpointId", endpointId));

        assertThat(run.path("isError").asBoolean()).isTrue();
        assertThat(text(run)).contains("unknown endpointId");
        assertThat(delete.path("isError").asBoolean()).isTrue();
        assertThat(listed(BOB).path("endpoints")).isEmpty();
        assertThat(listed(ALICE).path("endpoints")).hasSize(1);
    }

    @Test
    void aSqlThatFailsIsAnErrorNeverAnEmptyResult() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "table t is gone"))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");

        assertThat(run.path("isError").asBoolean()).isTrue();
        assertThat(text(run)).contains("table t is gone");
    }

    @Test
    void aServerFailureCarriesTheErrorIdNotItsRawText_whileTheDatabasesRefusalKeepsItsSentence() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        String raw = "Connection refused: http://10.0.0.5:9000/db-proxy/query";
        doThrow(new IllegalStateException(raw))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        MDC.put("requestId", "req-42");
        try {
            JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");
            JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select 1"), "wf");
            JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select 1"), "wf");

            for (JsonNode failed : List.of(run, saved, updated)) {
                assertThat(failed.path("isError").asBoolean()).isTrue();
                assertThat(text(failed)).contains("req-42").doesNotContain("10.0.0.5", "Connection refused");
            }
        } finally {
            MDC.remove("requestId");
        }

        doThrow(new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                "Query Execution Failed: column \"amout\" does not exist"))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
        assertThat(text(service.run(ALICE, Map.of("endpointId", endpointId), "wf")))
                .contains("column \"amout\" does not exist");
    }

    @Test
    void anAccessRefusalAnswersAtItsGradeNotAsARunThatFailed() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        String closed = "이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다.";
        doThrow(new AccessRefusalException("access_column_denied", closed))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");
        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select 1"), "wf");
        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select 1"), "wf");

        for (JsonNode refused : List.of(run, saved, updated)) {
            JsonNode envelope = MAPPER.readTree(text(refused));
            assertThat(envelope.path("success").asBoolean(true)).as(text(refused)).isFalse();
            assertThat(envelope.path("error").path("code").asText()).isEqualTo("access_column_denied");
            assertThat(envelope.path("error").path("message").asText()).contains(closed);
            assertThat(text(refused)).doesNotContain("failed to run", "did not run");
        }
        assertThat(listed(ALICE).path("endpoints")).hasSize(1);

        doThrow(new AccessRefusalException("access_rejected", "권한 규칙을 적용하지 못했습니다."))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
        JsonNode rejected = MAPPER.readTree(text(service.run(ALICE, Map.of("endpointId", endpointId), "wf")));
        assertThat(rejected.path("error").path("code").asText()).isEqualTo("access_rejected");
    }

    @Test
    void aQueryGuardBlockAnswersWithItsGroundsAndTheNearestSafeSqlNotAsARunThatFailed() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        String safeSql = "select name, sum(amount) from t where day = current_date group by name";
        QueryGuardGateDecision decision = QueryGuardGateDecision.builder()
                .similarityBlock(true)
                .rationale(List.of("nearest slow 0.93 >= nearest fast 0.41"))
                .neighbors(List.of(new Neighbor(11L, safeSql, 0.88)))
                .build();
        doThrow(new FederationQueryExecutor.FederationException(decision))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");
        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select name, amount from t"), "wf");
        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select 1"), "wf");

        for (JsonNode refused : List.of(run, saved, updated)) {
            assertThat(refused.path("isError").asBoolean()).isTrue();
            JsonNode envelope = MAPPER.readTree(text(refused));
            assertThat(envelope.path("error").path("code").asText()).as(text(refused)).isEqualTo("predicted_timeout");
            assertThat(envelope.path("error").path("message").asText())
                    .contains("nearest slow 0.93 >= nearest fast 0.41")
                    .contains(safeSql);
            assertThat(text(refused)).doesNotContain("failed to run", "did not run");
        }
        assertThat(listed(ALICE).path("endpoints")).hasSize(1);
    }

    @Test
    void aGuardRuleRefusalAnswersAsARuleRefusalNotAPredictedTimeout() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        String rule = "Guard Rule no-full-scan: table T is read without WHERE. Add a condition.";
        String safeSql = "select name, sum(amount) from t where day = current_date group by name";
        QueryGuardGateDecision decision = QueryGuardGateDecision.builder()
                .rationale(List.of(rule))
                .neighbors(List.of(new Neighbor(11L, safeSql, 0.88)))
                .ruleViolation(rule)
                .build();
        doThrow(new FederationQueryExecutor.FederationException(decision))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");
        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select name, amount from t"), "wf");
        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select 1"), "wf");

        for (JsonNode refused : List.of(run, saved, updated)) {
            assertThat(refused.path("isError").asBoolean()).isTrue();
            JsonNode envelope = MAPPER.readTree(text(refused));
            assertThat(envelope.path("error").path("code").asText()).as(text(refused)).isEqualTo("guard_rule_refused");
            assertThat(envelope.path("error").path("message").asText()).contains(rule).doesNotContain(safeSql, "집계");
        }
    }

    // Saved SQL 을 다시 돌리는 자리는 기록된 소스가 없을 때 기본 좌표로 가지 않는다 — 보고서·수정 미리보기와 같은 해석이라,
    // 유도는 부르는 사람이 지금 선 Universe 가 아니라 저장한 Universe 에서 한다.
    @Test
    void aSavedSqlWithNoRecordedSourceIsRefusedUnlessTheUniverseItWasSavedInHasExactlyOneDbSource() throws Exception {
        DbSource whereTheCallerStandsNow = mock(DbSource.class);
        when(connections.getActiveDbSourceByUserId(ALICE)).thenReturn(Optional.of(whereTheCallerStandsNow));
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        // 좌표가 빈 행은 만들기가 거절하므로 이제 생기지 않는다 — 그 전에 저장된 행을 흉내 낸다.
        Object[] row = savedSql.values().iterator().next();
        SavedSqlBindingService.EndpointSql stored = (SavedSqlBindingService.EndpointSql) row[1];
        row[1] = new SavedSqlBindingService.EndpointSql(stored.bookmarkId(), stored.sqlTemplate(),
                stored.formatFieldsJson(), null, stored.universeId());
        ranSql.clear();

        JsonNode refused = service.run(ALICE, Map.of("endpointId", endpointId), "wf");

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).contains("no recorded DB Source").contains("UpdateDataEndpoint");
        assertThat(ranSql).isEmpty();

        soleSourceOfSavedUniverse = mock(DbSource.class);
        returnRows(rows(row("kim", 2)));
        assertThat(runOk(ALICE, endpointId, null).path("rows").path(0).path("amount").asInt()).isEqualTo(2);
        verify(executor).executeShapedStreaming(anyString(), eq(soleSourceOfSavedUniverse), anyString(), anyString(),
                anyInt(), any());
    }

    // 저장하면 좌표가 비는 정의는 부를 때마다 거절된다 — 표본을 기본 좌표(첫 DB Source)로 돌려 성공을 내지 않고, 돌리기 전에
    // 같은 이유로 거절한다. 만들기는 아무것도 남기지 않고 고치기는 endpoint 를 바꾸지 않는다.
    @Test
    void aDefinitionThatWouldBeSavedWithNoDbSourceIsRefusedBeforeItsSampleRuns() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        ranSql.clear();
        when(coordinates.forSave(anyString(), anyString(), any(), any(), any())).thenReturn(null);
        when(connections.dbSourceForTurn(anyString(), eq(null))).thenReturn(Optional.of(mock(DbSource.class)));

        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select name from u"), "wf");
        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select name from u"), "wf");

        for (JsonNode refused : List.of(saved, updated)) {
            assertThat(refused.path("isError").asBoolean()).as(text(refused)).isTrue();
            assertThat(text(refused)).contains("which DB Source");
        }
        assertThat(text(updated)).contains("the endpoint is unchanged");
        assertThat(ranSql).isEmpty();
        JsonNode endpoints = listed(ALICE).path("endpoints");
        assertThat(endpoints).hasSize(1);
        assertThat(endpoints.path(0).path("sql").asText()).isEqualTo("select name, amount from t");
    }

    // 해석이 저장물의 좌표로 가도 Universe gate 는 부르는 사람에게 걸린다 — 다른 Universe 로 옮겨진 소유자는 옛 Universe 의
    // 소스를 읽지 못한다.
    @Test
    void anOwnerMovedToAnotherUniverseIsRefusedAndNothingRuns() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        ranSql.clear();
        standsIn.put(ALICE, 2L);

        JsonNode refused = service.run(ALICE, Map.of("endpointId", endpointId), "wf");

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).contains("no longer stand in").contains("CreateDataEndpoint");
        assertThat(ranSql).isEmpty();
    }

    // 남긴 결과와 옮긴 보고서의 행은 실행 없이 나가므로, 실행에 걸린 gate 만으로는 옛 Universe 의 행이 샌다.
    @Test
    void anOwnerMovedToAnotherUniverseReadsNeitherTheKeptRowsNorTheReportsRows() throws Exception {
        returnRows(rows(row("kim", 1)));
        String kept = saveOk(ALICE, "select name, amount from t");
        snapshotCall(ALICE, kept, "read", null);
        String marked = saveOk(ALICE, "select name, amount from t2");
        store.keepSnapshot(marked, MARK_OF_REPORT_7, null);
        reportStored(ALICE, rowList(row("kim", 5)), 1, Map.of());
        ranSql.clear();
        standsIn.put(ALICE, 2L);

        for (String id : List.of(kept, marked)) {
            JsonNode refused = service.run(ALICE, Map.of("endpointId", id, "snapshot", "read"), "wf");
            assertThat(refused.path("isError").asBoolean()).isTrue();
            assertThat(text(refused)).contains("no longer stand in").contains("CreateDataEndpoint");
        }
        assertThat(ranSql).isEmpty();
        assertThat(store.snapshot(marked)).as("the mark is left unread").isEqualTo(MARK_OF_REPORT_7);

        standsIn.put(ALICE, 1L);
        assertThat(snapshotCall(ALICE, kept, "read", null).path("fromSnapshot").asBoolean())
                .as("back in the Universe, the kept rows are read again").isTrue();
    }

    @Test
    void aSqlThatDoesNotRunNowIsNotSaved() throws Exception {
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "bad sql"))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select oops"), "wf");

        assertThat(saved.path("isError").asBoolean()).isTrue();
        assertThat(listed(ALICE).path("endpoints")).isEmpty();
    }

    @Test
    void aSelectIsRefusedToSomeoneExecuteSqlIsClosedTo_andNothingRunsOrIsSaved() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        when(dataPlane.executeSqlOpenTo(ALICE)).thenReturn(false);
        ranSql.clear();

        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select name, amount from t"), "wf");
        JsonNode updated = service.update(ALICE,
                Map.of("endpointId", endpointId, "sql", "select name, amount from t2"), "wf");

        assertThat(saved.path("isError").asBoolean()).isTrue();
        assertThat(text(saved)).contains("ExecuteSql", "'workflowId' and 'index'");
        assertThat(updated.path("isError").asBoolean()).isTrue();
        assertThat(ranSql).isEmpty();
        assertThat(listed(ALICE).path("endpoints")).hasSize(1);
    }

    @Test
    void anAnswerItemIsTakenOnlyFromTheCallersOwnAskData_notFromTheirChatTurn() throws Exception {
        for (String wf : List.of("wf-askdata", "wf-chat")) {
            when(resultStorage.isOwnedBy(wf, ALICE)).thenReturn(true);
            when(resultStorage.readItemIndexEntry(wf, 0)).thenReturn(Optional.of(
                    new Nl2sqlResultStorageService.ItemIndexEntry(0, true, false, null, false, 1, 7L)));
            when(resultStorage.readCanonicalSql(wf, 0)).thenReturn("select name, amount from t");
        }
        AskDataTurnMarks.begin(turnRows, "wf-askdata");
        AskDataTurnMarks.begin(turnRows, "wf-chat");
        turnRows.markStartedByAskData("wf-askdata");
        returnRows(rows(row("kim", 1)));

        JsonNode chat = service.save(ALICE, Map.of("question", "q", "workflowId", "wf-chat", "index", 0), "wf");
        assertThat(chat.path("isError").asBoolean()).isTrue();
        assertThat(text(chat)).contains("not an AskData answer of yours");
        assertThat(ranSql).isEmpty();
        assertThat(listed(ALICE).path("endpoints")).isEmpty();

        JsonNode askData = service.save(ALICE, Map.of("question", "q", "workflowId", "wf-askdata", "index", 0), "wf");
        assertThat(askData.path("isError").asBoolean()).as(text(askData)).isFalse();
        assertThat(listed(ALICE).path("endpoints")).hasSize(1);
    }

    @Test
    void rowsLeaveMaskedTheStrongestWay() throws Exception {
        feed(rows(row("kimminsu", 5)), Map.of(0, MaskFormat.FULL), false);
        String endpointId = saveOk(ALICE, "select name, amount from t");

        JsonNode run = runOk(ALICE, endpointId, null);

        assertThat(run.path("rows").path(0).path("name").asText()).doesNotContain("kimminsu");
        assertThat(run.path("rows").path(0).path("amount").asInt()).isEqualTo(5);
    }

    @Test
    void limitCapsTheRowsAndTruncatedSaysSo() throws Exception {
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < 1500; i++) {
            many.add(row("n" + i, i));
        }
        returnRows(rows(many.toArray(new Object[0][])));
        String endpointId = saveOk(ALICE, "select name, amount from t");

        JsonNode byDefault = runOk(ALICE, endpointId, null);
        JsonNode overAsked = runOk(ALICE, endpointId, 99999);
        JsonNode small = runOk(ALICE, endpointId, 5);

        assertThat(byDefault.path("rows")).hasSize(McpDataEndpointService.DEFAULT_ROWS);
        assertThat(byDefault.path("truncated").asBoolean()).isTrue();
        assertThat(byDefault.path("rowCount").asInt()).isEqualTo(1500);
        assertThat(overAsked.path("rows")).hasSize(McpDataEndpointService.MAX_ROWS);
        assertThat(small.path("rows")).hasSize(5);
    }

    @Test
    void aSourceThatKnowsTheTotalStopsFeedingOnceLimitRowsAreHeld_andRowCountIsStillTheTotal() throws Exception {
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < 1500; i++) {
            many.add(row("n" + i, i));
        }
        feed(rows(many), Map.of(), true);
        String endpointId = saveOk(ALICE, "select name, amount from t");

        JsonNode run = runOk(ALICE, endpointId, 10);

        assertThat(run.path("rows")).hasSize(10);
        assertThat(run.path("rowCount").asInt()).isEqualTo(1500);
        assertThat(run.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void aResultAtOrAboveTheLargeResultRowsIsMarkedLarge_andCreateWarns() throws Exception {
        service = serviceWith(1000L);
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            many.add(row("n" + i, i));
        }
        returnRows(rows(many));

        JsonNode saved = service.save(ALICE, Map.of("question", "q", "sql", "select name, amount from t"), "wf");
        JsonNode created = MAPPER.readTree(text(saved));
        JsonNode run = runOk(ALICE, created.path("endpointId").asText(), null);

        assertThat(created.path("largeResult").asBoolean()).isTrue();
        assertThat(created.path("rowCount").asInt()).isEqualTo(1000);
        assertThat(created.path("sampleRows")).hasSize(5);
        assertThat(created.path("warning").asText()).contains("minutes");
        assertThat(run.path("largeResult").asBoolean()).isTrue();
    }

    @Test
    void belowTheLargeResultRows_orWhenItIsOff_nothingIsMarked() throws Exception {
        service = serviceWith(1000L);
        List<Object[]> many = new ArrayList<>();
        for (int i = 0; i < 999; i++) {
            many.add(row("n" + i, i));
        }
        returnRows(rows(many));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        assertThat(runOk(ALICE, endpointId, null).has("largeResult")).isFalse();

        service = serviceWith(0L);
        for (int i = 999; i < 5000; i++) {
            many.add(row("n" + i, i));
        }
        returnRows(rows(many));
        assertThat(runOk(ALICE, endpointId, null).has("largeResult")).isFalse();
    }

    @Test
    void aUserSavesAsManyEndpointsAsTheyLike() throws Exception {
        returnRows(rows(row("kim", 1)));
        int many = 60;
        for (int i = 0; i < many; i++) {
            saveOk(ALICE, "select " + i);
        }

        JsonNode own = listed(ALICE);

        assertThat(own.path("endpoints")).hasSize(many);
        assertThat(own.has("max")).isFalse();
        assertThat(listed(BOB).path("endpoints")).isEmpty();
    }

    @Test
    void sameNamedColumnsDoNotOverwriteEachOther() throws Exception {
        List<ColumnHeader> twins = List.of(
                new ColumnHeader("v", ColumnType.INTEGER), new ColumnHeader("v", ColumnType.INTEGER));
        returnRows(new SqlResult(twins, new ArrayList<>(List.<Object[]>of(new Object[] {1, 2}))));
        String endpointId = saveOk(ALICE, "select a as v, b as v from t");

        JsonNode row = runOk(ALICE, endpointId, null).path("rows").path(0);

        assertThat(row.path("v").asInt()).isEqualTo(1);
        assertThat(row.path("v_2").asInt()).isEqualTo(2);
    }

    @Test
    void aParameterizedEndpointRunsWithEachCallsValues_andWithItsDefaultsWhenLeftOut() throws Exception {
        returnRows(rows(row("kim", 1)));
        JsonNode created = saveOk(ALICE, BRANCH_SQL, branchAndPeriod());

        callOk(ALICE, created.path("endpointId").asText(), Map.of("branch", "205",
                "period_start", "2026-10-01", "period_end", "2026-10-31"));
        callOk(ALICE, created.path("endpointId").asText(), Map.of());

        assertThat(ranSql.get(0)).isEqualTo(BRANCH_SQL.replace("{{branch}}", "101")
                .replace("{{period_start}}", "202609").replace("{{period_end}}", "202609"));
        assertThat(ranSql.get(1)).contains("'205'").contains("'202610'");
        assertThat(ranSql.get(2)).isEqualTo(ranSql.get(0));
        JsonNode schema = created.path("parameters").path("properties");
        assertThat(schema.path("branch").path("enum")).hasSize(3);
        assertThat(schema.path("period_start").path("format").asText()).isEqualTo("date");
        assertThat(schema.path("period_start").path("default").asText()).isEqualTo("2026-09-01");
    }

    @Test
    void aValueTheParameterDoesNotAllowIsRefused_andNothingRuns() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, BRANCH_SQL, branchAndPeriod()).path("endpointId").asText();
        int ranBefore = ranSql.size();

        JsonNode notListed = service.run(ALICE, Map.of("endpointId", endpointId,
                "params", Map.of("branch", "999' OR '1'='1")), "wf");
        JsonNode halfRange = service.run(ALICE, Map.of("endpointId", endpointId,
                "params", Map.of("period_start", "2026-10-01")), "wf");
        JsonNode unknown = service.run(ALICE, Map.of("endpointId", endpointId,
                "params", Map.of("region", "x")), "wf");

        assertThat(List.of(notListed, halfRange, unknown)).allSatisfy(r -> {
            assertThat(r.path("isError").asBoolean()).isTrue();
            assertThat(text(r)).contains("'params' was refused");
        });
        assertThat(ranSql).hasSize(ranBefore);
    }

    private static final String TOP_SQL = "select name, amount from t where name like '{{prefix}}' and amount > {{floor}}";

    private static List<Map<String, Object>> prefixAndFloor() {
        return List.of(
                Map.of("name", "prefix", "type", "STRING", "maxLength", 5, "default", "k"),
                Map.of("name", "floor", "type", "INTEGER", "min", -100, "max", 100, "default", 0));
    }

    @Test
    void anIntegerOrStringRunsWithinItsDeclaration_andAValueOutsideItRunsNothing() throws Exception {
        returnRows(rows(row("kim", 1)));
        JsonNode created = saveOk(ALICE, TOP_SQL, prefixAndFloor());
        String endpointId = created.path("endpointId").asText();

        callOk(ALICE, endpointId, Map.of("prefix", "lee", "floor", -5));
        int ranBefore = ranSql.size();
        List<JsonNode> refused = List.of(
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("floor", 101)), "wf"),
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("floor", "1 or 1=1")), "wf"),
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("floor", "1.5")), "wf"),
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("prefix", "abcdef")), "wf"),
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("prefix", "a' or '1'='1")), "wf"),
                service.run(ALICE, Map.of("endpointId", endpointId, "params", Map.of("prefix", "a\\")), "wf"));

        // 음수는 괄호로 — '>' 뒤가 아니라 '-' 뒤에 서도 '--' 가 되지 않는다.
        assertThat(ranSql.get(ranBefore - 1)).isEqualTo(
                "select name, amount from t where name like 'lee' and amount > (-5)");
        assertThat(refused).allSatisfy(r -> {
            assertThat(r.path("isError").asBoolean()).isTrue();
            assertThat(text(r)).contains("'params' was refused");
        });
        assertThat(ranSql).hasSize(ranBefore);
        JsonNode schema = created.path("parameters").path("properties");
        assertThat(schema.path("floor").path("type").asText()).isEqualTo("integer");
        assertThat(schema.path("floor").path("minimum").asLong()).isEqualTo(-100);
        assertThat(schema.path("prefix").path("maxLength").asInt()).isEqualTo(5);
        assertThat(schema.path("prefix").path("pattern").asText()).isNotBlank();
    }

    @Test
    void aStringWithAQuote_orPlacedOutsideQuotes_andAnIntegerInsideQuotes_areNotSaved() throws Exception {
        returnRows(rows(row("kim", 1)));
        List<Map<String, Object>> quotedDefault = List.of(
                Map.of("name", "prefix", "type", "STRING", "maxLength", 5, "default", "k'"));
        List<Map<String, Object>> floor = List.of(
                Map.of("name", "floor", "type", "INTEGER", "min", 0, "max", 9, "default", 0));

        JsonNode quote = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t where name = '{{prefix}}'", "parameters", quotedDefault), "wf");
        JsonNode unquoted = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t where name = {{prefix}}", "parameters", List.of(
                        Map.of("name", "prefix", "type", "STRING", "maxLength", 5, "default", "k"))), "wf");
        JsonNode quotedInteger = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t where n = '{{floor}}'", "parameters", floor), "wf");

        assertThat(text(quote)).contains("quote");
        assertThat(text(unquoted)).contains("inside quotes");
        assertThat(text(quotedInteger)).contains("outside quotes");
        assertThat(savedSql).isEmpty();
        assertThat(ranSql).isEmpty();
    }

    private static Map<String, Object> asTool(String title) {
        return Map.of("title", title, "description", "Use it for branch sales.");
    }

    private JsonNode saveTool(String userId, String title) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("question", "q " + title, "sql", BRANCH_SQL,
                "parameters", branchAndPeriod(), "tool", asTool(title)));
        JsonNode saved = service.save(userId, args, "wf");
        assertThat(saved.path("isError").asBoolean()).as(text(saved)).isFalse();
        return MAPPER.readTree(text(saved));
    }

    private McpDataEndpointToolService toolsWith(ToolCallGate gate) {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(McpSurface.DATA.getServerName())).thenReturn(gate);
        return new McpDataEndpointToolService(service, MAPPER, mock(AuditLogService.class), policies,
                mock(ReportWorkflowTracker.class), mock(NodeService.class));
    }

    private static List<String> endpointToolNames(JsonNode list) {
        List<String> names = new ArrayList<>();
        list.path("tools").forEach(t -> {
            if (t.path("name").asText().startsWith("ep_")) {
                names.add(t.path("name").asText());
            }
        });
        return names;
    }

    @Test
    void anEndpointKeptAsAToolIsListedOnlyForItsOwner_underTheCallPolicy() throws Exception {
        returnRows(rows(row("kim", 1)));
        JsonNode alices = saveTool(ALICE, "Branch sales");
        JsonNode alicesTwin = saveTool(ALICE, "Branch sales!");
        JsonNode bobs = saveTool(BOB, "Branch sales");
        JsonNode hangul = saveTool(BOB, "지점 매출");
        McpDataEndpointToolService tools = toolsWith(ToolCallGate.ALLOW_ALL);

        assertThat(alices.path("tool").path("name").asText()).isEqualTo("ep_branch-sales");
        assertThat(alicesTwin.path("tool").path("name").asText()).isEqualTo("ep_branch-sales-2");
        assertThat(bobs.path("tool").path("name").asText()).isEqualTo("ep_branch-sales");
        assertThat(hangul.path("tool").path("name").asText()).matches("ep_endpoint-[0-9a-f]{8}");
        assertThat(alices.path("toolNotice").asText()).contains("reconnects");
        assertThat(endpointToolNames(tools.listTools(ALICE))).containsExactly("ep_branch-sales", "ep_branch-sales-2");
        JsonNode bobsTool = tools.listTools(BOB).path("tools").findValues("name").stream()
                .filter(n -> n.asText().equals("ep_branch-sales")).findFirst().orElseThrow();
        assertThat(tools.listTools(BOB).toString()).contains(bobs.path("endpointId").asText())
                .doesNotContain(alices.path("endpointId").asText());
        assertThat(bobsTool).isNotNull();
        assertThat(tools.offersEndpointTool(BOB, "ep_branch-sales-2")).isFalse();
        assertThat(tools.offersEndpointTool(ALICE, "ep_branch-sales-2")).isTrue();
        JsonNode schema = tools.listTools(ALICE).path("tools").findParents("inputSchema").stream()
                .filter(t -> t.path("name").asText().equals("ep_branch-sales")).findFirst().orElseThrow()
                .path("inputSchema").path("properties");
        assertThat(schema.has("branch")).isTrue();
        assertThat(schema.path("limit").path("maximum").asInt()).isEqualTo(McpDataEndpointService.MAX_ROWS);

        McpDataEndpointToolService closed = toolsWith((userId, tool) -> "CallDataEndpoint".equals(tool)
                ? ToolCallGate.Decision.deny("closed", "Tool Policy") : ToolCallGate.Decision.ALLOW);
        assertThat(endpointToolNames(closed.listTools(ALICE))).isEmpty();

        String endpointId = service.endpointOfTool(ALICE, "ep_branch-sales");
        JsonNode run = MAPPER.readTree(text(service.run(ALICE, McpDataEndpointService.callArgumentsOf(endpointId,
                Map.of("branch", "205", "limit", 1)), "wf")));
        assertThat(run.path("endpointId").asText()).isEqualTo(alices.path("endpointId").asText());
        assertThat(ranSql.get(ranSql.size() - 1)).contains("'205'");
    }

    @Test
    void readDataEndpointRunsAnEndpointThatReadsExactlyAsCallDataEndpointDoes() throws Exception {
        returnRows(rows(row("kim", 1), row("lee", 2)));
        String endpointId = saveOk(ALICE, "select name, amount from sales");

        JsonNode called = runOk(ALICE, endpointId, 1);
        returnRows(rows(row("kim", 1), row("lee", 2)));
        JsonNode read = MAPPER.readTree(text(service.read(ALICE, Map.of("endpointId", endpointId, "limit", 1), "wf")));

        assertThat(read.path("rows")).isEqualTo(called.path("rows"));
        assertThat(read.path("columns")).isEqualTo(called.path("columns"));
        assertThat(read.path("rowCount").asLong()).isEqualTo(2L);
        assertThat(read.path("truncated").asBoolean()).isTrue();
        // An endpoint of another person's is as unknown to the read as to the call.
        assertThat(text(service.read(BOB, Map.of("endpointId", endpointId), "wf"))).contains("unknown endpointId");
    }

    @Test
    void theReadToolIsJudgedByTheCallToolsPolicyAndByNoPolicyOfItsOwn() {
        List<String> asked = new ArrayList<>();
        McpDataEndpointToolService closed = toolsWith((userId, tool) -> {
            asked.add(tool);
            return "CallDataEndpoint".equals(tool) ? ToolCallGate.Decision.deny("closed", "Tool Policy")
                    : ToolCallGate.Decision.ALLOW;
        });

        assertThat(closed.listTools(ALICE).path("tools").findValuesAsText("name"))
                .doesNotContain("CallDataEndpoint", "ReadDataEndpoint").contains("ListDataEndpoints");
        JsonNode refused = closed.callTool(null, ALICE, "ReadDataEndpoint", Map.of("endpointId", "endpoint-a"), true, ALICE);
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).isEqualTo("closed");
        assertThat(asked).doesNotContain("ReadDataEndpoint");

        assertThat(toolsWith(ToolCallGate.ALLOW_ALL).listTools(ALICE).path("tools").findValuesAsText("name"))
                .contains("CallDataEndpoint", "ReadDataEndpoint");
        assertThatThrownBy(() -> closed.requireOpen(ALICE, "ReadDataEndpoint")).isInstanceOf(BusinessException.class);
    }

    // ── 공유 ──────────────────────────────────────────────────────────────

    // 운영자 판정과 Universe 의 계정 — Universe 1 에 alice·bob·carol, 2 에 dave.
    private void sharing(Set<String> operators) {
        UniverseShareGate gate = mock(UniverseShareGate.class);
        when(gate.isSharer(anyString())).thenAnswer(i -> operators.contains((String) i.getArgument(0)));
        ReportCrudService reports = mock(ReportCrudService.class);
        when(reports.memberIds(1L)).thenReturn(Set.of(ALICE, BOB, CAROL));
        when(reports.memberIds(2L)).thenReturn(Set.of(DAVE));
        @SuppressWarnings("unchecked")
        ObjectProvider<ReportCrudService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(reports);
        when(provider.getObject()).thenReturn(reports);
        service.setSharing(gate, provider);
        standsIn.put(CAROL, 1L);
        standsIn.put(DAVE, 2L);
    }

    private JsonNode share(String owner, String endpointId, String visibility, List<String> users) {
        Map<String, Object> share = new HashMap<>(Map.of("visibility", visibility));
        if (users != null) {
            share.put("users", users);
        }
        return service.update(owner, Map.of("endpointId", endpointId, "share", share), "wf");
    }

    @Test
    void aSharedEndpointRunsAsItsCallerOnItsOwnersSentence_andOnlyItsOwnerChangesIt() throws Exception {
        sharing(Set.of());
        returnRows(rows(row("kim", 1)));
        String id = saveOk(ALICE, "select name, amount from sales");
        assertThat(text(service.run(BOB, Map.of("endpointId", id), "wf"))).contains("unknown endpointId");

        JsonNode shared = share(ALICE, id, "USERS", List.of(BOB));
        assertThat(shared.path("isError").asBoolean()).as(text(shared)).isFalse();
        assertThat(MAPPER.readTree(text(shared)).path("share").path("users").toString()).isEqualTo("[\"bob\"]");

        runOk(BOB, id, null);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(BOB);
        assertThat(ranSql.get(ranSql.size() - 1)).isEqualTo("select name, amount from sales");
        assertThat(text(service.run(CAROL, Map.of("endpointId", id), "wf"))).contains("unknown endpointId");

        JsonNode bobsList = listed(BOB).path("endpoints").path(0);
        assertThat(bobsList.path("owner").asText()).isEqualTo(ALICE);
        assertThat(bobsList.path("share").path("visibility").asText()).isEqualTo("USERS");
        assertThat(bobsList.path("share").has("users")).isFalse();

        assertThat(text(service.update(BOB, Map.of("endpointId", id, "sql", "select 2"), "wf")))
                .contains("only the person who made this Data Endpoint");
        assertThat(text(service.delete(BOB, Map.of("endpointId", id))))
                .contains("only the person who made this Data Endpoint");
        assertThat(text(share(BOB, id, "PERSONAL", null))).contains("only the person who made this Data Endpoint");
        runOk(ALICE, id, null);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(ALICE);

        share(ALICE, id, "PERSONAL", null);
        assertThat(text(service.run(BOB, Map.of("endpointId", id), "wf"))).contains("unknown endpointId");
    }

    @Test
    void onlyAnOperatorSharesWithTheUniverse_andOnlyPeopleStandingInItCallIt() throws Exception {
        sharing(Set.of(BOB));
        returnRows(rows(row("kim", 1)));
        String alices = saveOk(ALICE, "select 1");
        JsonNode refused = share(ALICE, alices, "UNIVERSE", null);
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).contains("Universe Admin or System Admin");

        String bobs = saveOk(BOB, "select 2");
        assertThat(share(BOB, bobs, "UNIVERSE", null).path("isError").asBoolean()).isFalse();
        runOk(CAROL, bobs, null);
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(CAROL);
        assertThat(text(service.run(DAVE, Map.of("endpointId", bobs), "wf"))).contains("unknown endpointId");

        standsIn.put(CAROL, 2L);
        assertThat(text(service.run(CAROL, Map.of("endpointId", bobs), "wf"))).contains("unknown endpointId");

        JsonNode outside = share(ALICE, alices, "USERS", List.of(BOB, DAVE));
        assertThat(outside.path("isError").asBoolean()).isTrue();
        assertThat(text(outside)).contains(DAVE).doesNotContain(BOB + ",");
        assertThat(text(service.run(BOB, Map.of("endpointId", alices), "wf"))).contains("unknown endpointId");
    }

    @Test
    void registrationAndADefinitionUpdateCarryTheVisibilityToTheOwner() throws Exception {
        sharing(Set.of());
        returnRows(rows(row("kim", 1)));
        JsonNode made = service.save(ALICE, Map.of("question", "q", "sql", "select 1"), "wf");
        JsonNode madeShare = MAPPER.readTree(text(made)).path("share");
        assertThat(madeShare.path("visibility").asText()).as(text(made)).isEqualTo("PERSONAL");
        assertThat(madeShare.has("users")).isFalse();

        String id = MAPPER.readTree(text(made)).path("endpointId").asText();
        share(ALICE, id, "USERS", List.of(BOB));
        JsonNode updated = service.update(ALICE, Map.of("endpointId", id, "sql", "select 2"), "wf");
        JsonNode updatedShare = MAPPER.readTree(text(updated)).path("share");
        assertThat(updatedShare.path("visibility").asText()).as(text(updated)).isEqualTo("USERS");
        assertThat(updatedShare.path("users").toString()).isEqualTo("[\"bob\"]");
    }

    @Test
    void sharedToolsFollowTheCallersOwn_andANameAlreadyListedLeavesTheSharedOneOutUnrenamed() throws Exception {
        sharing(Set.of());
        returnRows(rows(row("kim", 1)));
        saveTool(BOB, "Branch sales");
        String alicesSame = saveTool(ALICE, "Branch sales").path("endpointId").asText();
        String alicesOther = saveTool(ALICE, "Monthly totals").path("endpointId").asText();
        share(ALICE, alicesOther, "USERS", List.of(BOB));
        share(ALICE, alicesSame, "USERS", List.of(BOB));
        McpDataEndpointToolService tools = toolsWith(ToolCallGate.ALLOW_ALL);

        assertThat(endpointToolNames(tools.listTools(BOB))).containsExactly("ep_branch-sales", "ep_monthly-totals");
        assertThat(service.endpointOfTool(BOB, "ep_monthly-totals")).isEqualTo(alicesOther);
        assertThat(tools.listTools(BOB).toString()).contains("shared with you");
        JsonNode leftOut = null;
        for (JsonNode item : listed(BOB).path("endpoints")) {
            if (item.path("endpointId").asText().equals(alicesSame)) {
                leftOut = item;
            }
        }
        assertThat(leftOut).isNotNull();
        assertThat(leftOut.path("tool").path("listed").asBoolean(true)).isFalse();
        assertThat(service.run(BOB, McpDataEndpointService.callArgumentsOf(alicesSame, Map.of("branch", "205")), "wf")
                .path("isError").asBoolean()).isFalse();
        assertThat(ranAs.get(ranAs.size() - 1)).isEqualTo(BOB);
    }

    // 2026-12 리뷰: 확인 실행 turn 의 endpoint tool 호출이 turn 표시를 params 로 실어 값 검증에서 거절됐다.
    @Test
    void aTurnsOwnMarksStayOutOfAnEndpointToolsParams() {
        Map<String, Object> call = McpDataEndpointService.callArgumentsOf("e1", Map.of("branch", "205",
                McpDataPlaneService.ARG_STARTER_CHECK, true));

        assertThat(call).containsEntry(McpDataPlaneService.ARG_STARTER_CHECK, true)
                .containsEntry("params", Map.of("branch", "205"));
    }

    @Test
    void aToolsNameStaysWhenItsTitleChanges_andNullTakesItOffTheList() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveTool(ALICE, "Branch sales").path("endpointId").asText();
        McpDataEndpointToolService tools = toolsWith(ToolCallGate.ALLOW_ALL);

        JsonNode retitled = MAPPER.readTree(text(service.update(ALICE, Map.of("endpointId", endpointId,
                "sql", BRANCH_SQL, "parameters", branchAndPeriod(), "tool", asTool("Sales per branch")), "wf")));
        JsonNode kept = MAPPER.readTree(text(service.update(ALICE, Map.of("endpointId", endpointId,
                "sql", BRANCH_SQL, "parameters", branchAndPeriod()), "wf")));
        JsonNode listed = listed(ALICE).path("endpoints").path(0);

        assertThat(retitled.path("tool").path("name").asText()).isEqualTo("ep_branch-sales");
        assertThat(retitled.path("tool").path("title").asText()).isEqualTo("Sales per branch");
        assertThat(kept.path("tool").path("name").asText()).isEqualTo("ep_branch-sales");
        assertThat(kept.has("toolNotice")).isFalse();
        assertThat(listed.path("tool").path("name").asText()).isEqualTo("ep_branch-sales");

        Map<String, Object> off = new HashMap<>(Map.of("endpointId", endpointId, "sql", BRANCH_SQL,
                "parameters", branchAndPeriod()));
        off.put("tool", null);
        JsonNode removed = MAPPER.readTree(text(service.update(ALICE, off, "wf")));

        assertThat(removed.has("tool")).isFalse();
        assertThat(removed.path("toolNotice").asText()).contains("no longer a tool");
        assertThat(endpointToolNames(tools.listTools(ALICE))).isEmpty();
        assertThat(listed(ALICE).path("endpoints").path(0).has("tool")).isFalse();
    }

    @Test
    void aToolCannotHaveAParameterNamedLimit() throws Exception {
        returnRows(rows(row("kim", 1)));
        Map<String, Object> args = new HashMap<>(Map.of("question", "q", "sql",
                "select name from t where amount > {{limit}}", "parameters",
                List.of(Map.of("name", "limit", "type", "INTEGER", "min", 0, "max", 9, "default", 1)),
                "tool", asTool("Top")));

        JsonNode refused = service.save(ALICE, args, "wf");

        assertThat(text(refused)).contains("'limit'");
        assertThat(ranSql).isEmpty();
    }

    @Test
    void aStringEnumOutsideQuotes_orAValueThatWouldBreakTheLiteral_isNotSaved() throws Exception {
        returnRows(rows(row("kim", 1)));
        List<Map<String, Object>> branch = List.of(Map.of("name", "branch", "type", "STRING_ENUM",
                "values", List.of("101", "102"), "default", "101"));
        List<Map<String, Object>> quote = List.of(Map.of("name", "branch", "type", "STRING_ENUM",
                "values", List.of("101", "1'02"), "default", "101"));

        JsonNode unquoted = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t where branch_cd = {{branch}}", "parameters", branch), "wf");
        JsonNode quoted = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t where branch_cd = '{{branch}}'", "parameters", quote), "wf");
        JsonNode undeclaredPlace = service.save(ALICE, Map.of("question", "q",
                "sql", "select * from t", "parameters", branch), "wf");

        assertThat(text(unquoted)).contains("inside quotes");
        assertThat(text(quoted)).contains("quote");
        assertThat(text(undeclaredPlace)).contains("{{branch}} is not in the SQL");
        assertThat(listed(ALICE).path("endpoints")).isEmpty();
        assertThat(savedSql).isEmpty();
    }

    @Test
    void updateKeepsTheEndpointId_andAnUpdateThatDoesNotRunChangesNothing() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");

        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", BRANCH_SQL,
                "parameters", branchAndPeriod()), "wf");
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "bad sql"))
                .when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
        JsonNode broken = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select oops"), "wf");

        assertThat(updated.path("isError").asBoolean()).as(text(updated)).isFalse();
        assertThat(MAPPER.readTree(text(updated)).path("endpointId").asText()).isEqualTo(endpointId);
        assertThat(text(broken)).contains("unchanged");
        JsonNode listed = listed(ALICE).path("endpoints").path(0);
        assertThat(listed.path("sql").asText()).isEqualTo(BRANCH_SQL);
        assertThat(listed.path("parameters").path("properties").has("branch")).isTrue();
        // 다른 배포에서 다시 만드는 쪽이 읽는 선언 — schema 와 달리 기본값이 저장한 자릿수 그대로다.
        assertThat(MAPPER.convertValue(listed.path("declarations"), List.class))
                .isEqualTo(MAPPER.convertValue(branchAndPeriod(), List.class));
        assertThat(listed.has("updatedAt")).isTrue();
    }

    @Test
    void anEndpointDeletedWhileItsUpdateRan_isNotRevived() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        whileSqlRuns = () -> otherDelete(ALICE, endpointId);

        JsonNode updated = service.update(ALICE, Map.of("endpointId", endpointId, "sql", "select name from t2"), "wf");

        assertThat(updated.path("isError").asBoolean()).isTrue();
        assertThat(text(updated)).contains("unknown endpointId");
        assertThat(listed(ALICE).path("endpoints")).isEmpty();
        assertThat(savedSql).isEmpty();
    }

    private void otherDelete(String userId, String endpointId) {
        try {
            otherCaller.submit(() -> service.delete(userId, Map.of("endpointId", endpointId))).get(3, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("the delete did not finish while the update's SQL ran", e);
        }
    }

    @Test
    void deletingAnEndpointDeletesItsSavedSql_andAnotherUsersUpdateIsUnknown() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, BRANCH_SQL, branchAndPeriod()).path("endpointId").asText();

        JsonNode bobs = service.update(BOB, Map.of("endpointId", endpointId, "sql", "select 1"), "wf");
        service.delete(ALICE, Map.of("endpointId", endpointId));

        assertThat(text(bobs)).contains("unknown endpointId");
        assertThat(savedSql).isEmpty();
    }

    @Test
    void anEndpointWhoseSavedSqlIsGone_isAnErrorNeverAnEmptyResult() throws Exception {
        returnRows(rows(row("kim", 1)));
        String endpointId = saveOk(ALICE, "select name, amount from t");
        savedSql.clear();

        JsonNode run = service.run(ALICE, Map.of("endpointId", endpointId), "wf");

        assertThat(run.path("isError").asBoolean()).isTrue();
        assertThat(text(run)).contains("no longer exists");
    }

    private static final String BRANCH_SQL = "select name, amount from t where branch_cd = '{{branch}}' "
            + "and ym between '{{period_start}}' and '{{period_end}}'";

    private static List<Map<String, Object>> branchAndPeriod() {
        return List.of(
                Map.of("name", "branch", "type", "STRING_ENUM", "values", List.of("101", "102", "205"),
                        "default", "101"),
                Map.of("name", "period", "type", "DATE_RANGE", "default", List.of("202609", "202609")));
    }

    private JsonNode saveOk(String userId, String sql, List<Map<String, Object>> parameters) throws Exception {
        JsonNode saved = service.save(userId, Map.of("question", "q", "sql", sql, "parameters", parameters), "wf");
        assertThat(saved.path("isError").asBoolean()).as(text(saved)).isFalse();
        return MAPPER.readTree(text(saved));
    }

    private JsonNode callOk(String userId, String endpointId, Map<String, Object> params) throws Exception {
        JsonNode run = service.run(userId, Map.of("endpointId", endpointId, "params", params), "wf");
        assertThat(run.path("isError").asBoolean()).as(text(run)).isFalse();
        return conforming(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, MAPPER.readTree(text(run)));
    }

    // What the surface lists as the tool's outputSchema admits the JSON the tool returned — it becomes structuredContent.
    private static JsonNode conforming(String tool, JsonNode json) {
        assertThat(JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(McpDataToolMetadata.outputSchema(tool)).validate(json)).as(json.toString()).isEmpty();
        return json;
    }

    private JsonNode listed(String userId) throws Exception {
        return conforming(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, MAPPER.readTree(text(service.list(userId))));
    }

    /** 끝까지 흘리는 원천(JDBC) — {@code wantsMore} 와 무관하게 행을 다 보낸다. */
    private void returnRows(SqlResult rows) {
        feed(rows, Map.of(), false);
    }

    /**
     * @param knowsTotal true 면 전체 행 수를 미리 아는 원천(BigQuery)처럼 — sink 가 그만 받겠다고 하면 남은 행을 보내지
     *                   않고 전체 행 수만 알린다
     */
    private void feed(SqlResult rows, Map<Integer, MaskFormat> userMask, boolean knowsTotal) {
        feed(rows, userMask, knowsTotal, List.of());
    }

    /** @param applied 이번 실행에 들어간 Access Rule — 비어 있지 않으면 셰이핑이 걸린 실행이다 */
    private void feed(SqlResult rows, Map<Integer, MaskFormat> userMask, boolean knowsTotal,
                      List<AccessShaper.AppliedRule> applied) {
        boolean shaped = !applied.isEmpty();
        // doAnswer 로 — when(...) 안의 호출은 앞서 심은 answer 를 null 인자로 다시 돌린다.
        doAnswer(inv -> {
                    ranSql.add(inv.getArgument(0));
                    ranAs.add(inv.getArgument(3));
                    whileSqlRuns.run();
                    SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
                    sink.onHeader(rows.columns());
                    int sent = 0;
                    for (int from = 0; from < rows.rowCount(); from += 100) {
                        if (knowsTotal && !sink.wantsMore()) {
                            sink.onRestSkipped(rows.rowCount(), List.of());
                            return new ShapedStream(rows.columns(), shaped, Set.of(), Map.of(), userMask, applied,
                                    List.of(), false, ranBreakdown);
                        }
                        List<Object[]> batch = rows.rows().subList(from, Math.min(from + 100, rows.rowCount()));
                        sink.onBatch(batch);
                        sent += batch.size();
                    }
                    assertThat(sent).isEqualTo(rows.rowCount());
                    return new ShapedStream(rows.columns(), shaped, Set.of(), Map.of(), userMask, applied,
                            List.of(), false, ranBreakdown);
                }).when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());
    }

    private String saveOk(String userId, String sql) throws Exception {
        JsonNode saved = service.save(userId, Map.of("question", "q", "sql", sql), "wf");
        assertThat(saved.path("isError").asBoolean()).as(text(saved)).isFalse();
        return MAPPER.readTree(text(saved)).path("endpointId").asText();
    }

    private JsonNode runOk(String userId, String endpointId, Integer limit) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("endpointId", endpointId);
        if (limit != null) {
            args.put("limit", limit);
        }
        JsonNode run = service.run(userId, args, "wf");
        assertThat(run.path("isError").asBoolean()).as(text(run)).isFalse();
        return MAPPER.readTree(text(run));
    }

    private static List<Object[]> rowList(Object[]... rows) {
        return new ArrayList<>(List.of(rows));
    }

    private static SqlResult rows(Object[]... rows) {
        return new SqlResult(COLUMNS, new ArrayList<>(List.of(rows)));
    }

    private static SqlResult rows(List<Object[]> rows) {
        return new SqlResult(COLUMNS, rows);
    }

    private static Object[] row(String name, int amount) {
        return new Object[] {name, amount};
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    private static String key(TextStoreEntityType type, String id, String field) {
        return type + "|" + id + "|" + field;
    }
}
