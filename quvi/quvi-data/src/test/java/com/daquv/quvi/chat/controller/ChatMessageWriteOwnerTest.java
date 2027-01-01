package com.daquv.quvi.chat.controller;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessageSaveRequest;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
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
 * Purpose: invariant — 한 session 은 한 사용자의 thread 다. 남의 session ID 로 온 발화는 저장되지 않고 거절되며,
 * 주인의 발화와 아직 session 이 서지 않은 ID 의 첫 발화는 저장된다.
 *
 * Rule: CV-C1, CV-I8
 */
class ChatMessageWriteOwnerTest extends BaseIntegrationTest {

    private static final String SESSION = "sess-write-owner";
    private static final String OWNER = "owner-write";
    private static final String OTHER = "other-write";

    @Autowired private ChatMessageController controller;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private SessionRepository sessionRepository;

    @BeforeEach
    void seed() {
        sessionRepository.save(Session.builder()
                .sessionId(SESSION).userId(OWNER)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 남의_session_에는_발화가_저장되지_않는다() {
        UserFixtures.setAuthentication(UserFixtures.createUser(OTHER));

        assertThatThrownBy(() -> controller.save(new ChatMessageSaveRequest(SESSION, "USER", "남의 질문", null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        assertThat(chatMessageRepository.countBySessionId(SESSION)).isZero();
    }

    @Test
    void 주인의_발화는_저장된다() {
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));

        controller.save(new ChatMessageSaveRequest(SESSION, "USER", "내 질문", null));

        assertThat(chatMessageRepository.countBySessionId(SESSION)).isEqualTo(1);
    }

    @Test
    void 아직_없는_session_의_첫_발화는_저장된다() {
        UserFixtures.setAuthentication(UserFixtures.createUser(OTHER));

        controller.save(new ChatMessageSaveRequest("sess-write-new", "USER", "첫 질문", null));

        assertThat(chatMessageRepository.countBySessionId("sess-write-new")).isEqualTo(1);
    }
}
