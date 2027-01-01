package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 이중화 직결 DB Source 에서 앞에 적은 서버가 살아 돌아오면 새 일은 그 서버로 가고, 뒤 서버에서 이미 돌던 일은
 * 거기서 끝난다. 옛 경로는 빌려 준 접속이 돌아온 뒤에야 닫히고, 접속 정보 수정은 기다리지 않고 닫는다. 옮길지는 묶인 서버로 가른다
 * — 앞 서버가 답은 하되 접속을 거절해 뒤 서버에 묶였어도, 묶인 서버가 죽은 것으로 보이면 새 일은 다음 서버로 간다.
 *
 * <p>후보의 생존 판단은 공유 {@link EndpointHealth} 의 TCP 점검과 겹치므로, 판단과 실제가 어긋나지 않게 후보를 진짜 local socket
 * 으로 열고 닫는다.
 *
 * Rule: ET-I8
 */
class ConnectionPoolFailbackTest {

    private static final class FakePool {
        final DbSourceEndpoints.Target target;
        final int port;
        final AtomicInteger borrowed = new AtomicInteger();
        volatile boolean closed;

        FakePool(DbSourceEndpoints.Target target) {
            this.target = target;
            this.port = target.port();
        }
    }

    private final ConnectionPoolCache<FakePool> cache = new ConnectionPoolCache<>("test",
            pool -> pool.closed = true, pool -> pool.borrowed.get(), () -> Duration.ofMinutes(1), pool -> pool.target);
    private final List<ServerSocket> sockets = new ArrayList<>();

    @AfterEach
    void closeSockets() throws IOException {
        for (ServerSocket socket : sockets) {
            socket.close();
        }
    }

    private static FakePool build(DbSource conn) {
        return new FakePool(DbSourceEndpoints.preferred(conn));
    }

    /** 실제 여는 쪽처럼 앞에서부터 열되, {@code rejecting} 서버는 답은 하고 인증에서 거절한다. */
    private static FakePool openRejecting(DbSource conn, int rejecting) {
        return DbSourceEndpoints.openFirst(conn, target -> {
            if (target.port() == rejecting) {
                throw new IllegalStateException("password authentication failed", new SQLException("bad password", "28P01"));
            }
            return new FakePool(target);
        }).value();
    }

    private ServerSocket listen(int port) throws IOException {
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        sockets.add(socket);
        return socket;
    }

    private static String probeKey(int port) {
        return EndpointHealth.TCP_SCHEME + InetAddress.getLoopbackAddress().getHostAddress() + ":" + port;
    }

    /** 앞 서버(primary)가 죽어 뒤 서버(standby)에 묶인 DB Source 와, 그 경로에서 한 질의가 돌고 있는 상태. */
    private final class BoundToStandby {
        final int primary;
        final DbSource conn;
        final FakePool onStandby;

        BoundToStandby(long id) throws IOException {
            ServerSocket primarySocket = listen(0);
            primary = primarySocket.getLocalPort();
            primarySocket.close();
            sockets.remove(primarySocket);
            int standby = listen(0).getLocalPort();
            String host = InetAddress.getLoopbackAddress().getHostAddress();
            conn = ConnectionFixtures.createConnection(id, DbType.POSTGRESQL);
            conn.setHost(host + ":" + primary + "," + host + ":" + standby);
            DbSourceEndpoints.preferredKey(conn);
            EndpointHealth.shared().reportFailure(probeKey(primary));

            onStandby = cache.get(conn, ConnectionPoolFailbackTest::build);
            assertThat(onStandby.port).isEqualTo(standby);
            onStandby.borrowed.incrementAndGet();
        }

        void primaryComesBack() throws IOException {
            listen(primary);
            EndpointHealth.shared().reportSuccess(probeKey(primary));
        }
    }

