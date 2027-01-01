package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Purpose: property — Branch 생성의 version 복사(copyVersionData + copyContextToVersion)가 내는 SQL 문장 수는
 * 설명이 달린 Element·Expression·Model 수와 무관한 상수다. (Code Mapping 은 id 를 sequence 로 50개씩 받아
 * 50행씩 묶어 넣으므로 50개 단위로만 는다 — 여기서는 양쪽 같은 수로 둔다.)
 *
 * <p>incident 2026-11-09 CI: 무관한 PR 에서 36 대 37 로 갈렸다 — 50개 묶음은 context 전체가 나눠 써서, 앞서 돈
 * 테스트가 쓴 id 수에 따라 복사 도중 nextval 이 한쪽에만 끼었다.
 *
 * <p>incident 2026-10-14 quvi-test: DB 가 느린 시간대에 Branch 생성이 1분을 넘겼다 — 설명 복사가 200개씩
 * 읽어 다시 쓰느라 한 요청이 text_store 를 7번 넘게 읽었고 한 번에 5–17초였다.
 *
 * Rule: SL-I35, SL-I36
 */
class VersionCopyStatementCountTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private TextStoreService textStoreService;
    @PersistenceContext private EntityManager em;

    private int nextVersion = 1;

    // Code Mapping·값 sequence 의 allocationSize. 복사가 id 를 정확히 이만큼 받아야 pool 이 어디까지 찼든 nextval 이
    // 꼭 한 번 나간다 — 몇 개만 받으면 같은 context 의 앞선 테스트가 남긴 pool 잔량에 따라 0번 또는 1번이라
    // 한쪽 문장 수만 1 는다.
    private static final int ID_POOL = 50;

    @Test
    void copyStatementCountIndependentOfSemanticLayerSize() {
        // 450 = TextStoreService.IN_CHUNK(200) 를 두 번 넘긴다 — 200개씩 읽던 경로면 반드시 갈린다
        long small = countCopyStatements(seed(2, 2, 1, ID_POOL, 1));
        long large = countCopyStatements(seed(450, 450, 450, ID_POOL, 1));

        assertThat(large).isEqualTo(small);
    }

    @Test
    void copyCarriesDescriptionsCommentsAndCodeMappingsUnderTargetKeys() {
        Seeded s = seed(3, 3, 1, 2, 3);
        Long to = newVersion();

        dataCopyService.copyVersionData(s.versionId, to);
        dataCopyService.copyContextToVersion(s.versionId, to);
        em.flush();
        em.clear();

        for (Long id : s.columnIds) {
            assertThat(textStoreService.read(TextStoreEntityType.GRAPH_COLUMN, SlTextStoreKey.of(to, id), "description"))
                    .isEqualTo(columnDescription(id));
        }
        // expression 의 SQL(설명 주석 포함)은 text store 에 살고, 복사본은 새 키 아래에서 읽혀야 한다
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(to))
                .extracting(SemanticExpression::getExpr)
                .containsExactly("SUM(orders.c0)", "SUM(orders.c1)", "SUM(orders.c2)");
        assertThat(textStoreService.read(TextStoreEntityType.GRAPH_TABLE, SlTextStoreKey.of(to, s.tableIds.get(0)),
                "sourceComments")).isEqualTo("{\"table\":\"orders\"}");
        // 원본은 그대로 남는다
        assertThat(textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(s.versionId, s.columnIds.get(0)), "description"))
                .isEqualTo(columnDescription(s.columnIds.get(0)));

        List<CodeMapping> copied = codeMappingRepository.findByVersionIdOrderByColumnHint(to);
        assertThat(copied).extracting(CodeMapping::getColumnHint).containsExactly("orders.c0", "orders.c1");
        List<Long> copiedIds = copied.stream().map(CodeMapping::getId).toList();
        assertThat(codeValueRepository.findByCodeMappingIdIn(copiedIds))
                .extracting(CodeValue::getName, CodeValue::getCodeValue)
                .containsExactlyInAnyOrder(
                        tuple("n0-0", "v0-0"), tuple("n0-1", "v0-1"), tuple("n0-2", "v0-2"),
                        tuple("n1-0", "v1-0"), tuple("n1-1", "v1-1"), tuple("n1-2", "v1-2"));
    }

    // 여러 chunk(4000자 초과)에 걸치는 본문도 섞는다 — 행 단위 복사가 seq 를 그대로 옮기는지 본다.
    private static String columnDescription(Long id) {
        return id % 2 == 0 ? "element " + id : "x".repeat(9000) + id;
    }

    private long countCopyStatements(Seeded s) {
        Long to = newVersion();
        em.flush();
        em.clear();
        // SessionFactory 의 Statistics 는 같은 컨텍스트에서 도는 @Scheduled tick 의 문장까지 세어 가끔 갈린다 —
        // 이 테스트 트랜잭션의 세션이 낸 문장만 센다.
        PreparedStatementCounter counter = new PreparedStatementCounter();
        em.unwrap(Session.class).addEventListeners(counter);
        startFreshIdBlocks(counter);
        em.flush();
        em.clear();
        counter.count = 0;
        dataCopyService.copyVersionData(s.versionId, to);
        dataCopyService.copyContextToVersion(s.versionId, to);
        em.flush();
        long count = counter.count;
        // 실제로 다 옮겼는지 — 아무것도 안 옮겨 상수가 나온 게 아님을 보장
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(to)).hasSize(s.codeMappings);
        assertThat(textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(to, s.columnIds.get(s.columnIds.size() - 1)), "description")).isNotNull();
        return count;
    }

    // 재기 직전에 Code Mapping·Code Value sequence 를 막 새 묶음을 받은 자리로 맞춘다 — 양쪽 복사가 같은 자리에서
    // id 를 받기 시작해 nextval 수가 갈리지 않는다. save 는 id 만 받고 INSERT 는 flush 로 미루므로, save 하나에
    // 문장이 나갔으면 그게 nextval 이다.
    private void startFreshIdBlocks(PreparedStatementCounter counter) {
        Long padVersion = newVersion();
        CodeMapping pad = untilBlockFetched(counter, i -> codeMappingRepository.save(CodeMapping.builder()
                .universeId(universeIdFor(1)).versionId(padVersion).columnHint("pad" + i).build()));
        untilBlockFetched(counter, i -> codeValueRepository.save(CodeValue.builder().codeMappingId(pad.getId())
                .name("pad" + i).codeValue("pad").source(CodeAutoValueStore.MANUAL).build()));
    }

    private static <T> T untilBlockFetched(PreparedStatementCounter counter, IntFunction<T> save) {
        for (int i = 0; i <= 50; i++) {
            counter.count = 0;
            T saved = save.apply(i);
            if (counter.count > 0) return saved;
        }
        throw new IllegalStateException("save 를 51번 해도 sequence 를 부르지 않았다 — allocationSize 가 바뀌었나");
    }

    private Seeded seed(int elements, int expressions, int models, int codeMappings, int valuesPerMapping) {
        Long versionId = newVersion();
        List<Long> tableIds = new ArrayList<>();
        SemanticTable model = null;
        for (int i = 0; i < models; i++) {
            SemanticTable m = tableRepository.save(SemanticTable.builder()
                    .versionId(versionId).universeSourceId(universeSourceIdFor(1))
                    .name(i == 0 ? "orders" : "orders" + i).tableName(i == 0 ? "orders" : "orders" + i).build());
            tableIds.add(m.getTableId());
            if (model == null) model = m;
            textStoreService.write(TextStoreEntityType.GRAPH_TABLE, SlTextStoreKey.of(versionId, m.getTableId()),
                    "sourceComments", "{\"table\":\"" + m.getTableName() + "\"}");
        }
        List<Long> columnIds = new ArrayList<>();
        for (int i = 0; i < elements; i++) {
            SemanticColumn el = columnRepository.save(SemanticColumn.builder()
                    .versionId(versionId).tableId(model.getTableId())
                    .name("c" + i).column("c" + i).type("string")
                    .visibility(ColumnVisibility.INCLUDED).build());
            columnIds.add(el.getColumnId());
            textStoreService.write(TextStoreEntityType.GRAPH_COLUMN, SlTextStoreKey.of(versionId, el.getColumnId()),
                    "description", columnDescription(el.getColumnId()));
        }
        List<Long> expressionIds = new ArrayList<>();
        for (int i = 0; i < expressions; i++) {
            SemanticExpression ex = expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                    .versionId(versionId).expr("SUM(orders.c" + i + ")").build());
            expressionIds.add(ex.getExpressionId());
        }
        for (int i = 0; i < codeMappings; i++) {
            CodeMapping m = codeMappingRepository.save(CodeMapping.builder()
                    .universeId(universeIdFor(1)).versionId(versionId).columnHint("orders.c" + i).build());
            for (int j = 0; j < valuesPerMapping; j++) {
                codeValueRepository.save(CodeValue.builder().codeMappingId(m.getId())
                        .name("n" + i + "-" + j).codeValue("v" + i + "-" + j)
                        .source(CodeAutoValueStore.MANUAL).build());
            }
        }
        em.flush();
        return new Seeded(versionId, tableIds, columnIds, expressionIds, codeMappings);
    }

    private Long newVersion() {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1)).version(nextVersion)
                .branchName("copy-count-" + nextVersion++).status(LayerVersionStatus.ACTIVE).build())
                .getVersionId();
    }

    // 세션에서 떼는 API 가 없어 세션이 끝날 때까지 남는다 — 측정 직후 값을 읽어 둔다.
    private static final class PreparedStatementCounter implements SessionEventListener {
        private long count;

        @Override
        public void jdbcPrepareStatementStart() {
            count++;
        }
    }

    private record Seeded(Long versionId, List<Long> tableIds, List<Long> columnIds, List<Long> expressionIds,
                          int codeMappings) {
    }
}
