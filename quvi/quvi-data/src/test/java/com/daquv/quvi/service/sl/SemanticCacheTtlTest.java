package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sl.retrieval.TableRetrieverLoader;
import com.daquv.quvi.service.sl.retrieval.RetrievalConfigKeys;
import com.daquv.quvi.service.sl.retrieval.RetrievalConfigService;
import com.daquv.quvi.service.sl.retrieval.RetrievalDomain;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * Purpose: invariant — 다른 instance 가 DB 에 쓴 값은 무효화 event 가 닿지 않아도 TTL 안에 이 instance 의 Semantic
 * 캐시(Code Mapping 조합 컬럼, model retriever, join 컬럼 등식, retrieval 가중치)에 보인다. 캐시는 DB 에서 다시 만들 수 있는 사본이다.
 *
 * Rule: DEP-D8, CM-A8
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SemanticCacheTtlTest {

    private static final Long VERSION = 7L;
    private static final long TTL = 1_000;

    private final AtomicLong now = new AtomicLong(1_000_000);

    @Mock private SemanticTableRepository tableRepository;
    @Mock private RetrievalConfigService retrievalConfigService;
    @Mock private ColumnHintResolver columnHintResolver;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;

    private VersionCacheTtl clock() {
        return new VersionCacheTtl(TTL, now::get);
    }

    @BeforeEach
    void resetClock() {
        now.set(1_000_000);
    }

    @Test
    void renewReportsExpiryOnceAfterTtl() {
        VersionCacheTtl ttl = clock();

        assertThat(ttl.renew(VERSION)).as("첫 호출은 stamp 만 찍는다").isFalse();
        now.addAndGet(TTL - 1);
        assertThat(ttl.renew(VERSION)).isFalse();
        now.addAndGet(1);
        assertThat(ttl.renew(VERSION)).as("TTL 이 지나면 한 번만 true").isTrue();
        assertThat(ttl.renew(VERSION)).isFalse();
    }

    @Test
    void tableRetrieverSeesAnotherInstancesWriteAfterTtl() {
        QueryableTables queryableTables = mock(QueryableTables.class);
        when(queryableTables.of(VERSION)).thenAnswer(
                inv -> new QueryableTables.Split(tableRepository.findByVersionIdOrderByNameAsc(VERSION), Set.of()));
        TableRetrieverLoader loader = new TableRetrieverLoader(queryableTables, retrievalConfigService);
        ReflectionTestUtils.setField(loader, "ttl", clock());
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(model("a")));

        assertThat(loader.load(VERSION).corpusSize()).isEqualTo(1);

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(model("a"), model("b")));
        now.addAndGet(TTL - 1);
        assertThat(loader.load(VERSION).corpusSize()).as("TTL 안에서는 캐시").isEqualTo(1);
        now.addAndGet(1);
        assertThat(loader.load(VERSION).corpusSize()).as("TTL 뒤에는 DB 의 새 값").isEqualTo(2);
    }

    @Test
    void retrievalWeightsSeeAnotherInstancesWriteAfterTtl() {
        RetrievalConfigRepository repository = mock(RetrievalConfigRepository.class);
        RetrievalConfigService service = new RetrievalConfigService(repository, event -> { });
        ReflectionTestUtils.setField(service, "ttl", clock());
        String table = RetrievalDomain.TABLE.value();
        when(repository.findByVersionIdAndDomain(VERSION, table)).thenReturn(List.of(weight(0.3)));

        assertThat(service.get(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25)).hasValue(0.3);

        when(repository.findByVersionIdAndDomain(VERSION, table)).thenReturn(List.of(weight(0.9)));
        now.addAndGet(TTL - 1);
        assertThat(service.get(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25))
                .as("TTL 안에서는 캐시").hasValue(0.3);
        now.addAndGet(1);
        assertThat(service.get(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25))
                .as("TTL 뒤에는 DB 의 새 값").hasValue(0.9);
    }

    @Test
    void codeMappingCombinedColumnsSeeAnotherInstancesWriteAfterTtl() {
        LayerVersionRepository layerVersions = mock(LayerVersionRepository.class);
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(1L);
        when(layerVersions.findById(VERSION)).thenReturn(Optional.of(version));
        CodeMappingRepository codeMappings = mock(CodeMappingRepository.class);
        CodeMappingService service = new CodeMappingService(codeMappings,
                mock(CodeAutoValueStore.class), mock(UniverseService.class), layerVersions,
                mock(SlVersionService.class), columnHintResolver, mock(PlatformTransactionManager.class));
        ReflectionTestUtils.setField(service, "ttl", clock());
        when(codeMappings.findByVersionIdOrderByColumnHint(VERSION)).thenReturn(List.of(combined("BR.BR_CD,PRD.S_CD")));

        assertThat(service.loadCombinedByVersion(VERSION)).singleElement()
                .satisfies(m -> assertThat(m.parts()).hasSize(2));

        when(codeMappings.findByVersionIdOrderByColumnHint(VERSION))
                .thenReturn(List.of(combined("BR.BR_CD,ACCT.L_CD,PRD.S_CD")));
        now.addAndGet(TTL - 1);
        assertThat(service.loadCombinedByVersion(VERSION)).singleElement()
                .as("TTL 안에서는 캐시").satisfies(m -> assertThat(m.parts()).hasSize(2));
        now.addAndGet(1);
        assertThat(service.loadCombinedByVersion(VERSION)).singleElement()
                .as("TTL 뒤에는 DB 의 새 값").satisfies(m -> assertThat(m.parts()).hasSize(3));

        // 수명 만료로 다시 build 된 entry 도 자기 build 때부터 수명을 센다 — lookup 이 없던 공백 뒤 첫 lookup 이 옛 값을 내지 않는다.
        when(codeMappings.findByVersionIdOrderByColumnHint(VERSION))
                .thenReturn(List.of(combined("BR.BR_CD,PRD.S_CD,ACCT.L_CD,ACCT.M_CD")));
        now.addAndGet(TTL * 5);
        assertThat(service.loadCombinedByVersion(VERSION)).singleElement()
                .satisfies(m -> assertThat(m.parts()).hasSize(4));
    }

    @Test
    void joinColumnEqualitiesSeeAnotherInstancesWriteAfterTtl() {
        JoinAdjacencyIndexLoader loader = new JoinAdjacencyIndexLoader(joinRepository, mock(QueryableTables.class),
                mock(LayerVersionRepository.class), joinExprAnalyzer);
        ReflectionTestUtils.setField(loader, "ttl", clock());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of());
        when(joinExprAnalyzer.columnEqualities(any(), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(new SelectAliasTrace.ColumnEquality(null, null)));

        assertThat(loader.columnEqualities(VERSION)).isEmpty();
        now.addAndGet(TTL - 1);
        assertThat(loader.columnEqualities(VERSION)).isEmpty();
        now.addAndGet(1);
        assertThat(loader.columnEqualities(VERSION)).hasSize(1);
    }

    private static CodeMapping combined(String combinedColumns) {
        return CodeMapping.builder().columnHint("br_prd").combinedColumns(combinedColumns)
                .universeId(1L).versionId(VERSION).build();
    }

    private static RetrievalConfig weight(double value) {
        return RetrievalConfig.builder().versionId(VERSION).domain(RetrievalDomain.TABLE.value())
                .configKey(RetrievalConfigKeys.WEIGHT_BM25).configValue(value).build();
    }

    private static SemanticTable model(String name) {
        SemanticTable model = SemanticTable.builder().versionId(VERSION).name(name).tableName(name).build();
        ReflectionTestUtils.setField(model, "tableId", (long) name.hashCode());
        return model;
    }
}
