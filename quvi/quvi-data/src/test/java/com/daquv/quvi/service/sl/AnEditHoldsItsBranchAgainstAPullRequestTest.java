package com.daquv.quvi.service.sl;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 편집과 PR 열기가 겹쳐도 얼린 branch 에 편집이 커밋되지 않는다: 편집이 먼저 branch 를 쥐면 PR 열기가
 * 그 커밋을 기다리고, PR 이 먼저 열리면 편집이 거절된다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: SV-I10
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class AnEditHoldsItsBranchAgainstAPullRequestTest extends BaseIntegrationTest {

    // 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
    private static final long HOLD_MS = 500;

    @Autowired private VersionWriteGuard guard;
    @Autowired private LayerVersionRepository versions;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ExecutorService other = Executors.newSingleThreadExecutor();
    private TransactionTemplate tx;
    private Long branchId;

    @BeforeEach
    void createBranch() {
        tx = new TransactionTemplate(transactionManager);
        branchId = versions.save(LayerVersion.builder()
                .universeId(1L).version(1).branchName("edit-holds-branch")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build()).getVersionId();
    }

    @AfterEach
    void removeBranch() {
        other.shutdownNow();
        versions.deleteById(branchId);
    }

    @Test
    void aPullRequestWaitsForTheEditUnderWay() throws Exception {
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch editing = new CountDownLatch(1);
        Future<?> edit = other.submit(() -> tx.executeWithoutResult(s -> {
            guard.rejectIfNotWritable(branchId);
            editing.countDown();
            sleep();
            order.add("edit");
        }));
        assertThat(editing.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(openPullRequest()).isEqualTo(1);
        order.add("pull request");

        edit.get(10, TimeUnit.SECONDS);
        assertThat(order).containsExactly("edit", "pull request");
    }

    @Test
    void anEditThatMeetsAnOpeningPullRequestIsRefused() throws Exception {
        CountDownLatch opened = new CountDownLatch(1);
        Future<?> opening = other.submit(() -> tx.executeWithoutResult(s -> {
            openPullRequest();
            opened.countDown();
            sleep();
        }));
        assertThat(opened.await(10, TimeUnit.SECONDS)).isTrue();

        // 아직 커밋 전이라 편집의 첫 판정은 ACTIVE 를 읽는다 — 쥐려고 기다린 뒤에야 얼린 것을 안다.
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> guard.rejectIfNotWritable(branchId)))
                .isInstanceOf(BusinessException.class);
        opening.get(10, TimeUnit.SECONDS);
    }

    private int openPullRequest() {
        Integer rows = tx.execute(s ->
                versions.openPullRequestIfActive(branchId, "PR", null, "opener", LocalDateTime.now()));
        return rows == null ? 0 : rows;
    }

    private static void sleep() {
        try {
            Thread.sleep(HOLD_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
