package com.daquv.quvi.service.workflow;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

import lombok.RequiredArgsConstructor;

/** 계정을 지울 때 그 사람의 저장된 agent session 과 작업 공간 파일을 함께 지운다. */
@Service
@RequiredArgsConstructor
public class QuviBotSessionService implements UserDeletionParticipant {

    private final QuviBotSessionStore sessionStore;
    private final SessionWorkspaceService workspace;

    // 작업 공간 파일은 이 VM 디스크의 것만 지운다 — 다른 instance 에 남은 것은 retention sweep 이 받는다.
    @Override
    public void purgeForUserDeletion(String userId) {
        List<String> sessionIds = sessionStore.purgeForUserDeletion(userId);
        // 파일은 계정 삭제가 커밋된 뒤에 지운다 — 뒤의 정리가 실패해 계정과 목록이 되돌려져도 지운 파일은 돌아오지 않는다.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sessionIds.forEach(sessionId -> workspace.deleteSession(userId, sessionId));
                }
            });
            return;
        }
        sessionIds.forEach(sessionId -> workspace.deleteSession(userId, sessionId));
    }
}
