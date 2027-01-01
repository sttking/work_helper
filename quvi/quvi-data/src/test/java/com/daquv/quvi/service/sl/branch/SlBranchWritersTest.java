package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SlBranchWriterRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 사람이 한 branch 에 처음 쓰는 순간이 겹쳐도 "쓴 사람" 행은 하나이고 어느 쪽도 실패하지 않는다.
 * 선점은 테이블의 기본키가 가르고, 쓴 사람은 PR 의 제안자로 읽히며, version 삭제가 함께 지운다. 기록은 자기 트랜잭션에
 * 커밋되므로 이 테스트는 자기 versionId 를 쓰고 직접 치운다.
 */
class SlBranchWritersTest extends BaseIntegrationTest {

    private static final Long VERSION_ID = 9_000_017L;
    private static final Long OTHER_VERSION_ID = 9_000_018L;

    @Autowired
    private SlBranchWriters branchWriters;
    @Autowired
    private SlBranchWriterRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void clean() {
        SecurityContextHolder.clearContext();
        inOwnTransaction(() -> {
            branchWriters.deleteForVersion(VERSION_ID);
            branchWriters.deleteForVersion(OTHER_VERSION_ID);
        });
    }

    // 기록이 자기 트랜잭션에 커밋되므로, 지우는 쪽도 테스트 트랜잭션에 얹히면 그 행의 잠금을 서로 기다린다.
    private void inOwnTransaction(Runnable work) {
        TransactionTemplate own = new TransactionTemplate(transactionManager);
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        own.executeWithoutResult(status -> work.run());
    }

    @Test
    void sameWritersConcurrentFirstWritesLeaveOneRowAndNoFailure() throws Exception {
        LayerVersion branch = branch(VERSION_ID, "owner");
        int writers = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < writers; i++) {
            results.add(pool.submit(() -> {
                authenticateAs("writer");
                start.await();
                branchWriters.recordCurrentWriter(branch);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> result : results) {
            result.get();
        }
        pool.shutdown();

        assertThat(repository.findUserIdsByVersionId(VERSION_ID)).containsExactly("writer");
    }

    @Test
    void theKeyDecidesTheWinnerSoASecondInsertIsRefused() {
        repository.insert(VERSION_ID, "writer");

        assertThatThrownBy(() -> repository.insert(VERSION_ID, "writer"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.findUserIdsByVersionId(VERSION_ID)).containsExactly("writer");
    }

    @Test
    void writersAreKeptPerBranchAndExcludeTheCreator() {
        authenticateAs("writer");
        branchWriters.recordCurrentWriter(branch(VERSION_ID, "owner"));
        authenticateAs("owner");
        branchWriters.recordCurrentWriter(branch(VERSION_ID, "owner"));
        authenticateAs("writer");
        branchWriters.recordCurrentWriter(branch(OTHER_VERSION_ID, "owner"));

        assertThat(branchWriters.writersOf(VERSION_ID)).containsExactly("writer");
        assertThat(branchWriters.writersOf(OTHER_VERSION_ID)).containsExactly("writer");
    }

    @Test
    void writersOnlyCountWhileTheBranchIsActive() {
        authenticateAs("writer");
        LayerVersion closed = branch(VERSION_ID, "owner");
        ReflectionTestUtils.setField(closed, "status", LayerVersionStatus.CLOSED);

        branchWriters.recordCurrentWriter(closed);

        assertThat(branchWriters.writersOf(VERSION_ID)).isEmpty();
    }

    private static LayerVersion branch(Long versionId, String createdBy) {
        LayerVersion version = LayerVersion.builder().branchName("feature").status(LayerVersionStatus.ACTIVE)
                .createdBy(createdBy).build();
        ReflectionTestUtils.setField(version, "versionId", versionId);
        return version;
    }

    private static void authenticateAs(String userId) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(userId).build(), Set.of(QuviRole.SL_EDITOR));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
