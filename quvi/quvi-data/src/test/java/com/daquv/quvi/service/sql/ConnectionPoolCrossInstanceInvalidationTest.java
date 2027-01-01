package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 접속 정보 변경·비활성화는 그 요청을 받지 않은 instance 에서도 옛 접속 정보로 붙는 경로를
 * 남기지 않는다. 바뀐 값을 실은 다음 질의는 옛 경로를 버리고 새 값으로 붙으며, 질의가 오지 않는 경로는 저장된 값과의
 * 대조로 닫힌다.
 *
 * <p>여기서 "다른 instance" 는 evict 를 부르지 않은 cache 다 — 수정·비활성화를 받은 instance 만 evict 를 부른다.
 *
 * Rule: DB-I8
 */
class ConnectionPoolCrossInstanceInvalidationTest {

    /** 닫혔는지 보이는 가짜 경로. 만든 접속 정보의 host 를 기억한다. */
    private static final class FakePool {
        final String host;
        boolean closed;

        FakePool(String host) {
            this.host = host;
        }
    }

    private final AtomicInteger built = new AtomicInteger();
    private final ConnectionPoolCache<FakePool> cache = new ConnectionPoolCache<>("test", pool -> pool.closed = true);

    private FakePool build(DbSource conn) {
        built.incrementAndGet();
        return new FakePool(conn.getHost());
    }

    private static DbSource stored() {
        return ConnectionFixtures.createPostgresConnection();
    }

    @Test
    @DisplayName("다른 instance 가 바꾼 접속 정보로 질의가 오면 옛 경로를 닫고 새 값으로 붙는다")
    void nextQueryWithChangedCoordinatesReplacesThePool() {
        FakePool old = cache.get(stored(), this::build);

        DbSource moved = stored();
        moved.setHost("new-host");
        FakePool replaced = cache.get(moved, this::build);

        assertThat(replaced.host).isEqualTo("new-host");
        assertThat(old.closed).isTrue();
        assertThat(replaced.closed).isFalse();
    }

    @Test
    @DisplayName("비밀번호만 바뀌어도 옛 경로를 쓰지 않는다")
    void passwordChangeAloneReplacesThePool() {
        FakePool old = cache.get(stored(), this::build);

        DbSource rotated = stored();
        rotated.setDbUserPw("rotated");

        assertThat(cache.get(rotated, this::build)).isNotSameAs(old);
        assertThat(old.closed).isTrue();
    }

    @Test
    @DisplayName("접속 정보가 그대로면 경로를 다시 만들지 않는다")
    void unchangedCoordinatesReuseThePool() {
        FakePool first = cache.get(stored(), this::build);

        assertThat(cache.get(stored(), this::build)).isSameAs(first);
        assertThat(built.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("질의가 오지 않아도 비활성화·변경된 DB Source 의 경로는 대조 주기에 닫히고, 그대로인 것은 남는다")
    void sweepClosesIdlePoolsOfDeactivatedOrChangedSources() {
        DbSource deactivatedLater = ConnectionFixtures.createConnection(1L, DbType.POSTGRESQL);
        DbSource changedLater = ConnectionFixtures.createConnection(2L, DbType.POSTGRESQL);
        DbSource untouched = ConnectionFixtures.createConnection(3L, DbType.POSTGRESQL);
        FakePool deactivatedPool = cache.get(deactivatedLater, this::build);
        FakePool changedPool = cache.get(changedLater, this::build);
        FakePool untouchedPool = cache.get(untouched, this::build);

        DbSource deactivatedNow = ConnectionFixtures.createConnection(1L, DbType.POSTGRESQL);
        deactivatedNow.setStatus(DbSource.STATUS_DEACTIVE);
        DbSource changedNow = ConnectionFixtures.createConnection(2L, DbType.POSTGRESQL);
        changedNow.setSchemaName("other_schema");
        DbSourceRepository repository = mock(DbSourceRepository.class);
        given(repository.findAllById(any())).willReturn(List.of(deactivatedNow, changedNow, untouched));

        new ConnectionPoolSweeper(List.of(() -> cache), repository).sweep();

        assertThat(deactivatedPool.closed).isTrue();
        assertThat(changedPool.closed).isTrue();
        assertThat(untouchedPool.closed).isFalse();
        assertThat(cache.fingerprints()).containsOnlyKeys(3L);
    }

    @Test
    @DisplayName("대조하는 사이 새 값으로 다시 만든 경로는 옛 지문과의 비교로 닫지 않는다")
    void sweepDoesNotCloseAPoolRebuiltAfterTheSnapshot() {
        FakePool old = cache.get(stored(), this::build);
        String snapshot = cache.fingerprints().get(stored().getId());

        DbSource moved = stored();
        moved.setHost("new-host");
        FakePool rebuilt = cache.get(moved, this::build);
        cache.evictIfStale(stored().getId(), snapshot, moved);

        assertThat(old.closed).isTrue();
        assertThat(rebuilt.closed).isFalse();
        assertThat(cache.get(moved, this::build)).isSameAs(rebuilt);
    }
}
