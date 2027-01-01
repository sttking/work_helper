package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;

/**
 * Purpose: invariant — <b>한 문장이 소스 둘의 model 을 섞으면 실행되지 않는다.</b>
 *
 * <p>같이 잠그는 것 둘:
 * <ul>
 *   <li>어느 소스로 갈지는 <b>agent 가 지목하지 않고 참조 model 이 정한다</b> — 도구에 소스 인자가
 *       없는 것이 이 유도에 기대고 있다.</li>
 *   <li>거부 문구는 <b>의미 공간</b>에만 산다 — 물리 테이블명도, 소스의 정체(이름·개수·좌표)도
 *       담기지 않는다. 담기면 semantic layer 가 가린 것이 거부 메시지로 새어 나간다.</li>
 * </ul>
 *
 * Rule: UNI-I5
 */
@ExtendWith(MockitoExtension.class)
class SqlSourceRouterTest {

    private static final Long VERSION_ID = 7L;
    private static final Long SOURCE_A = 100L;
    private static final Long SOURCE_B = 200L;

    @Mock
    private SemanticTableRepository semanticTableRepository;

    private SqlSourceRouter router;

    private SemanticTable model(String name, String tableName, Long universeSourceId) {
        SemanticTable m = mock(SemanticTable.class);
        lenient().when(m.getName()).thenReturn(name);
        lenient().when(m.getTableName()).thenReturn(tableName);
        lenient().when(m.getUniverseSourceId()).thenReturn(universeSourceId);
        return m;
    }

