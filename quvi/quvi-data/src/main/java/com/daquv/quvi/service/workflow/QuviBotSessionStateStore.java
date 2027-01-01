package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.repository.QuviBotSessionStateRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.util.InListChunks;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * {@link QuviBotSessionStore} 가 쓰는 session 의 짧은 값 — agent session 마다의 행과, chat 대화 행의 작업 계획을 쓴 turn. 읽기와
 * 쓰기는 실패하면 던진다 — 삼킬지는 부르는 쪽이 정한다.
 */
@Service
public class QuviBotSessionStateStore {

    private final QuviBotSessionStateRepository repository;
    private final SessionRepository sessionRepository;
    private final TransactionTemplate tx;

    public QuviBotSessionStateStore(QuviBotSessionStateRepository repository, SessionRepository sessionRepository,
                                    PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.sessionRepository = sessionRepository;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Optional<QuviBotSessionState> find(String sessionId) {
        return repository.findById(sessionId);
    }

    /** 행이 없는 session 은 map 에 없다. */
    public Map<String, QuviBotSessionState> findAll(Collection<String> sessionIds) {
        Map<String, QuviBotSessionState> out = new HashMap<>();
        for (List<String> chunk : InListChunks.split(sessionIds)) {
            repository.findBySessionIdIn(chunk).forEach(row -> out.put(row.getSessionId(), row));
        }
        return out;
    }

    /** 행이 없으면 만든다. {@code edit} 은 자기 칸만 고친다 — 고친 칸만 UPDATE 되어 다른 칸의 동시 쓰기를 덮지 않는다. */
    public void edit(String sessionId, Consumer<QuviBotSessionState> edit) {
        try {
            tx.executeWithoutResult(s -> apply(sessionId, edit));
        } catch (DataIntegrityViolationException raced) {
            // 같은 session 의 첫 값 둘이 함께 들면 늦은 쪽의 INSERT 가 기본키에 걸린다 — 이제 있는 행에 다시 쓴다.
            tx.executeWithoutResult(s -> apply(sessionId, edit));
        }
    }

    private void apply(String sessionId, Consumer<QuviBotSessionState> edit) {
        QuviBotSessionState row = repository.findById(sessionId).orElse(null);
        if (row == null) {
            row = QuviBotSessionState.builder().sessionId(sessionId).build();
            edit.accept(row);
            repository.saveAndFlush(row);
        } else {
            edit.accept(row);
        }
    }

    public void forget(Collection<String> sessionIds) {
        if (sessionIds.isEmpty()) {
            return;
        }
        tx.executeWithoutResult(s -> {
            for (List<String> chunk : InListChunks.split(sessionIds)) {
                repository.deleteBySessionIds(chunk);
            }
        });
    }

    /** chat 대화의 작업 계획을 쓴 turn. 대화 행이 없거나 적힌 turn 이 없으면 empty. */
    public Optional<String> planTurn(String chatSessionId) {
        return sessionRepository.findPlanTurn(chatSessionId).filter(turn -> !turn.isBlank());
    }

    /** {@code workflowId} 가 null 이면 비운다. 대화 행이 없으면 아무것도 남지 않는다. */
    public void savePlanTurn(String chatSessionId, String workflowId) {
        tx.executeWithoutResult(s -> sessionRepository.updatePlanTurn(chatSessionId, workflowId));
    }
}
