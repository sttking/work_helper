package com.daquv.quvi.service.queryguard.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardAddedVia;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.QueryGuardMeasurementOperator;
import com.daquv.quvi.service.queryguard.QueryGuardPoolGenerationService;
import com.daquv.quvi.service.queryguard.QueryGuardSafePoolResyncService;
import com.daquv.quvi.service.queryguard.QueryGuardSafePoolSyncTracker;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlRowCreator;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityQuery;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/**
 * Purpose: invariant — Query Guard 가 막으며 싣는 최근접 안전 SQL 은 셰이핑 전 본문이다. pool 은 셰이핑본을 판정하고 담지만,
 * 그 글자(다른 요청자의 규칙 조각과 권한 값)는 막힌 요청자에게 가지 않는다. 셰이핑 전 본문을 모르는 이웃 — 규칙 값을 읽는 문장,
 * 셰이핑 여부가 남지 않은 예전 행 — 은 빠지고, 운영자가 직접 등록한 행은 그 글자 그대로 보인다.
 *
 * Rule: AS-I9
 */
class NearestSafeSqlShowsNoShapingTest {

    private static final String MODEL = "wlknn-binary-v1";
    private static final String UNSHAPED = "SELECT amt FROM sales.t_order";
    private static final String PERMISSION_VALUE = "D10";
    private static final String SHAPED =
            "SELECT amt FROM (SELECT * FROM sales.t_order WHERE (dept = '" + PERMISSION_VALUE + "')) t_order";
    private static final String LEGACY = "SELECT amt FROM (SELECT * FROM sales.t_order WHERE (dept = 'D20')) t_order";
    private static final String INJECTED = "SELECT amt FROM sales.t_order WHERE amt > 0";
    private static final String BLOCKED = "SELECT * FROM sales.t_order o JOIN sales.t_item i ON o.id = i.order_id";

