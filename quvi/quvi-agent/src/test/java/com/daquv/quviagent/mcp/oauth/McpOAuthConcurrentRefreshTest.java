package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * incident — two Conversation Triggers that read the same MCP server in the same moment sent the same refresh token at once; the
 * authorization server took the second for a stolen one and revoked the whole grant, so about once an hour every trigger of that
 * person stopped until they connected again (2026-12-25). However many calls meet an expiry together, the refresh token goes out
 * once and all of them get a token the server still takes.
 *
 * Rule: PID-I5
 */
class McpOAuthConcurrentRefreshTest {

    private static final URI SERVER = URI.create(McpOAuthFixture.SERVER);
    private static final int CALLS = 3;

    private final ReuseRevokes as = new ReuseRevokes();
    private McpOAuthFixture f;

    @BeforeEach
    void granted() {
        f = new McpOAuthFixture();
        f.tokenAnswer = as::answer;
        f.consent("ada");
        f.tokenForms.clear();
    }

    @Test
    void callsThatMeetAnExpiryTogetherShareOneRefreshAndTheGrantLives() throws Exception {
        f.expireIn("ada", 0);

        List<String> got = atOnce(() -> f.service.token("ada", SERVER));

        assertThat(f.tokenForms).as("refresh token 은 한 번만 나간다").hasSize(1);
        assertThat(got).allSatisfy(token -> assertThat(as.takes(token)).as("받은 token 이 서버에서 산다").isTrue());
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isPresent();

        f.expireIn("ada", 0);
        assertThat(as.takes(f.service.token("ada", SERVER))).as("다음 만료에도 사람 없이 이어진다").isTrue();
    }

    @Test
    void callsWhoseTokenWasRejectedTogetherShareOneRefresh() throws Exception {
        String sent = f.service.token("ada", SERVER);

        List<String> got = atOnce(() -> f.service.rejected("ada", SERVER, sent));

        assertThat(f.tokenForms).hasSize(1);
        assertThat(got).doesNotContain(sent).allSatisfy(token -> assertThat(as.takes(token)).isTrue());
    }

    @Test
    void instancesThatMeetAnExpiryTogetherShareOneRefresh() throws Exception {
        SharedLease lease = new SharedLease();
        List<Callable<String>> calls = new ArrayList<>();
        for (int i = 0; i < CALLS; i++) {
            McpOAuthService instance = f.instance(new RefreshTurns(lease, 5_000));
            calls.add(() -> instance.token("ada", SERVER));
        }
        f.expireIn("ada", 0);

        List<String> got = atOnce(calls);

        assertThat(f.tokenForms).hasSize(1);
        assertThat(got).allSatisfy(token -> assertThat(as.takes(token)).isTrue());
        assertThat(lease.held).as("차례를 놓는다").isEmpty();
    }

    @Test
    void aCallWhoseTurnNeverComesFailsWithoutSendingAndTheGrantStays() {
        RefreshTurns.Lease heldElsewhere = new RefreshTurns.Lease() {
            @Override
            public boolean tryAcquire(String key, long seconds) {
                return false;
            }

            @Override
            public void release(String key) {
                throw new AssertionError("쥐지 않은 lease 를 놓았다");
            }
        };
        // 기다림의 상한은 요청의 상한 + 10초다.
        McpOAuthService instance = f.instance(new RefreshTurns(heldElsewhere, -9_800));
        f.expireIn("ada", 0);

        assertThatThrownBy(() -> instance.token("ada", SERVER)).isInstanceOf(McpClientException.class)
                .isNotInstanceOf(McpConsentRequired.class);

        assertThat(f.tokenForms).isEmpty();
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isPresent();
    }

    @Test
    void afterAFailedRefreshTheNextCallGetsItsTurn() {
        SharedLease lease = new SharedLease();
        McpOAuthService instance = f.instance(new RefreshTurns(lease, 5_000));
        f.expireIn("ada", 0);
        f.tokenAnswer = McpOAuthFixture.failing(503, null);
        assertThatThrownBy(() -> instance.token("ada", SERVER)).isInstanceOf(McpClientException.class);
        assertThat(lease.held).isEmpty();

        f.tokenAnswer = as::answer;
        assertThat(as.takes(instance.token("ada", SERVER))).isTrue();
    }

    static List<String> atOnce(Callable<String> call) throws Exception {
        return atOnce(Collections.nCopies(CALLS, call));
    }

    static List<String> atOnce(List<Callable<String>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CyclicBarrier start = new CyclicBarrier(calls.size());
            List<Future<String>> running = new ArrayList<>();
            for (Callable<String> call : calls) {
                running.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<String> got = new ArrayList<>();
            for (Future<String> one : running) {
                got.add(one.get(20, TimeUnit.SECONDS));
            }
            return got;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 프로세스 여럿이 함께 보는 lease — 쥔 쪽이 놓을 때까지 누구도 가져가지 못한다. */
    static final class SharedLease implements RefreshTurns.Lease {
        final Set<String> held = ConcurrentHashMap.newKeySet();

        @Override
        public boolean tryAcquire(String key, long seconds) {
            return held.add(key);
        }

        @Override
        public void release(String key) {
            held.remove(key);
        }
    }

    /**
     * refresh token 을 한 번만 받는 인가 서버 — 이미 쓴 것이 다시 오면 그 grant 의 token 을 모두 거둔다(OAuth 2.1 이 권하는 탈취
     * 방어). 첫 refresh 의 답은 둘째가 오거나 잠깐 지날 때까지 붙든다 — 겹치는 호출이 있으면 반드시 겹치게.
     */
    static final class ReuseRevokes {
        private final Set<String> used = new HashSet<>();
        private final Set<String> live = new HashSet<>();
        private final CountDownLatch overlap = new CountDownLatch(2);
        private boolean revoked;
        private int issued;

        String answer(Map<String, String> form) {
            if (!"refresh_token".equals(form.get("grant_type"))) {
                return issue();
            }
            overlap.countDown();
            try {
                overlap.await(300, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                if (!used.add(form.get("refresh_token"))) {
                    revoked = true;
                    live.clear();
                }
                if (revoked) {
                    return McpOAuthFixture.failing(400, "{\"error\":\"invalid_grant\"}").apply(form);
                }
                return issue();
            }
        }

        private synchronized String issue() {
            issued++;
            live.add("access-" + issued);
            return McpOAuthFixture.tokens("access-" + issued, "refresh-" + issued);
        }

        synchronized boolean takes(String access) {
            return live.contains(access);
        }
    }
}
