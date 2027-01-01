package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 같은 refresh token 이 instance 여럿에 같은 순간 와도 새 token 은 하나만 나가고, 나머지는 이미 쓰인
 * refresh 로 보여 권한이 거둬진다. 둘 다 새 token 을 받으면 탈취가 드러나지 않고 훔친 쪽이 이어 쓴다. 같은 authorization code
 * 도 instance 여럿에 같은 순간 와서 한 번만 소진된다. 권한 table 이 생기기 전에 text_store 본문에만 적힌 권한도 같고, 업그레이드
 * 뒤에도 끊기지 않고 이어 돈다.
 *
 * <p>instance 마다 따로 만든 store(cache 가 서로 다르다)가 DB 하나를 함께 쓴다. 테스트-관리 트랜잭션을 끈다 — 겹침은 커밋된
 * 저장본과 실제 행 lock 이 있어야 재현된다.
 *
 * Rule: MSF-IA6, DEP-D17
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class McpOAuthRefreshAcrossInstancesTest extends BaseIntegrationTest {

    private static final int INSTANCES = 6;

    @Autowired private AutowireCapableBeanFactory beanFactory;
    @Autowired private McpOAuthGrantStore grants;
    @Autowired private TextStoreService textStore;
    @Autowired private McpOAuthGrantRepository rows;
    @Autowired private OAuthCodeUseRepository codeUses;

    private final String userId = "refresh-race-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void clear() {
        grants.revokeAllFor(userId);
    }

    @Test
    void theSameRefreshPresentedAtOnceToSeveralInstancesRotatesOnceAndRevokesTheGrant() throws Exception {
        McpOAuthGrantStore.Grant grant = grants.create(userId, "client-1", "Claude", "https://quvi.example/mcp", "{}", 1L);

        assertRotatesOnceAndRevokes(grant);
    }

    @Test
    void aGrantWrittenBeforeItsTableRotatesOnceWhenItsRefreshArrivesAtOnce() throws Exception {
        assertRotatesOnceAndRevokes(writtenBeforeTheTable());
    }

    @Test
    void aGrantWrittenBeforeItsTableKeepsRotatingAfterTheUpgrade() throws Exception {
        McpOAuthGrantStore.Grant old = writtenBeforeTheTable();

        assertThat(grants.findCached(userId, old.grantId())).as("업그레이드 뒤에도 access 가 선다").isPresent();
        McpOAuthGrantStore.Grant rotated = grants.rotate(userId, old.grantId(), old.refreshJti()).orElseThrow();
        McpOAuthGrantStore.Grant again = grants.rotate(userId, old.grantId(), rotated.refreshJti()).orElseThrow();
        assertThat(again.refreshJti()).isNotIn(old.refreshJti(), rotated.refreshJti());

        assertThat(grants.rotate(userId, old.grantId(), old.refreshJti())).as("옛 refresh 가 다시 왔다").isEmpty();
        assertThat(grants.listFor(userId)).isEmpty();
        assertThat(grants.rotate(userId, old.grantId(), again.refreshJti())).as("거둔 권한은 되살아나지 않는다").isEmpty();
    }

    // Purpose: incident — 2026-12-31 main 의 이미지 빌드에서 위 시험이 새 token 둘을 봤다. 넷이 이렇게 겹친 것이다: 하나가 돌리고,
    // 하나가 옛 refresh 로 권한을 거두고, 본문을 거두기 전에 읽은 하나가 빈 행 자리에 옛 refresh 로 행을 다시 세우고, 거두기 전에
    // 들어와 있던 또 하나가 그 행을 지금 것으로 보고 돌렸다. 그 하나가 멈춰 있던 자리마다 겹침을 순서대로 세운다.
    @Test
    void aRowSetUpAgainFromAnOldBodyAfterTheGrantWasRevokedLetsNobodyRotate() throws Exception {
        assertNobodyRotatesTheRowSetUpAgain((when, method) -> when == When.AFTER
                && (method.equals("read") || method.equals("findRefreshJti")));
    }

    @Test
    void aRowSetUpAgainIsNotRotatedByOneThatHadReadTheGrantBefore() throws Exception {
        assertNobodyRotatesTheRowSetUpAgain((when, method) -> when == When.BEFORE && method.equals("rotate"));
    }

    @Test
    void aRowSetUpAgainIsNotTakenByOneThatLosesTheInsertToIt() throws Exception {
        assertNobodyRotatesTheRowSetUpAgain((when, method) -> when == When.BEFORE && method.equals("insertIf"));
    }

    private void assertNobodyRotatesTheRowSetUpAgain(BiPredicate<When, String> fourthStopsAt) throws Exception {
        McpOAuthGrantStore.Grant old = writtenBeforeTheTable();
        Stop beforeSettingUp = new Stop();
        Stop beforeLookingAgain = new Stop();
        Stop fourthStop = new Stop();
        AtomicBoolean settingUpBegan = new AtomicBoolean();
        Hook setUpSlowly = (when, method) -> {
            if (when != When.BEFORE) return;
            if (method.equals("insertIf")) {
                beforeSettingUp.here();
                settingUpBegan.set(true);
            } else if (method.equals("read") && settingUpBegan.get()) {
                beforeLookingAgain.here();
            }
        };
        AtomicBoolean stopped = new AtomicBoolean();
        Hook once = (when, method) -> {
            if (fourthStopsAt.test(when, method) && stopped.compareAndSet(false, true)) {
                fourthStop.here();
            }
        };
        McpOAuthGrantStore settingUp = storeThat(setUpSlowly);
        McpOAuthGrantStore cameEarly = storeThat(once);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Optional<McpOAuthGrantStore.Grant>> third = pool.submit(
                    () -> settingUp.rotate(userId, old.grantId(), old.refreshJti()));
            beforeSettingUp.reached();
            Future<Optional<McpOAuthGrantStore.Grant>> fourth = pool.submit(
                    () -> cameEarly.rotate(userId, old.grantId(), old.refreshJti()));
            fourthStop.reached();

            assertThat(another().rotate(userId, old.grantId(), old.refreshJti())).as("처음 온 쪽이 돌린다").isPresent();
            assertThat(another().rotate(userId, old.grantId(), old.refreshJti())).as("옛 refresh — 권한을 거둔다").isEmpty();

            beforeSettingUp.goOn();
            beforeLookingAgain.reached();
            assertThat(another().rotate(userId, old.grantId(), old.refreshJti())).as("다시 선 행을 지금 온 쪽이 본다").isEmpty();
            fourthStop.goOn();
            // 행을 세우는 쪽의 트랜잭션이 끝나기를 기다리는 자리면 여기서 끝나지 않는다 — 잠깐 보고 보낸다.
            try {
                fourth.get(300, TimeUnit.MILLISECONDS);
            } catch (TimeoutException waitsForTheRow) {
                // 아래에서 끝까지 기다린다
            }
            beforeLookingAgain.goOn();
            assertThat(fourth.get(30, TimeUnit.SECONDS)).as("거두기 전에 들어와 있던 쪽").isEmpty();
            assertThat(third.get(30, TimeUnit.SECONDS)).as("행을 다시 세운 쪽").isEmpty();
        } finally {
            beforeSettingUp.goOn();
            beforeLookingAgain.goOn();
            fourthStop.goOn();
            pool.shutdownNow();
        }
        assertThat(grants.listFor(userId)).isEmpty();
        assertThat(rows.findRefreshJti(old.grantId(), userId)).as("다시 선 행은 남지 않는다").isEmpty();
    }

    private McpOAuthGrantStore storeThat(Hook hook) {
        return new McpOAuthGrantStore(textStoreThat(hook), rowsThat(hook), codeUses, Clock.systemUTC());
    }

    private McpOAuthGrantStore another() {
        return beanFactory.createBean(McpOAuthGrantStore.class);
    }

    private enum When { BEFORE, AFTER }

    private interface Hook {
        void at(When when, String method);
    }

    /** 한 instance 를 그 자리에 세워 두었다가 보낸다. */
    private static final class Stop {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch goOn = new CountDownLatch(1);

        void here() {
            reached.countDown();
            try {
                if (!goOn.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("세워 둔 채 잊었다");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }

        void reached() throws InterruptedException {
            assertThat(reached.await(30, TimeUnit.SECONDS)).as("그 자리에 닿는다").isTrue();
        }

        void goOn() {
            goOn.countDown();
        }
    }

    private McpOAuthGrantRepository rowsThat(Hook hook) {
        return (McpOAuthGrantRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {McpOAuthGrantRepository.class}, (proxy, method, args) -> called(rows, method, args, hook));
    }

    private TextStoreService textStoreThat(Hook hook) {
        return Mockito.mock(TextStoreService.class,
                call -> called(textStore, call.getMethod(), call.getArguments(), hook));
    }

    private static Object called(Object real, Method method, Object[] args, Hook hook) throws Throwable {
        hook.at(When.BEFORE, method.getName());
        Object result;
        try {
            result = method.invoke(real, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        hook.at(When.AFTER, method.getName());
        return result;
    }

    // 옛 배포가 적은 모양 — 행 없이 본문 JSON 이 지금 refresh id 를 품는다.
    private McpOAuthGrantStore.Grant writtenBeforeTheTable() throws Exception {
        McpOAuthGrantStore.Grant old = new McpOAuthGrantStore.Grant(UUID.randomUUID().toString(), userId, "client-1",
                "Claude", "https://quvi.example/mcp", "{}", 1L, UUID.randomUUID().toString());
        textStore.write(TextStoreEntityType.MCP_OAUTH_GRANT, userId + ":" + old.grantId(), "grant",
                JsonMappers.DEFAULT.writeValueAsString(old));
        return old;
    }

    private void assertRotatesOnceAndRevokes(McpOAuthGrantStore.Grant grant) throws Exception {
        CyclicBarrier together = new CyclicBarrier(INSTANCES);
        ExecutorService pool = Executors.newFixedThreadPool(INSTANCES);
        List<Optional<McpOAuthGrantStore.Grant>> rotated = new ArrayList<>();
        try {
            List<Future<Optional<McpOAuthGrantStore.Grant>>> calls = new ArrayList<>();
            for (int i = 0; i < INSTANCES; i++) {
                McpOAuthGrantStore instance = beanFactory.createBean(McpOAuthGrantStore.class);
                calls.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    return instance.rotate(userId, grant.grantId(), grant.refreshJti());
                }));
            }
            for (Future<Optional<McpOAuthGrantStore.Grant>> call : calls) {
                rotated.add(call.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(rotated.stream().filter(Optional::isPresent).count()).isEqualTo(1);
        assertThat(grants.listFor(userId)).isEmpty();
    }

    @Test
    void theSameCodePresentedAtOnceToSeveralInstancesIsUsedOnce() throws Exception {
        String jti = "code-race-" + UUID.randomUUID();
        long now = System.currentTimeMillis() / 1000;

        CyclicBarrier together = new CyclicBarrier(INSTANCES);
        ExecutorService pool = Executors.newFixedThreadPool(INSTANCES);
        List<Boolean> claimed = new ArrayList<>();
        try {
            List<Future<Boolean>> calls = new ArrayList<>();
            for (int i = 0; i < INSTANCES; i++) {
                McpOAuthGrantStore instance = beanFactory.createBean(McpOAuthGrantStore.class);
                calls.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    return instance.claimCode(jti, now + 60, now);
                }));
            }
            for (Future<Boolean> call : calls) {
                claimed.add(call.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(claimed).containsOnlyOnce(true);
        assertThat(grants.claimCode(jti, now + 60, now)).isFalse();
        grants.releaseCode(jti, new IllegalStateException("grant not saved"));
        assertThat(grants.claimCode(jti, now + 60, now)).as("a released code can be exchanged again").isTrue();
        grants.releaseCode(jti, new IllegalStateException("cleanup"));
    }
}
