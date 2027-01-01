package com.daquv.quvi.service.universe;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 설 자리가 없는 사용자의 첫 조립은 동시에 두 번 들어와도 한 번만 된다: 앞의 것이 커밋하기 전에
 * 판정까지 간 뒤의 것은 앞의 배정을 보고 거절되고, 아무도 서지 않는 Universe 를 남기지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: UNI-I13
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class UniverseFirstAssemblyRaceTest extends BaseIntegrationTest {

    private static final String NEWCOMER = "first-assembly-race-newcomer";

    @Autowired private UniverseCrudService universeCrudService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long firstSource;
    private Long secondSource;

    @BeforeEach
    void setUp() {
        userRepository.save(UserFixtures.createUser(NEWCOMER));
        firstSource = saveSource("first");
        secondSource = saveSource("second");
    }

    // 조립된 Universe 는 남긴다 — 롤백을 끈 DB 를 함께 쓰는 클래스들은 각자 자기 행만 단언한다.
    @AfterEach
    void tearDown() {
        userRepository.findLive(NEWCOMER).ifPresent(userRepository::delete);
    }

    @Test
    void aSecondFirstAssemblyRacingTheFirstIsRefused() throws Exception {
        CountDownLatch assembled = new CountDownLatch(1);
        AtomicReference<Long> first = new AtomicReference<>();
        AtomicReference<Throwable> second = new AtomicReference<>();

        Thread firstSubmit = new Thread(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            first.set(universeCrudService.createForFirstUser(NEWCOMER, "race-first", List.of(firstSource))
                    .getUniverseId());
            assembled.countDown();
            // 뒤의 제출이 이 배정의 커밋 전에 판정까지 가도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
            sleep(500);
        }));
        Thread secondSubmit = new Thread(() -> {
            try {
                assertThat(assembled.await(5, TimeUnit.SECONDS)).isTrue();
                universeCrudService.createForFirstUser(NEWCOMER, "race-second", List.of(secondSource));
            } catch (Throwable t) {
                second.set(t);
            }
        });
        firstSubmit.start();
        secondSubmit.start();
        firstSubmit.join(10_000);
        secondSubmit.join(10_000);

        assertThat(second.get())
                .as("앞의 배정을 못 본 두 번째 첫 조립은 앞의 Universe 를 아무도 서지 않는 자리로 만든다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 Universe 에 속해 있습니다");
        assertThat(userRepository.findLive(NEWCOMER).orElseThrow().getUniverseId()).isEqualTo(first.get());
        assertThat(universeRepository.findAll()).extracting(Universe::getName).doesNotContain("race-second");
    }

    private Long saveSource(String name) {
        return dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("race-" + name).status("ACTIVE").build()).getId();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
