package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.service.queryguard.gate.similarity.wlknn.WlKnnBackend;
import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * safe SQL pool 유사도 판정 — pool 을 들고, 고른 모델({@link SimilarityBackend})로 점수를 낸다.
 * 라이브 게이트와 Bench 하니스가 같은 인스턴스를 쓴다.
 *
 * <p>⛔ <b>원격 서빙을 재개하지 말 것</b>: 판정은 파서 하나와 pool 하나로 끝나는 계산이라 프로세스를
 * 나눌 값어치가 없다. 나누면 재기동 직후 "pool 을 받은 적 없음" 창이 되살아나는데, 그
 * 동안 이웃 없는 답이 나가고 게이트는 그것을 PASS 로 읽어 조용히 열린다. 판정이 권위 옆에 있는
 * 지금은 첫 판정 전에 스스로 채운다({@link SafePoolSource}).
 *
 * <p>판정 모델은 하나다({@link WlKnnBackend}) — 그래서 pool 은 느린 행까지 그대로 실린다. 점수만
 * 내는 모델(pool 전체를 안전 SQL 로 읽는 종류)을 다시 들이려면 그 행이 "최근접 안전 대안" 이 되지
 * 않도록 공급 경로(교체·워밍업) 양쪽에 계급 필터를 함께 되살려야 한다.
 *
 * <p><b>bank 가 둘이다</b>: 라이브 판정용과 Bench 하니스용. Bench 적재가 판정용을 덮지 않는 이 격리가
 * "read-only 진단" 의 실체다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class SimilarityService {

    private final SimilarityBackend backend = new WlKnnBackend();
    private final SafePoolStore store = new SafePoolStore();
    /**
     * 권위를 읽는 쪽이 이쪽을 부르므로 생성 시점에 해소하면 순환이 된다. 판정할 때
     * 해소한다.
     */
    private final ObjectProvider<SafePoolSource> safePoolSource;

    public SimilarityService(ObjectProvider<SafePoolSource> safePoolSource) {
        this.safePoolSource = safePoolSource;
        log.info("[Query Guard similarity] 판정 (backend={})", backend.version());
    }

    /**
     * 유사도 내림차순 top-k. 권고 판정을 함께 싣는다 — 최종 BLOCK/PASS 는 게이트가 정한다.
     *
     * <p>그 연결의 pool 이 비면 이웃 없이 돌려주고, 게이트는 이를 <b>PASS</b> 로 읽는다(무판정 ≠
     * fail-closed). 판정 자체를 못 낸 것은 그 자리가 아니라 {@link SimilarityUnavailableException} 이다.
     *
     * @param k 게이트 임계 판정엔 top-1, tool 응답 대안엔 top-k
     */
    public SimilarityResult searchTopK(SimilarityQuery query, int k) {
        SafePoolSource source = safePoolSource.getObject();
        SafePoolStore.Pool pool = store.ensure(backend, query.dbConnectionId(),
                dialect(query.dbConnectionId(), query.dialect()), source.executeCapMs(query.dbConnectionId()),
                SafePoolStore.LIVE, () -> source.loadSafeEntries(query.dbConnectionId()));
        return judge(pool, query.physicalSql(), k);
    }

    /**
     * 한 연결의 safe pool 을 <b>통째 교체</b>한다 — 증분이 아니다. 없는 항목은 버려진다.
     *
     * <p>"index" 가 아니라 "pool" 인 이유: 받은 집합으로 무엇을 하는지는 모델의 것이다
     * ({@link SimilarityBackend#build} 가 돌려주는 색인은 불투명하다). 이름이 색인을 전제하면 계약이
     * 구현을 강요한다.
     *
     * <p><b>호출 빈도</b>: 야간 resync_pool 만이 아니라 <b>pool 을 바꾸는 커밋마다</b> 불린다(승격·강등·직접
     * 등록 — {@code QueryGuardSqlLifecycleService}). 운영자가 SQL 하나를 등록해도 그 연결의 전량이 다시
     * 넘어간다. 항목당 비용이 큰 모델에는 낭비이며, 그때는 증분 프로토콜과 정합성 재동기를 함께
     * 설계해야 한다(지금 quvi-data 에 델타 추적 상태가 없다).
     *
     * @param labelCapMs {@code safePool} 의 safe/timeout 을 파생한 임계(ms) — {@code safePool} 을 읽기 <b>전에</b> 읽은
     *                   값이어야 한다. 나중 값을 넘기면 옛 라벨이 새 임계의 것으로 남아 다시 채워지지 않는다
     * @param safePool 그 연결의 이력 <b>전량</b>(SAFE + timeout 실측이 있는 BLOCKED, 각 최신 실측 동반).
     *                 느린 행이 증거이므로 거르지 않는다 — 빼면 차단 근거가 통째로 사라진다
     */
    public void replaceSafePool(long dbConnectionId, String dialect, long labelCapMs, List<SafePoolEntry> safePool) {
        store.replace(backend, dbConnectionId, dialect(dbConnectionId, dialect), labelCapMs, safePool,
                SafePoolStore.LIVE);
    }

    /** 이 프로세스가 그 연결의 판정 pool 을 들고 있는가 — 아직 첫 판정 전이면 false. */
    public boolean hasLivePool(long dbConnectionId) {
        return store.get(backend, dbConnectionId, SafePoolStore.LIVE) != null;
    }

    // ── Bench 하니스 ────────────────────────────────────────────────────
    //
    // ⛔ Bench bank 는 <b>채우지 않는다</b>. 운영자가 조립해 올린 일회용이라, 비었다고 권위에서
    // 채우면 Bench 가 라이브 pool 을 재면서 화면에는 테스트 집합을 잰 것처럼 보인다.

    /** 화면에 보이는 대상 이름 — 지금 재고 있는 판정 모델({@code model_version}). */
    public String target() {
        return backend.version();
    }

    /**
     * Bench bank 를 통째로 교체한다.
     *
     * @return 실제로 색인된 건수 — 읽히지 않아 bank 에서 탈락한 항목을 이 수로만 알 수 있다
     */
    public int replaceBenchPool(long dbConnectionId, String dialect, List<SafePoolEntry> pool) {
        return store.replace(backend, dbConnectionId, dialect(dbConnectionId, dialect), null, pool,
                SafePoolStore.BENCH).indexed();
    }

    public SimilarityResult probe(long dbConnectionId, String physicalSql, int k) {
        return judge(store.get(backend, dbConnectionId, SafePoolStore.BENCH), physicalSql, k);
    }

    public BankStatus benchStatus(long dbConnectionId) {
        SafePoolStore.Pool pool = store.get(backend, dbConnectionId, SafePoolStore.BENCH);
        return new BankStatus(pool != null, pool == null ? 0 : pool.entries().size(),
                pool == null ? 0 : pool.indexed(), backend.version());
    }

    /**
     * @param received 0 건이라고 들은 것과 아무것도 못 들은 것을 가른다 — bank 는 프로세스 메모리에만
     *                 있어 재기동이 조용히 비운다. {@code entries=0} 과 섞으면 "빈 집합을 올렸다" 와
     *                 "올린 적이 없다" 가 화면에서 같은 문구가 된다
     */
    public record BankStatus(boolean received, int entries, int indexed, String modelVersion) {
    }

    // ── 공통 ──────────────────────────────────────────────────────────

    /**
     * 그 DB Source 의 방언 토큰 → 파서 방언. 방언을 모르면 판정 입력을 만들 수 없으니 던진다 — 고정
     * 방언으로 대신 읽으면 백틱·대괄호 인용을 못 읽어 그 DB Source 의 질의가 전부 막히거나 조용히 틀린다.
     */
    private static Dialect dialect(long dbConnectionId, String token) {
        if (token == null) {
            throw new IllegalArgumentException("DB Source 의 방언을 모른다 (conn=" + dbConnectionId + ")");
        }
        return Dialect.of(token);
    }

    private SimilarityResult judge(SafePoolStore.Pool pool, String physicalSql, int k) {
        if (pool == null) {
            return SimilarityResult.empty(backend.version());
        }
        // k<=0 을 빈 배열로 답하면 호출자 버그가 "판정 근거 없음 → PASS" 가 된다. 이웃이 없다는
        // 것은 언제나 pool 에 대한 사실이어야 하고 인자에 대한 사실이어선 안 된다.
        int topK = Math.max(1, k);
        try {
            return backend.judge(pool.index(), physicalSql, topK);
        } catch (SqlNotFingerprintableException e) {
            // 읽히지 않는 질의는 판정 입력이 없다는 뜻이다. 빈 결과(→ PASS)가 아니라 실패로
            // 올려 게이트가 fail-closed 로 귀결하게 한다.
            throw new SimilarityUnavailableException("판정 입력을 만들지 못했다: " + e.getMessage(), e);
        }
    }
}