    private void givenTables(SemanticTable... models) {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(models));
        router = new SqlSourceRouter(new SqlTableResolver(semanticTableRepository, mock(LayerVersionRepository.class), new ActiveMainManifestCache()));
    }

    @Test
    void tablesOfOneSource_deriveThatSource() {
        givenTables(model("주문", "T_ORDER", SOURCE_A), model("주문상세", "T_ORDER_DTL", SOURCE_A));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("주문", "주문상세"));

        assertThat(route.rejected()).isFalse();
        assertThat(route.resolved()).isTrue();
        assertThat(route.universeSourceId()).isEqualTo(SOURCE_A);
        assertThat(route.physicalTables()).containsEntry("주문", "T_ORDER").containsEntry("주문상세", "T_ORDER_DTL");
    }

    @Test
    void tablesSpanningTwoSources_areRejected() {
        givenTables(model("주문", "T_ORDER", SOURCE_A), model("재고", "T_STOCK", SOURCE_B));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("주문", "재고"));

        assertThat(route.rejected()).isTrue();
        assertThat(route.resolved()).isFalse();
    }

    /** 거부는 재작성 신호다 — 같이 쓸 수 있는 것끼리 묶여 보여야 agent 가 어떻게 쪼갤지 안다. */
    @Test
    void rejectSentence_groupsTablesThatCanBeReadTogether() {
        givenTables(model("주문", "T_ORDER", SOURCE_A), model("주문상세", "T_ORDER_DTL", SOURCE_A),
                model("재고", "T_STOCK", SOURCE_B));

        // 묶음 안의 순서는 참조 순서다. Set.of 는 순회 순서가 실행마다 달라지므로 순서를 고정해 넘긴다.
        SqlSourceRouter.Route route = router.route(VERSION_ID,
                new LinkedHashSet<>(List.of("주문", "주문상세", "재고")));

        assertThat(route.rejectReason()).contains("[주문, 주문상세]").contains("[재고]");
    }

    /** 물리도 소스의 정체도 새지 않는다 — 이것이 새면 도구 표면에서 물리 은닉이 깨진다. */
    @Test
    void rejectSentence_leaksNeitherPhysicalNamesNorSourceIdentity() {
        givenTables(model("주문", "T_ORDER", SOURCE_A), model("재고", "T_STOCK", SOURCE_B));

        String reason = router.route(VERSION_ID, Set.of("주문", "재고")).rejectReason();

        assertThat(reason).doesNotContain("T_ORDER").doesNotContain("T_STOCK")
                .doesNotContain(String.valueOf(SOURCE_A)).doesNotContain(String.valueOf(SOURCE_B));
    }

    /** SL model 을 하나도 안 짚은 문장(첨부 표 단독 등)은 이 축의 판정 대상이 아니다. */
    @Test
    void statementWithoutTables_isNotJudged() {
        givenTables(model("주문", "T_ORDER", SOURCE_A));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("어떤_EK_표"));

        assertThat(route.rejected()).isFalse();
        assertThat(route.resolved()).isFalse();
    }

    /** version 이 없으면 model 도 없다 — 조회 없이 판정을 건너뛴다. */
    @Test
    void withoutVersion_isNotJudged() {
        router = new SqlSourceRouter(new SqlTableResolver(semanticTableRepository, mock(LayerVersionRepository.class), new ActiveMainManifestCache()));

        assertThat(router.route(null, Set.of("주문")).rejected()).isFalse();
    }

    /** 소스가 다른 동명 테이블은 정상 상태다 — 이름순 첫 model 의 소스로 조용히 가면 안 된다. */
    @Test
    void samePhysicalTableInTwoSources_isRejectedWhenNothingTellsWhichOne() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("CUSTOMER"));

        assertThat(route.rejected()).isTrue();
        assertThat(route.resolved()).isFalse();
        assertThat(route.rejectReason()).contains("고객_A").contains("고객_B");
    }

    /** 호출자가 한 DB Source 에 묶여 있으면 그 소스의 것이다 — 이름순 대표가 아니라. */
    @Test
    void samePhysicalTableInTwoSources_followsTheSourceTheCallerIsPinnedTo() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("CUSTOMER"), () -> SOURCE_B);

        assertThat(route.rejected()).isFalse();
        assertThat(route.universeSourceId()).isEqualTo(SOURCE_B);
        assertThat(route.semanticTableNames()).containsExactly("고객_B");
    }

    /** 물리 이름 하나를 묶인 소스로 정해도, 같은 문장이 논리 이름으로 짚은 다른 소스의 table 은 남는다. */
    @Test
    void settlingASharedPhysicalName_keepsTheTableAnotherReferenceNamed() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        for (List<String> references : List.of(List.of("고객_A", "CUSTOMER"), List.of("CUSTOMER", "고객_A"))) {
            SqlSourceRouter.Route route = router.route(VERSION_ID, new LinkedHashSet<>(references), () -> SOURCE_B);

            assertThat(route.rejected()).isTrue();
            assertThat(route.resolved()).isFalse();
            assertThat(route.semanticTableNames()).containsExactlyInAnyOrder("고객_A", "고객_B");
        }
    }

    /** 묶인 소스에 그 이름이 없으면 다른 소스 것으로 대신하지 않는다. */
    @Test
    void samePhysicalTableInTwoSources_isRejectedWhenThePinnedSourceHasNone() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("CUSTOMER"), () -> 999L);

        assertThat(route.rejected()).isTrue();
    }

    /** 논리 이름은 version 안에서 유일하다 — 물리 이름이 겹쳐도 논리 이름으로 쓰면 가려진다. */
    @Test
    void logicalName_resolvesEvenWhenPhysicalNamesCollideAcrossSources() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        SqlSourceRouter.Route route = router.route(VERSION_ID, Set.of("고객_B"));

        assertThat(route.rejected()).isFalse();
        assertThat(route.universeSourceId()).isEqualTo(SOURCE_B);
    }

    /** 같은 이름 거부 문구도 물리 이름과 소스의 정체를 담지 않는다. */
    @Test
    void ambiguousSentence_leaksNeitherPhysicalNamesNorSourceIdentity() {
        givenTables(model("고객_A", "CUSTOMER", SOURCE_A), model("고객_B", "CUSTOMER", SOURCE_B));

        String reason = router.route(VERSION_ID, Set.of("CUSTOMER")).rejectReason();

        assertThat(reason).doesNotContain("CUSTOMER")
                .doesNotContain(String.valueOf(SOURCE_A)).doesNotContain(String.valueOf(SOURCE_B));
    }
}