    private static void awaitClosed(FakePool pool) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!pool.closed && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(pool.closed).isTrue();
    }

    @Test
    @DisplayName("앞 서버가 돌아오면 새 일은 그쪽으로 가고, 뒤 서버에서 돌던 일이 끝난 뒤에야 옛 경로가 닫힌다")
    void failbackLetsRunningWorkFinishOnTheBoundServer() throws Exception {
        BoundToStandby bound = new BoundToStandby(9101L);

        bound.primaryComesBack();
        FakePool onPrimary = cache.get(bound.conn, ConnectionPoolFailbackTest::build);

        assertThat(onPrimary.port).isEqualTo(bound.primary);
        assertThat(cache.get(bound.conn, ConnectionPoolFailbackTest::build)).isSameAs(onPrimary);
        assertThat(bound.onStandby.closed).isFalse();

        bound.onStandby.borrowed.decrementAndGet();
        awaitClosed(bound.onStandby);
        assertThat(onPrimary.closed).isFalse();
    }

    @Test
    @DisplayName("대조 주기가 앞 서버의 복귀를 먼저 보아도 뒤 서버에서 돌던 일을 끊지 않는다")
    void sweepOnFailbackDoesNotAbortRunningWork() throws Exception {
        BoundToStandby bound = new BoundToStandby(9102L);
        DbSourceRepository repository = mock(DbSourceRepository.class);
        given(repository.findAllById(any())).willReturn(List.of(bound.conn));

        bound.primaryComesBack();
        new ConnectionPoolSweeper(List.of(() -> cache), repository).sweep();

        assertThat(bound.onStandby.closed).isFalse();
        assertThat(cache.fingerprints()).doesNotContainKey(9102L);

        bound.onStandby.borrowed.decrementAndGet();
        awaitClosed(bound.onStandby);
    }

    @Test
    @DisplayName("앞 서버가 접속을 거절해 뒤 서버에 묶였으면, 묶인 서버가 죽은 것으로 보일 때 다음 서버로 옮기고 돌아오면 되돌아간다")
    void boundServerBehindARejectingServerMovesWhenBelievedDead() throws Exception {
        int rejecting = listen(0).getLocalPort();
        ServerSocket boundSocket = listen(0);
        int bound = boundSocket.getLocalPort();
        int next = listen(0).getLocalPort();
        String host = InetAddress.getLoopbackAddress().getHostAddress();
        DbSource conn = ConnectionFixtures.createConnection(9104L, DbType.POSTGRESQL);
        conn.setHost(host + ":" + rejecting + "," + host + ":" + bound + "," + host + ":" + next);

        FakePool onBound = cache.get(conn, c -> openRejecting(c, rejecting));
        assertThat(onBound.port).isEqualTo(bound);
        assertThat(EndpointHealth.shared().isUp(probeKey(rejecting))).isTrue();

        boundSocket.close();
        sockets.remove(boundSocket);
        EndpointHealth.shared().reportFailure(probeKey(bound));
        FakePool onNext = cache.get(conn, c -> openRejecting(c, rejecting));

        assertThat(onNext.port).isEqualTo(next);
        awaitClosed(onBound);

        listen(bound);
        EndpointHealth.shared().reportSuccess(probeKey(bound));
        FakePool back = cache.get(conn, c -> openRejecting(c, rejecting));

        assertThat(back.port).isEqualTo(bound);
        assertThat(cache.get(conn, c -> openRejecting(c, rejecting))).isSameAs(back);
    }

    @Test
    @DisplayName("물러나는 중인 경로도 접속 정보 수정에는 기다리지 않고 닫힌다")
    void editClosesARetiringPoolAtOnce() throws Exception {
        BoundToStandby bound = new BoundToStandby(9103L);
        bound.primaryComesBack();
        FakePool onPrimary = cache.get(bound.conn, ConnectionPoolFailbackTest::build);

        cache.evict(9103L);

        assertThat(bound.onStandby.closed).isTrue();
        assertThat(onPrimary.closed).isTrue();
    }
}
