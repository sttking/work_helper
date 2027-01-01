package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 새 session 을 여는 쪽은 행을 새로 넣기만 한다. 존재 확인 뒤에 다른 사용자가 같은 sessionId 를 먼저
 *          커밋했어도 그 행의 주인과 첫 발화는 그대로 남고, 늦게 온 쪽은 거부된다.
 *
 * Rule: CV-C1
 */
class SessionCreateNeverTakesOverAnotherUsersRowTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private SettingService settingService;
    @PersistenceContext private EntityManager entityManager;

    @Test
    void aRowCommittedAfterTheLookupIsNotOverwritten() {
        String sessionId = "session-" + UUID.randomUUID();
        sessionService.getOrCreate(sessionId, "user1", "첫 질문");
        entityManager.flush();
        entityManager.clear();

        // 경쟁의 틈을 그대로 둔다 — 존재 확인은 아직 행이 없던 때를 보고, 나머지는 실제 저장소로 간다.
        SessionRepository lateLookup = mock(SessionRepository.class, delegatesTo(sessionRepository));
        doReturn(Optional.empty()).when(lateLookup).findBySessionId(sessionId);
        SessionService racing = new SessionService(lateLookup, textStoreService, settingService);
        ReflectionTestUtils.setField(racing, "entityManager", entityManager);

        assertThatThrownBy(() -> racing.getOrCreate(sessionId, "user2", "가로채는 질문"))
                .isInstanceOf(BusinessException.class);

        entityManager.clear();
        Session kept = sessionRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(kept.getUserId()).isEqualTo("user1");
        assertThat(textStoreService.read(TextStoreEntityType.SESSION, sessionId, SessionService.SESSION_QUESTION_FIELD))
                .isEqualTo("첫 질문");
    }
}
