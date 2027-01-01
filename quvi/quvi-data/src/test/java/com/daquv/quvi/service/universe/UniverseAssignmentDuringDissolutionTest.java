package com.daquv.quvi.service.universe;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 해체와 같은 순간에 들어온 배정은 해체 중인 Universe 에 사람을 세우지 못한다: 배정이 먼저
 * 커밋하면 해체가 그 사람을 세어 거부하고, 표시가 먼저 커밋하면 배정이 그 표시를 보고 거부된다. 같은 순간의 두
 * 해체도 Universe 를 하나도 남기지 않을 수 없다: 뒤의 해체는 앞의 표시를 세어 마지막 하나를 거부한다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: UNI-I12, UNI-C11
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class UniverseAssignmentDuringDissolutionTest extends BaseIntegrationTest {

    private static final String MASTER = "dissolve-race-master";
    private static final String NEWCOMER = "dissolve-race-newcomer";

    @Autowired private UniverseCrudService universeCrudService;
    @Autowired private UniverseDeletionService deletionService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long doomed;
    private Long survivor;
    private User master;

    @BeforeEach
    void setUp() {
        // 마지막 하나는 해체할 수 없으므로 늘 둘을 세운다.
        doomed = universeRepository.save(Universe.builder().name("dissolve-race-doomed").build()).getUniverseId();
        survivor = universeRepository.save(Universe.builder().name("dissolve-race-survivor").build()).getUniverseId();
        master = userRepository.save(UserFixtures.createUser(MASTER));
        UserFixtures.grant(userRoleRepository, MASTER, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        master.assignUniverse(survivor);
        userRepository.save(master);
        userRepository.save(UserFixtures.createUser(NEWCOMER));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        userRoleRepository.deleteAll(userRoleRepository.findByUserId(MASTER));
        userRepository.findLive(MASTER).ifPresent(userRepository::delete);
        userRepository.findLive(NEWCOMER).ifPresent(userRepository::delete);
        universeRepository.findById(doomed).ifPresent(universeRepository::delete);
        universeRepository.findById(survivor).ifPresent(universeRepository::delete);
    }

    @Test
    void anAssignmentNotYetCommittedIsCountedByTheDissolutionRefusal() throws Exception {
        CountDownLatch assigned = new CountDownLatch(1);
        AtomicReference<Throwable> dissolution = new AtomicReference<>();

        Thread assigner = new Thread(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            universeCrudService.assignInternal(NEWCOMER, doomed);
            assigned.countDown();
            // 해체가 이 배정의 커밋 전에 판정까지 가도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
            sleep(500);
        }));
        Thread dissolver = new Thread(() -> {
            UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
            try {
                assertThat(assigned.await(5, TimeUnit.SECONDS)).isTrue();
                deletionService.delete(doomed);
            } catch (Throwable t) {
                dissolution.set(t);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        assigner.start();
        dissolver.start();
        assigner.join(10_000);
        dissolver.join(10_000);

        assertThat(dissolution.get())
                .as("배정을 세지 못한 해체는 사람이 선 Universe 를 지운다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(NEWCOMER);
        assertThat(universeRepository.findById(doomed).orElseThrow().isDeleting()).isFalse();
        assertThat(userRepository.findLive(NEWCOMER).orElseThrow().getUniverseId()).isEqualTo(doomed);
    }

    /**
     * 커밋 전인 다른 해체 표시도 "마지막 남은 Universe" 판정에 세어진다 — 대상 행만 잠그면 동시에 도는 두 해체가
     * 서로를 남는 쪽으로 세어 둘 다 통과하고, 배포에 Universe 가 하나도 남지 않는다.
     */
    @Test
    void aDissolutionMarkNotYetCommittedIsCountedByTheLastUniverseRefusal() throws Exception {
        CountDownLatch marked = new CountDownLatch(1);
        AtomicReference<Throwable> dissolution = new AtomicReference<>();
        List<Long> othersMarked = new ArrayList<>();

        // 이 DB 에는 롤백을 끈 다른 클래스가 커밋한 Universe 가 남아 있을 수 있어, doomed 밖의 살아 있는 것을 전부
        // 해체 중으로 세운 뒤 끝나면 되돌린다.
        Thread otherDissolution = new Thread(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            for (Universe universe : universeRepository.findAll()) {
                if (!universe.getUniverseId().equals(doomed) && !universe.isDeleting()) {
                    universe.markDeleting();
                    universeRepository.saveAndFlush(universe);
                    othersMarked.add(universe.getUniverseId());
                }
            }
            marked.countDown();
            // 해체가 이 표시의 커밋 전에 판정까지 가도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
            sleep(500);
        }));
        Thread dissolver = new Thread(() -> {
            UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
            try {
                assertThat(marked.await(5, TimeUnit.SECONDS)).isTrue();
                deletionService.delete(doomed);
            } catch (Throwable t) {
                dissolution.set(t);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        try {
            otherDissolution.start();
            dissolver.start();
            otherDissolution.join(10_000);
            dissolver.join(10_000);

            assertThat(dissolution.get())
                    .as("다른 해체를 세지 못한 해체는 마지막 남은 Universe 를 지운다")
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("마지막");
            assertThat(universeRepository.findById(doomed).orElseThrow().isDeleting()).isFalse();
        } finally {
            for (Long universeId : othersMarked) {
                universeRepository.findById(universeId).ifPresent(universe -> {
                    ReflectionTestUtils.setField(universe, "status", null);
                    universeRepository.save(universe);
                });
            }
        }
    }

    /** Signup Code 가입처럼 같은 트랜잭션이 그 Universe 를 미리 읽어 둔 배정도 표시를 본다. */
    @Test
    void anAssignmentThatReadTheUniverseBeforeTheMarkStillSeesTheMark() {
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(universeRepository.findById(doomed).orElseThrow().isDeleting()).isFalse();
            requiresNew.executeWithoutResult(mark -> {
                Universe dying = universeRepository.findById(doomed).orElseThrow();
                dying.markDeleting();
                universeRepository.save(dying);
            });

            assertThatThrownBy(() -> universeCrudService.assignInternal(NEWCOMER, doomed))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("해체 중");
            status.setRollbackOnly();
        });

        assertThat(userRepository.findLive(NEWCOMER).orElseThrow().getUniverseId()).isNull();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
