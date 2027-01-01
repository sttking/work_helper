package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — session 은 그 주인이 끝내겠다고 할 때만 닫힌다.
 *
 * <p>잠그는 주장: 다른 사용자가 남의 session 을 닫으려 하면 진입·삭제와 같은 403 으로 거절되고 session 은 열린 채 남는다.
 *
 * Rule: CV-I9
 */
class SessionCloseIsOwnerOnlyTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;

    private static final String OWNER = "owner-" + UUID.randomUUID();
    private static final String STRANGER = "stranger-" + UUID.randomUUID();

    private String sessionId;

    @BeforeEach
    void setUp() {
        sessionId = UUID.randomUUID().toString();
        sessionRepository.save(Session.builder()
                .sessionId(sessionId).userId(OWNER).sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active).build());
    }

    @Test
    void strangerCannotCloseSomeoneElsesSession() {
        assertThatThrownBy(() -> sessionService.close(sessionId, STRANGER))
                .isInstanceOf(BusinessException.class)
                .extracting("httpStatus").isEqualTo(HttpStatus.FORBIDDEN);

        Session row = sessionRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(row.getSessionStatus()).isEqualTo(SessionStatus.active);
        assertThat(row.getSessionEnd()).isNull();
    }

    @Test
    void ownerClosesTheirSession() {
        sessionService.close(sessionId, OWNER);

        Session row = sessionRepository.findBySessionId(sessionId).orElseThrow();
        assertThat(row.getSessionStatus()).isEqualTo(SessionStatus.closed);
        assertThat(row.getSessionEnd()).isNotNull();
    }
}
