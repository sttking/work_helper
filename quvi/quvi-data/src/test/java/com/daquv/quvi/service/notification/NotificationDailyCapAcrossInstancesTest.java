package com.daquv.quvi.service.notification;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.NotificationDailySentRepository;
import com.daquv.quvi.repository.NotificationHeldCountRepository;
import com.daquv.quvi.repository.NotificationSentMarkRepository;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 하루 상한 N 인 받는 곳에 두 instance 가 같은 DB 로 동시에 몰려도 자리를 잡는 것은 정확히 N 건이고, 상한은
 * 받는 곳마다 따로 센다.
 *
 * <p>두 instance 는 같은 DB 를 쓰는 장부 둘로 세운다 — 서로 JVM 안의 것을 나누지 않으므로, 줄을 세우는 것은 DB 의 잠금 행과
 * 그날의 행에 거는 조건 붙은 UPDATE 뿐이다. 장부 읽기를 일부러 늦춰 그 둘이 없으면 둘이 함께 첫 행을 넣거나 같은 수를 읽고 함께
 * 넘는 창을 넓힌다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 켜두면 각 스레드가 남의 커밋을 못 봐 동시성 자체가 재현되지 않는다.
 *
 * Rule: MSF-IN2
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class NotificationDailyCapAcrossInstancesTest extends BaseIntegrationTest {

    // 이 클래스만 쓰는 Universe id — 롤백을 끈 DB 를 다른 클래스와 함께 쓴다.
    private static final Long UNIVERSE = 990_017L;
    private static final int CAP = 3;
    private static final int RUSH = 5;

    @Autowired private TextStoreService textStoreService;
    @Autowired private SchedulerLockRepository lockRepository;
    @Autowired private LeaseService leaseService;
    @Autowired private PlatformTransactionManager transactionManager;

    @Autowired private NotificationDailySentRepository dailySent;
    @Autowired private NotificationSentMarkRepository sentMarks;
    @Autowired private NotificationHeldCountRepository heldCounts;

    @AfterEach
    void clean() {
        textStoreService.deleteByEntity(TextStoreEntityType.NOTIFICATION, String.valueOf(UNIVERSE));
        dailySent.deleteByUniverseId(UNIVERSE);
        sentMarks.deleteByUniverseId(UNIVERSE);
        heldCounts.deleteByUniverseId(UNIVERSE);
    }

    @Test
    void twoInstancesNeverAdmitMoreThanTheCapPerRecipient() throws Exception {
        assertThat(lockRepository.findAll()).as("the sentinel row the boot seeds")
                .anyMatch(l -> SchedulerLock.LOCK_NOTIFICATION.equals(l.getLockName()));
        NotificationLedger instanceA = instance();
        NotificationLedger instanceB = instance();
        Instant now = Instant.now();

        List<Callable<String>> calls = new ArrayList<>();
        for (String recipient : List.of("finance", "sales")) {
            for (int i = 0; i < RUSH; i++) {
                NotificationLedger ledger = i % 2 == 0 ? instanceA : instanceB;
                String fingerprint = recipient + "-" + i;
                calls.add(() -> ledger.admit(UNIVERSE, recipient, fingerprint, Duration.ofMinutes(60), CAP,
                        new NotificationLedger.Attempt("test", "u1", recipient, null, now)).admitted() ? recipient : null);
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        List<String> admitted = new ArrayList<>();
        try {
            for (Future<String> f : pool.invokeAll(calls)) {
                String r = f.get();
                if (r != null) admitted.add(r);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(admitted).filteredOn("finance"::equals).hasSize(CAP);
        assertThat(admitted).filteredOn("sales"::equals).hasSize(CAP);
    }

    // 장부 읽기만 늦춘 같은 표 — 쓰기와 트랜잭션은 진짜 것을 탄다.
    private NotificationLedger instance() {
        return new NotificationLedger(textStoreService, new NamedLock(lockRepository, leaseService, transactionManager),
                slowReads(NotificationDailySentRepository.class, dailySent),
                slowReads(NotificationSentMarkRepository.class, sentMarks), heldCounts);
    }

    private static <T> T slowReads(Class<T> type, T real) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            try {
                Object value = method.invoke(real, args);
                if (method.getName().startsWith("exists") || method.getName().startsWith("find")) {
                    Thread.sleep(15);
                }
                return value;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }
}
