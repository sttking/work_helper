package com.daquv.quvi.service.queryguard.gate.similarity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 판정이 게이트와 같은 프로세스에 들어오면서 <b>실제로 달라지는 것</b>을 잠근다.
 *
 * <p>잠그는 주장 넷:
 * <ul>
 *   <li><b>재기동 직후에도 게이트가 열려 있지 않다.</b> pool 을 받은 적 없는 상태로 판정이 들어오면
 *       권위에서 채운 뒤에 판정한다 — 종전에는 그 창 동안 이웃 없음이 나가고 게이트가 그것을
 *       PASS 로 읽었다.</li>
 *   <li><b>Bench bank 는 판정용 bank 를 덮지 않고, 비어도 권위에서 채우지 않는다.</b> 채우면 Bench 가
 *       라이브 pool 을 재면서 화면에는 테스트 집합을 잰 것처럼 보인다.</li>
 *   <li><b>읽히지 않는 질의는 빈 결과가 아니라 실패다.</b> 빈 결과는 게이트에서 PASS 로 읽혀,
 *       막아야 할 순간에 통과시킨다.</li>
 *   <li><b>SQL 은 그 DB Source 의 방언으로 읽는다.</b> 고정 방언 하나로 읽으면 백틱·대괄호 인용·방언
 *       이스케이프를 쓰는 DB Source 의 평범한 질의가 매번 fail-closed 로 막히고, MySQL 의 {@code "..."}
 *       문자열은 식별자로 읽혀 값이 지문에 남는다.</li>
 * </ul>
 *
 * Rule: YJ-A2, YJ-A7, YJ-Q017, YJ-Q026, YJ-Q037
 */
@DisplayName("in-process 판정")
class SimilarityServiceTest {

    private static final long CONN = 7L;
    private static final String PG = "postgres";
    private static final String FAST = "SELECT a FROM t WHERE a = 1";
    private static final String SLOW = "SELECT a FROM t t1, t t2 WHERE t1.a > t2.b";

    private final List<SafePoolEntry> authority = new ArrayList<>(List.of(
            new SafePoolEntry(1L, FAST),
            new SafePoolEntry(2L, "SELECT b FROM t WHERE b = 2"),
            new SafePoolEntry(3L, SLOW, 9_000L, true)));

    private final AtomicInteger loads = new AtomicInteger();
    private long capMs = 5_000L;

