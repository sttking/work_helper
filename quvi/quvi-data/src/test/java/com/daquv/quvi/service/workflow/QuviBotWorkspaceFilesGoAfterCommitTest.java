package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * Purpose: incident — 2026-11-07 리뷰(#2944): 계정 삭제가 트랜잭션 안에서 작업 공간 파일을 바로 지워, 뒤의 정리가 실패해 계정과
 * session 목록이 되돌려져도 그 사람의 파일은 이미 없었다. 파일은 계정 삭제가 커밋된 뒤에만 지운다.
 */
class QuviBotWorkspaceFilesGoAfterCommitTest {

    private static final String USER = "user1";

    @TempDir
    Path root;

    private SessionWorkspaceService workspace;
    private QuviBotSessionService sessions;

    @BeforeEach
    void setUp() throws Exception {
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        workspace.put(USER, "s-1", "memo.txt", "x".getBytes());
        QuviBotSessionStore store = mock(QuviBotSessionStore.class);
        when(store.purgeForUserDeletion(USER)).thenReturn(List.of("s-1"));
        sessions = new QuviBotSessionService(store, workspace);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void filesStayWhenTheAccountDeletionRollsBack() throws Exception {
        TransactionSynchronizationManager.initSynchronization();

        sessions.purgeForUserDeletion(USER);
        assertThat(sessionDir()).as("커밋 전에는 지우지 않는다").isDirectory();
        TransactionSynchronizationUtils.invokeAfterCompletion(endTransaction(),
                TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(sessionDir()).isDirectory();
        assertThat(workspace.list(USER, "s-1")).hasSize(1);
    }

    @Test
    void filesGoOnceTheAccountDeletionCommits() {
        TransactionSynchronizationManager.initSynchronization();

        sessions.purgeForUserDeletion(USER);
        List<TransactionSynchronization> synchronizations = endTransaction();
        TransactionSynchronizationUtils.invokeAfterCommit(synchronizations);
        TransactionSynchronizationUtils.invokeAfterCompletion(synchronizations,
                TransactionSynchronization.STATUS_COMMITTED);

        assertThat(Files.exists(sessionDir())).isFalse();
    }

    @Test
    void outsideATransactionFilesGoAtOnce() {
        sessions.purgeForUserDeletion(USER);

        assertThat(Files.exists(sessionDir())).isFalse();
    }

    private Path sessionDir() {
        return root.resolve(USER).resolve("s-1");
    }

    private static List<TransactionSynchronization> endTransaction() {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        return synchronizations;
    }
}