    private final DbSource conn = DbSource.builder()
            .id(71L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();

    private final SimilarityService similarity = mock(SimilarityService.class);
    private final QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
    private final Map<Long, QueryGuardSql> rows = new LinkedHashMap<>();
    private final Map<String, String> texts = new HashMap<>();
    private final AtomicLong ids = new AtomicLong();

    private QueryGuardGateService gate;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> texts.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.YAJA_SQL), anyString(), anyString(), anyString());
        when(textStore.readBatch(eq(TextStoreEntityType.YAJA_SQL), anyList(), anyString())).thenAnswer(inv -> {
            Map<String, String> found = new HashMap<>();
            for (String id : inv.<List<String>>getArgument(1)) {
                String text = texts.get(id + "/" + inv.getArgument(2));
                if (text != null) found.put(id, text);
            }
            return found;
        });

        when(sqlRepository.findByDbConnectionIdAndSqlHash(anyLong(), anyString())).thenAnswer(inv -> rows.values()
                .stream().filter(r -> r.getSqlHash().equals(inv.getArgument(1))).findFirst());
        when(sqlRepository.findAllById(anyList())).thenAnswer(inv -> inv.<List<Long>>getArgument(0).stream()
                .map(rows::get).filter(r -> r != null).toList());
        QueryGuardSqlRowCreator rowCreator = mock(QueryGuardSqlRowCreator.class);
        when(rowCreator.create(anyLong(), anyString(), anyString(), any(), any())).thenAnswer(inv ->
                row(inv.getArgument(1), inv.getArgument(3), null));
        QueryGuardVerdictRepository verdicts = mock(QueryGuardVerdictRepository.class);
        when(verdicts.save(any())).thenAnswer(inv -> QueryGuardVerdict.builder().id(ids.incrementAndGet()).build());
        DbSourceRepository connections = mock(DbSourceRepository.class);
        when(connections.findById(conn.getId())).thenReturn(Optional.of(conn));

        QueryGuardSqlLifecycleService lifecycle = new QueryGuardSqlLifecycleService(
                sqlRepository, verdicts, mock(QueryGuardExecutionRepository.class),
                mock(QueryGuardStateChangeRepository.class), textStore, mock(QueryGuardSafePoolResyncService.class),
                mock(QueryGuardSettingsResolver.class), connections, mock(QueryGuardSafePoolSyncTracker.class),
                mock(QueryGuardPoolGenerationService.class), rowCreator, PhysicalSqlGateways.passthrough(),
                mock(QueryGuardMeasurementOperator.class), mock(PlatformTransactionManager.class));

        QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);
        when(settings.enabledFor(any())).thenReturn(true);
        when(settings.responseTopK(any())).thenReturn(5);
        when(settings.similarityBlockThreshold(any())).thenReturn(0.5);
        gate = new QueryGuardGateService(similarity, lifecycle, settings);
    }

    @Test
    @DisplayName("다른 요청자의 셰이핑본이 최근접이면 그 셰이핑 전 본문이 실리고, 규칙 조각과 권한 값은 실리지 않는다")
    void aShapedNeighborIsShownAsItsUnshapedText() {
        long shaped = passes(shapedByTheAgentPath());

        QueryGuardGateDecision decision = blockedNear(shaped);

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getNeighbors()).extracting(Neighbor::safeSql).containsExactly(UNSHAPED);
        assertThat(decision.getNeighbors()).extracting(Neighbor::safeSql)
                .noneMatch(text -> text.contains(PERMISSION_VALUE));
    }

    @Test
    @DisplayName("규칙 값을 읽는 문장과 셰이핑 여부가 남지 않은 예전 행은 빠지고, 운영자가 직접 등록한 행은 그대로 보인다")
    void neighborsWithoutAnUnshapedTextAreLeftOut() {
        long ruleValues = passes(physicalGateway().unshapedRuleValues("SELECT dept FROM sales.t_grant WHERE grantee = {{user}}", conn,
                        "행이 사람에게 가지 않는다", "operator", marked -> marked.replace("{{user}}", "'u-7'")));
        long legacy = row(LEGACY, QueryGuardSqlState.SAFE, QueryGuardAddedVia.NIGHT_PROMOTION).getId();
        long injected = row(INJECTED, QueryGuardSqlState.SAFE, QueryGuardAddedVia.HUMAN_INJECTION).getId();

        QueryGuardGateDecision decision = blockedNear(ruleValues, legacy, injected);

        assertThat(decision.getNeighbors()).extracting(Neighbor::safeSql).containsExactly(INJECTED);
    }

    @Test
    @DisplayName("판정이 통과면 이웃을 싣지 않는다 — 보일 자리가 없는 pool 본문을 결정에 들고 다니지 않는다")
    void aPassCarriesNoNeighbors() {
        long injected = row(INJECTED, QueryGuardSqlState.SAFE, QueryGuardAddedVia.HUMAN_INJECTION).getId();
        when(similarity.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(injected, INJECTED, 0.9)), MODEL, "PASS", "PASS", null));

        QueryGuardGateDecision decision = QueryGuardGateService.admit(gate, ExecutableSqlFixtures.of(BLOCKED), conn,
                "u-2", "wf-2", QueryGuardGateService.Stage.BLOCK).decision();

        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.getNeighbors()).isEmpty();
    }

    /** 요청자 A 의 실행 — 이 DB Source 의 pool 이 아직 비어 판정 없이 통과하고, 행이 처음 생긴다. */
    private long passes(ExecutableSql sql) {
        when(similarity.searchTopK(any(), anyInt())).thenReturn(SimilarityResult.empty(MODEL));
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(gate, sql, conn, "u-1", "wf-1",
                QueryGuardGateService.Stage.BLOCK);
        assertThat(admission.blocked()).isFalse();
        return admission.decision().getSqlId();
    }

    /** 요청자 B 의 실행 — 판정측이 {@code neighborIds} 를 pool 본문 그대로 최근접으로 돌려주며 막는다. */
    private QueryGuardGateDecision blockedNear(long... neighborIds) {
        List<Neighbor> nearest = new ArrayList<>();
        for (long id : neighborIds) {
            nearest.add(new Neighbor(id, texts.get(id + "/" + QueryGuardSqlLifecycleService.FIELD_SQL), 0.8));
        }
        SimilarityResult blocked = new SimilarityResult(nearest, MODEL, "BLOCK", "BLOCK",
                new SimilarityResult.Evidence(neighborIds[0], 0.8, null, 0.9, "BLOCK", null,
                        List.of(), List.of(), List.of()));
        // 이웃은 그 자신으로 판정하면 통과한다 — 막힌 것은 BLOCKED 하나다.
        when(similarity.searchTopK(any(), anyInt())).thenAnswer(inv -> BLOCKED.equals(
                inv.<SimilarityQuery>getArgument(0).physicalSql()) ? blocked
                : new SimilarityResult(nearest, MODEL, "PASS", "PASS", null));
        return QueryGuardGateService.admit(gate, ExecutableSqlFixtures.of(BLOCKED), conn, "u-2", "wf-2",
                QueryGuardGateService.Stage.BLOCK).decision();
    }

    private ExecutableSql shapedByTheAgentPath() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(UNSHAPED).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.applyAccessRules(any(), any(), any()))
                .thenReturn(AccessShaper.ShapeResult.shaped(SHAPED, List.of(), List.of()));

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gatewayOnVersion();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(UNSHAPED).userId("u-1").connection(conn).option(SqlExecutionOption.EXECUTE)
                .analysis(analysis).accessShaper(shaper).build();
        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);
        assertThat(executable.sql().sql()).isEqualTo(SHAPED);
        return executable.sql();
    }

    @SuppressWarnings("unchecked")
    private static PhysicalSqlGateway physicalGateway() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);
        return new PhysicalSqlGateway(factory, mock(ObjectProvider.class));
    }

    private QueryGuardSql row(String sql, QueryGuardSqlState state, QueryGuardAddedVia addedVia) {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql row = QueryGuardSql.builder().id(ids.incrementAndGet()).dbConnectionId(conn.getId())
                .sqlHash(QueryGuardSqlLifecycleService.sqlHash(sql, conn.resolveDialect())).state(state)
                .addedVia(addedVia).stateChangedAt(now).createdAt(now).build();
        rows.put(row.getId(), row);
        texts.put(row.getId() + "/" + QueryGuardSqlLifecycleService.FIELD_SQL, sql);
        return row;
    }
}