    private SimilarityService model() {
        SafePoolSource source = new SafePoolSource() {
            @Override
            public List<SafePoolEntry> loadSafeEntries(long dbConnectionId) {
                loads.incrementAndGet();
                return authority;
            }

            @Override
            public long executeCapMs(long dbConnectionId) {
                return capMs;
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<SafePoolSource> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(source);
        return new SimilarityService(provider);
    }

    @Test
    @DisplayName("pool 을 받은 적 없어도 첫 판정 전에 권위에서 채운다")
    void warmsUpBeforeTheFirstJudgement() {
        SimilarityService model = model();

        SimilarityResult result = model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 3);

        assertThat(result.isEmpty()).as("빈 결과는 게이트에서 PASS 다 — 재기동 창이 그대로 남는다").isFalse();
        assertThat(loads.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("한 번 채운 뒤에는 다시 권위를 읽지 않는다")
    void warmsUpOnce() {
        SimilarityService model = model();

        model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 3);
        model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 3);

        assertThat(loads.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Bench bank 는 비어도 채우지 않는다 — 채우면 하니스가 라이브 pool 을 잰다")
    void benchBankIsNeverWarmedFromAuthority() {
        SimilarityService model = model();

        SimilarityResult result = model.probe(CONN, FAST, 3);

        assertThat(result.isEmpty()).isTrue();
        assertThat(loads.get()).isZero();
    }

    @Test
    @DisplayName("Bench 적재는 판정용 bank 를 덮지 않는다")
    void benchLoadDoesNotTouchTheLiveBank() {
        SimilarityService model = model();
        model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 3); // 라이브 bank 를 채운다

        model.replaceBenchPool(CONN, PG, List.of(new SafePoolEntry(99L, "SELECT z FROM other")));

        assertThat(model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 3).neighbors())
                .extracting(Neighbor::sqlId)
                .as("라이브 판정이 Bench 항목을 보고 있다")
                .doesNotContain(99L);
        assertThat(model.benchStatus(CONN).entries()).isEqualTo(1);
    }

    /**
     * ⚠️ 이웃이 없다는 것은 언제나 <b>pool 에 대한 사실</b>이어야 하고 인자에 대한 사실이어선
     * 안 된다 — 게이트가 이웃 없음을 "비교 대상이 없다 = 통과" 로 읽으므로, k 를 0 으로 넘기는
     * 호출자 버그가 그대로 PASS 가 된다.
     */
    @Test
    @DisplayName("k<=0 은 빈 결과가 되지 않는다 — 호출자 버그가 PASS 로 둔갑하지 않게")
    void nonPositiveKIsClampedNotAnsweredEmpty() {
        SimilarityService model = model();

        assertThat(model.searchTopK(new SimilarityQuery(CONN, PG, FAST), 0).neighbors()).isNotEmpty();
        assertThat(model.searchTopK(new SimilarityQuery(CONN, PG, FAST), -1).neighbors()).isNotEmpty();
    }

    @Test
    @DisplayName("읽히지 않는 질의는 빈 결과가 아니라 실패다 — 게이트가 fail-closed 로 귀결한다")
    void unreadableQueryFailsClosed() {
        SimilarityService model = model();

        assertThatThrownBy(() -> model.searchTopK(new SimilarityQuery(CONN, PG, "이건 SQL 이 아니다 ~~~"), 3))
                .isInstanceOf(SimilarityUnavailableException.class);
    }

    @Test
    @DisplayName("느린 이력은 이웃으로 나가지 않는다 — 화면이 그것을 '최근접 안전 대안'으로 읽는다")
    void slowHistoryIsNeverOfferedAsANeighbour() {
        SimilarityService model = model();

        assertThat(model.searchTopK(new SimilarityQuery(CONN, PG, SLOW), 5).neighbors())
                .extracting(Neighbor::sqlId)
                .doesNotContain(3L);
    }

    /**
     * ⚠️ 느린 행은 판정의 <b>증거</b>다 — pool 공급 경로(교체·워밍업)가 그것을 거르면 차단 근거가
     * 통째로 사라져 닮은 느린 질의가 전부 통과한다.
     */
    @Test
    @DisplayName("느린 행은 판정 재료로 그대로 실린다 — 워밍업 경로")
    void slowRowsReachTheJudgementAsEvidence() {
        SimilarityService model = model();

        SimilarityResult result = model.searchTopK(new SimilarityQuery(CONN, PG, SLOW), 5);

        assertThat(result.evidence().bestSlowId())
                .as("느린 증거가 사라지면 판정할 재료를 잃는다")
                .isEqualTo(3L);
    }

    @Test
    @DisplayName("느린 행은 판정 재료로 그대로 실린다 — 교체 경로")
    void replaceKeepsSlowRows() {
        SimilarityService model = model();

        model.replaceSafePool(CONN, PG, capMs, authority);

        assertThat(loads.get()).as("교체가 있었으면 워밍업은 일어나지 않는다").isZero();
        assertThat(model.searchTopK(new SimilarityQuery(CONN, PG, SLOW), 5).evidence().bestSlowId())
                .isEqualTo(3L);
    }

    static Stream<Arguments> dialectOnlySql() {
        return Stream.of(
                Arguments.of("mysql", "SELECT `name` FROM `users` WHERE `id` = 1"),
                Arguments.of("bigquery", "SELECT `name` FROM `proj.ds.users` WHERE id = 1"),
                Arguments.of("tsql", "SELECT TOP 10 [name] FROM [dbo].[users] WITH (NOLOCK)"),
                Arguments.of("oracle", "SELECT id FROM emp START WITH mgr IS NULL CONNECT BY PRIOR id = mgr"),
                Arguments.of("mysql", "SELECT name FROM users WHERE note = 'it\\'s'"));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("dialectOnlySql")
    @DisplayName("그 DB Source 의 방언으로만 읽히는 SQL 도 판정 입력이 된다")
    void readsSqlInItsDbSourcesDialect(String dialect, String sql) {
        SimilarityService model = model();
        model.replaceSafePool(CONN, dialect, capMs, List.of(new SafePoolEntry(1L, sql)));

        SimilarityResult result = model.searchTopK(new SimilarityQuery(CONN, dialect, sql), 1);

        assertThat(result.top().score()).as("pool 항목도 질의도 같은 방언으로 읽혀야 자기 자신과 같다")
                .isCloseTo(1.0, within(1e-9));
    }

    @Test
    @DisplayName("MySQL 의 큰따옴표 문자열은 리터럴로 읽혀 값이 지문에 남지 않는다")
    void mysqlDoubleQuotedStringIsALiteral() {
        SimilarityService model = model();
        model.replaceSafePool(CONN, "mysql", capMs,
                List.of(new SafePoolEntry(1L, "SELECT id FROM users WHERE name = \"Kim\"")));

        SimilarityResult result = model.searchTopK(
                new SimilarityQuery(CONN, "mysql", "SELECT id FROM users WHERE name = \"Lee\""), 1);

        assertThat(result.top().score()).as("식별자로 읽히면 값이 남아 같은 모양이 갈린다")
                .isCloseTo(1.0, within(1e-9));
    }

    @Test
    @DisplayName("판정 모델은 하나다 — model_version 이 그 이름을 댄다")
    void theJudgementModelIsTheOnlyOne() {
        assertThat(model().target()).isEqualTo("wlknn-binary-v2");
        assertThat(model().searchTopK(new SimilarityQuery(CONN, PG, FAST), 3).modelVersion())
                .isEqualTo("wlknn-binary-v2");
    }
}
