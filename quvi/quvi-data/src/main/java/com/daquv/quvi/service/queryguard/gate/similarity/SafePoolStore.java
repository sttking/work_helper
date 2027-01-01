package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 연결별 판정 pool — {@code replaceSafePool} 이 채우고 판정이 읽는다.
 *
 * <p><b>권위는 Query Guard SQL 이력에 있다.</b> 여기 있는 것은 그 파생 캐시라 프로세스 메모리에만 산다
 * (디스크도, 객체 저장소도 없다). 바뀔 때마다 전량이 다시 밀려오므로 재동기 통로는 이미 있다.
 *
 * <p><b>pool 은 모델별로, 그리고 scope 별로 갈라 든다</b> — 키가 {@code (모델 version, 연결, scope)} 다.
 * <ul>
 *   <li>모델 version — 색인의 모양이 모델의 것이라, 연결로만 키를 잡으면 두 모델이 같은 연결의
 *       pool 을 서로 덮어쓴다.</li>
 *   <li>scope — {@code live} 는 판정하는 pool, {@code bench} 는 Bench 의 일회용 pool 이다. Bench 는
 *       적재할 때마다 자기 pool 을 갈아엎으므로 <b>판정용 bank 를 절대 건드리면 안 된다</b>.
 *       같은 모델·같은 연결이어도 그렇다.</li>
 * </ul>
 */
@Slf4j
public class SafePoolStore {

    /** 판정하는 pool. */
    public static final String LIVE = "live";

    /** Bench 의 일회용 pool. 판정용 bank 와 절대 섞이지 않는다. */
    public static final String BENCH = "bench";

    private record Key(String namespace, long dbConnectionId, String scope) {
    }

    /**
     * 한 연결의 상태.
     *
     * @param entries 마지막으로 받은 원본 — 색인은 모델의 것이라 되읽을 수 없고, 모델을 바꾸거나
     *                다시 세울 때 권위에 되묻지 않으려면 이것이 있어야 한다
     * @param dialect 색인을 읽은 방언 — 그 DB Source 의 방언
     * @param labelCapMs {@code entries} 의 safe/timeout 을 파생한 임계(ms). 권위에서 다시 채우지 않는 Bench pool 은 null
     * @param index   그 모델의 색인
     */
    public record Pool(List<SafePoolEntry> entries, Dialect dialect, Long labelCapMs, SimilarityIndex index) {

        public int indexed() {
            return index.size();
        }

        private boolean readWith(Dialect dialect, long labelCapMs) {
            return dialect.equals(this.dialect) && Long.valueOf(labelCapMs).equals(this.labelCapMs);
        }
    }

    private final Map<Key, Pool> pools = new ConcurrentHashMap<>();
    private final Map<Key, Object> loadLocks = new ConcurrentHashMap<>();

    /** 전량 교체 + 색인 재구축. 페이로드에 없는 것은 사라진다. */
    public Pool replace(SimilarityBackend backend, long dbConnectionId, Dialect dialect, Long labelCapMs,
                        List<SafePoolEntry> entries, String scope) {
        Pool pool = new Pool(List.copyOf(entries), dialect, labelCapMs, backend.build(entries, dialect));
        pools.put(new Key(backend.version(), dbConnectionId, scope), pool);
        log.info("[Query Guard similarity] pool 교체 (conn={}, backend={}, scope={}): {} 건 받아 {} 건 색인",
                dbConnectionId, backend.version(), scope, entries.size(), pool.indexed());
        return pool;
    }

    public Pool get(SimilarityBackend backend, long dbConnectionId, String scope) {
        return pools.get(new Key(backend.version(), dbConnectionId, scope));
    }

    /**
     * 없으면 {@code loader} 로 채워서 돌려준다 — <b>재기동 워밍업</b>.
     *
     * <p>⛔ <b>{@code bench} 에는 쓰지 말 것.</b> Bench pool 은 운영자가 조립해 올린 일회용이라,
     * 비었다고 권위에서 채우면 Bench 가 라이브 pool 을 재고 있으면서 화면에는 테스트 집합을 잰
     * 것처럼 보인다.
     *
     * <p>같은 연결에 대해 동시에 들어와도 한 번만 읽는다 — 재기동 직후에는 그 연결의 질의가
     * 한꺼번에 몰리고, 그때마다 이력 전량을 읽으면 워밍업이 스스로 부하가 된다.
     *
     * <p>들고 있는 pool 이 다른 방언으로 읽혔으면(DB Source 의 DB 종류를 고쳤다) 없는 것으로 보고 다시
     * 채운다 — 옛 방언의 색인에 새 방언으로 읽은 질의를 대면 같은 SQL 도 닮지 않는다. 다른 임계로 라벨을 파생한 pool 도 같다 — 임계는
     * 저장된 설정만 바뀌고 세대를 올리지 않으므로, 여기서 대조하지 않으면 판정이 옛 라벨을 계속 쓴다.
     *
     * @param labelCapMs 그 DB Source 의 지금 임계(ms). {@code loader} 가 읽기 <b>전에</b> 읽은 값이어야 한다 — 읽는
     *                   사이에 바뀌면 다음 판정이 다시 채운다
     */
    public Pool ensure(SimilarityBackend backend, long dbConnectionId, Dialect dialect, long labelCapMs, String scope,
                       Supplier<List<SafePoolEntry>> loader) {
        Key key = new Key(backend.version(), dbConnectionId, scope);
        Pool pool = pools.get(key);
        if (pool != null && pool.readWith(dialect, labelCapMs)) {
            return pool;
        }
        synchronized (loadLocks.computeIfAbsent(key, unused -> new Object())) {
            pool = pools.get(key);
            if (pool != null && pool.readWith(dialect, labelCapMs)) {
                return pool;
            }
            log.info("[Query Guard similarity] pool 이 없거나 다른 방언·임계로 읽혀 있어 권위에서 채운다 (conn={}, backend={}, scope={})",
                    dbConnectionId, backend.version(), scope);
            List<SafePoolEntry> entries = loader.get();
            Pool loaded = new Pool(List.copyOf(entries), dialect, labelCapMs, backend.build(entries, dialect));
            // ⛔ put 이 아니다 — replace 는 이 락을 안 잡으므로, 읽는 사이 커밋 후 재동기가 더 새 전량을
            // 넣었으면 늦게 끝난 이 스냅샷이 그것을 덮는다. 재동기는 성공으로 끝났으니 다음 재동기까지 안 고쳐진다.
            boolean installed = pool == null
                    ? pools.putIfAbsent(key, loaded) == null
                    : pools.replace(key, pool, loaded);
            if (!installed) {
                log.info("[Query Guard similarity] 워밍업 중 교체가 먼저 들어와 읽은 것을 버린다 (conn={}, backend={}, scope={})",
                        dbConnectionId, backend.version(), scope);
                return pools.get(key);
            }
            log.info("[Query Guard similarity] pool 채움 (conn={}, backend={}, scope={}): {} 건 받아 {} 건 색인",
                    dbConnectionId, backend.version(), scope, entries.size(), loaded.indexed());
            return loaded;
        }
    }

    /** 테스트 전용. */
    public void clear() {
        pools.clear();
    }
}
