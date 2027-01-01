package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.service.queryguard.gate.similarity.wlknn.WlKnnBackend;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 판정 pool 을 들고 있는 자리의 계약. 여기가 어긋나면 <b>판정이 다른
 * 연결·다른 모델·Bench 의 pool 을 보고 서고</b>, 그 사실은 화면 어디에도 안 나온다.
 *
 * <p>잠그는 주장 여섯:
 * <ul>
 *   <li><b>전량 교체다</b> — 페이로드에 없는 항목은 다음 판정의 이웃이 아니다. 증분이면 지운
 *       SQL 이 영영 기준점으로 남는다.</li>
 *   <li><b>키가 (모델, 연결, scope) 3튜플</b>이라 셋 중 하나만 달라도 서로 안 덮는다.</li>
 *   <li><b>워밍업은 한 연결에 한 번</b>이다 — 재기동 직후 그 연결의 질의가 한꺼번에 몰리므로
 *       매번 권위를 읽으면 워밍업이 스스로 부하가 된다.</li>
 *   <li><b>방언이 바뀌면 다시 채운다</b> — 질의는 pool 을 읽은 방언으로 읽히므로, 옛 방언의 pool 을
 *       들고 있으면 같은 SQL 도 닮지 않는다.</li>
 *   <li><b>워밍업은 교체를 덮지 않는다</b> — 비어 있을 때만 채우므로, 읽는 사이 들어온 더 새
 *       전량이 낡은 스냅샷에 밀리지 않는다.</li>
 *   <li><b>받은 수와 색인된 수가 갈린다</b> — 안 읽히는 항목은 조용히 빠지므로 그 차이가
 *       어딘가에 남아야 한다.</li>
 * </ul>
 *
 * Rule: YJ-Q017, YJ-Q026
 */
