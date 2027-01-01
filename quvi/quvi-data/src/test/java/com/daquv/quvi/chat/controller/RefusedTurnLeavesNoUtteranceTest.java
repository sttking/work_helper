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
 * Purpose: invariant — session 진입이 새 turn 을 거절하는 대화(지운 대화, 연 Universe 에 더는 서 있지 않은 사람의 대화)에는
 * 그 turn 의 사용자 발화도 남지 않는다. 웹이 발화를 진입보다 먼저 남기므로, 남기는 자리가 같은 판정을 하지 않으면 답 없는 질문이
 * 대화에 선다.
 *
 * Rule: CV-I14, CV-I10
 */
class RefusedTurnLeavesNoUtteranceTest extends BaseIntegrationTest {

    private static final String OWNER = "owner-refused-turn";
    private static final String REASSIGNED = "sess-refused-reassigned";
    private static final String DELETED = "sess-refused-deleted";
    // 이 사용자는 배정이 없다 — 이 값과 같은 Universe 에 설 수 없다.
    private static final long OLD_UNIVERSE = 987_654_321L;

    @Autowired private ChatMessageController controller;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private SessionRepository sessionRepository;

    @BeforeEach
    void seed() {
        sessionRepository.save(Session.builder()
                .sessionId(REASSIGNED).userId(OWNER).universeId(OLD_UNIVERSE)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build());
        Session deleted = Session.builder()
                .sessionId(DELETED).userId(OWNER)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build();
        deleted.markDeleted(OWNER);
        sessionRepository.save(deleted);
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 재배정된_사람의_옛_대화에는_질문이_남지_않는다() {
        assertThatThrownBy(() -> controller.save(new ChatMessageSaveRequest(REASSIGNED, "USER", "이어서 질문", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getExceptionMessage())
                        .isEqualTo(ExceptionMessage.SESSION_UNIVERSE_CHANGED));
        assertThat(chatMessageRepository.countBySessionId(REASSIGNED)).isZero();
    }

    @Test
    void 지운_대화에는_질문이_남지_않는다() {
        assertThatThrownBy(() -> controller.save(new ChatMessageSaveRequest(DELETED, "USER", "이어서 질문", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getExceptionMessage())
                        .isEqualTo(ExceptionMessage.NOT_FOUND));
        assertThat(chatMessageRepository.countBySessionId(DELETED)).isZero();
    }
}
