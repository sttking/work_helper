package com.daquv.quvi.chat.controller;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessageSaveRequest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SessionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 session 은 한 사용자의 thread 다. 대화 화면의 발화 페이지는 그 session 의 주인에게만 읽히고,
 * 화면을 거치지 않고 이 경로를 직접 부른 다른 사용자는 거절된다.
 *
 * Rule: CV-C1
 */
class ChatMessageReadOwnerTest extends BaseIntegrationTest {

    private static final String SESSION = "sess-read-owner";
    private static final String OWNER = "owner-read";
    private static final String OTHER = "other-read";

    @Autowired private ChatMessageController controller;
    @Autowired private SessionRepository sessionRepository;

    @BeforeEach
    void seed() {
        sessionRepository.save(Session.builder()
                .sessionId(SESSION).userId(OWNER)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build());
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
        controller.save(new ChatMessageSaveRequest(SESSION, "USER", "내 질문", null));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 남의_session_의_발화는_읽히지_않는다() {
        UserFixtures.setAuthentication(UserFixtures.createUser(OTHER));

        assertThatThrownBy(() -> controller.page(SESSION, 0, 20))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    @Test
    void 주인은_자기_발화를_읽는다() {
        assertThat(controller.page(SESSION, 0, 20).getBody().getData().total()).isEqualTo(1);
    }
}