@DisplayName("판정 pool 보관")
class SafePoolStoreTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");
    private static final long CONN = 41L;
    private static final long CAP_MS = 30_000L;
    private static final SafePoolEntry SCAN =
            new SafePoolEntry(1L, "SELECT o.id FROM orders o WHERE o.status = 'P'");
    private static final SafePoolEntry JOIN = new SafePoolEntry(2L,
            "SELECT COUNT(DISTINCT u.a) FROM users u JOIN logs l ON u.id = l.uid GROUP BY u.b");
    private static final String QUERY = "SELECT o.id FROM orders o WHERE o.status = 'X'";

    private final SafePoolStore store = new SafePoolStore();
    private final SimilarityBackend wlknn = new WlKnnBackend();
    /**
     * 두 번째 모델 자리 — 오늘 판정 모델은 하나뿐이라 보관 키가 모델을 포함하는지는 실물로 잴 수
     * 없다. 다음 모델이 들어올 때 pool 이 서로를 덮지 않아야 한다는 계약을 여기서 잠근다.
     */
    private final SimilarityBackend other = new SimilarityBackend() {
        @Override
        public String version() {
            return "other-model-v1";
        }

        @Override
        public SimilarityIndex build(List<SafePoolEntry> entries, Dialect dialect) {
            return entries::size;
        }

        @Override
        public SimilarityResult judge(SimilarityIndex index, String physicalSql, int k) {
            return SimilarityResult.empty(version());
        }
    };

    private List<Long> neighborIds(SafePoolStore.Pool pool) {
        return wlknn.judge(pool.index(), QUERY, 10).neighbors().stream().map(Neighbor::sqlId).toList();
    }

    @Nested
    @DisplayName("교체")
    class Replace {

        @Test
        @DisplayName("전량 교체다 — 페이로드에 없는 항목은 다음 판정의 이웃이 아니다")
        void replaceIsFullNotIncremental() {
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN, JOIN), SafePoolStore.LIVE);

            SafePoolStore.Pool after = store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(JOIN), SafePoolStore.LIVE);

            assertThat(neighborIds(after))
                    .as("증분이면 지운 SQL 이 영영 기준점으로 남는다")
                    .containsExactly(JOIN.sqlId());
            assertThat(after.entries()).hasSize(1);
        }

        @Test
        @DisplayName("받은 수와 색인된 수가 갈린다 — 안 읽히는 항목은 조용히 빠진다")
        void receivedAndIndexedDiverge() {
            SafePoolStore.Pool pool = store.replace(wlknn, CONN, POSTGRES, CAP_MS,
                    List.of(SCAN, new SafePoolEntry(9L, "SELECT FROM WHERE )(")), SafePoolStore.LIVE);

            assertThat(pool.entries()).as("받은 것은 그대로 들고 있다").hasSize(2);
            assertThat(pool.indexed()).as("색인된 것은 읽힌 것뿐이다").isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("키는 (모델, 연결, scope) 셋이다")
    class Key {

        @Test
        @DisplayName("모델이 다르면 서로 안 덮는다 — 색인의 모양이 모델의 것이라서")
        void modelsDoNotOverwriteEachOther() {
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN, JOIN), SafePoolStore.LIVE);
            store.replace(other, CONN, POSTGRES, CAP_MS, List.of(JOIN), SafePoolStore.LIVE);

            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries()).hasSize(2);
            assertThat(store.get(other, CONN, SafePoolStore.LIVE).entries()).hasSize(1);
        }

        @Test
        @DisplayName("연결이 다르면 서로 안 덮는다")
        void connectionsDoNotOverwriteEachOther() {
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN, JOIN), SafePoolStore.LIVE);
            store.replace(wlknn, CONN + 1, POSTGRES, CAP_MS, List.of(JOIN), SafePoolStore.LIVE);

            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries()).hasSize(2);
            assertThat(store.get(wlknn, CONN + 1, SafePoolStore.LIVE).entries()).hasSize(1);
        }

        /** ⚠️ Bench 는 적재할 때마다 자기 pool 을 갈아엎는다 — 판정용 bank 에 닿으면 라이브가 갈린다. */
        @Test
        @DisplayName("scope 가 다르면 서로 안 덮는다 — 같은 모델·같은 연결이어도")
        void scopesDoNotOverwriteEachOther() {
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN, JOIN), SafePoolStore.LIVE);
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(JOIN), SafePoolStore.BENCH);

            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries()).hasSize(2);
            assertThat(store.get(wlknn, CONN, SafePoolStore.BENCH).entries()).hasSize(1);
        }

        @Test
        @DisplayName("담은 적 없는 키는 null 이다 — 빈 pool 과 구별된다")
        void absentKeyIsNull() {
            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE)).isNull();

            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(), SafePoolStore.LIVE);

            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE)).isNotNull();
        }
    }

    @Nested
    @DisplayName("워밍업")
    class Ensure {

        @Test
        @DisplayName("이미 있으면 권위를 안 읽는다")
        void doesNotReadAuthorityWhenAlreadyPresent() {
            AtomicInteger loads = new AtomicInteger();
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN), SafePoolStore.LIVE);

            store.ensure(wlknn, CONN, POSTGRES, CAP_MS, SafePoolStore.LIVE, () -> {
                loads.incrementAndGet();
                return List.of(JOIN);
            });

            assertThat(loads.get()).isZero();
        }

        /**
         * ⚠️ 재기동 직후에는 그 연결의 질의가 <b>한꺼번에</b> 들어온다. 여기서 loader 가 여러 번
         * 돌면 워밍업이 스스로 부하가 되고, 그 부하는 하필 판정이 필요한 순간에 걸린다.
         *
         * <p><b>경합을 지어낸다 — 운에 맡기지 않는다.</b> loader 는 <i>모든</i> 스레드가 호출 직전에
         * 도달했음을 확인한 뒤에야 값을 돌려준다({@code arrived}). 잠금이 성립하면 한 스레드만
         * loader 에 들어가고 나머지는 모니터에서 기다리므로 {@code loads == 1} 이고, 잠금이 깨져
         * 있으면 전부 loader 를 지나 {@code loads == threads} 가 된다. 어느 쪽이든 sleep 없이
         * 결정적이다.
         */
        @Test
        @DisplayName("동시에 들어와도 권위는 한 번만 읽는다")
        void concurrentEnsureLoadsOnce() throws Exception {
            int threads = 8;
            AtomicInteger loads = new AtomicInteger();
            CountDownLatch arrived = new CountDownLatch(threads);
            CountDownLatch done = new CountDownLatch(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                for (int i = 0; i < threads; i++) {
                    pool.submit(() -> {
                        try {
                            // ⛔ 반드시 ensure 진입 <b>전에</b> 내린다 — 잠금이 성립하면 나머지
                            // 스레드는 모니터에서 멈추므로, 안쪽에서 내리면 loader 가 영영 기다린다.
                            arrived.countDown();
                            store.ensure(wlknn, CONN, POSTGRES, CAP_MS, SafePoolStore.LIVE, () -> {
                                loads.incrementAndGet();
                                try {
                                    assertThat(arrived.await(30, TimeUnit.SECONDS)).isTrue();
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                                return List.of(SCAN, JOIN);
                            });
                        } finally {
                            done.countDown();
                        }
                    });
                }
                assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
            } finally {
                pool.shutdownNow();
            }

            assertThat(loads.get()).isEqualTo(1);
            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries()).hasSize(2);
        }

        /**
         * ⚠️ DB Source 의 DB 종류를 고치면 들고 있던 pool 은 옛 방언으로 읽힌 것이다. 그대로 쓰면 새 방언으로
         * 읽은 질의가 옛 색인과 맞대어져 같은 SQL 도 닮지 않거나, 옛 방언이 못 읽어 빠진 항목이 다음 재동기까지
         * 돌아오지 않는다.
         */
        @Test
        @DisplayName("들고 있는 pool 의 방언이 다르면 권위에서 다시 채운다")
        void dialectChangeReloadsFromAuthority() {
            Dialect mysql = Dialect.of("mysql");
            store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN), SafePoolStore.LIVE);

            SafePoolStore.Pool reloaded = store.ensure(wlknn, CONN, mysql, CAP_MS, SafePoolStore.LIVE,
                    () -> List.of(SCAN, JOIN));

            assertThat(reloaded.dialect()).isEqualTo(mysql);
            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries()).containsExactly(SCAN, JOIN);
        }

        /**
         * ⚠️ 커밋 후 재동기({@code replace})는 워밍업의 락을 안 잡는다. 워밍업이 이력을 읽는 사이
         * 재동기가 더 새 전량을 넣으면, 늦게 끝난 워밍업이 낡은 스냅샷으로 덮어 방금 등록한 SQL 이
         * 다음 재동기까지 판정에 안 쓰인다. 재동기는 성공했으니 어디에도 실패로 남지 않는다.
         *
         * <p>loader 안에서 교체를 부르면 "읽는 도중 교체가 먼저 끝났다"는 순서가 sleep 없이 선다.
         */
        @Test
        @DisplayName("읽는 사이 교체가 먼저 들어오면 워밍업의 낡은 스냅샷이 그것을 덮지 않는다")
        void replaceDuringLoadIsNotOverwritten() {
            SafePoolStore.Pool warmed = store.ensure(wlknn, CONN, POSTGRES, CAP_MS, SafePoolStore.LIVE, () -> {
                store.replace(wlknn, CONN, POSTGRES, CAP_MS, List.of(SCAN, JOIN), SafePoolStore.LIVE);
                return List.of(JOIN);
            });

            assertThat(store.get(wlknn, CONN, SafePoolStore.LIVE).entries())
                    .as("교체가 넣은 더 새 전량이 남는다")
                    .containsExactly(SCAN, JOIN);
            assertThat(warmed.entries()).as("워밍업도 보관된 것을 돌려준다").containsExactly(SCAN, JOIN);
        }
    }
}
