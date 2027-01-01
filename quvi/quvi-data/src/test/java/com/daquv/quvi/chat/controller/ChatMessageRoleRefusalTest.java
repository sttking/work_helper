package com.daquv.quvi.chat.controller;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessageSaveRequest;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 발화 저장 창구는 USER·AGENT 밖의 역할을 400 과 정해진 문구로 거절하고 아무것도 남기지 않는다. 날것의
 * enum 변환 실패가 새면 그 문구(내부 class 이름)가 응답 본문에 실린다.
 */
class ChatMessageRoleRefusalTest extends BaseIntegrationTest {

    private static final String SESSION = "sess-role-refusal";

    @Autowired private ChatMessageController controller;
    @Autowired private ChatMessageRepository chatMessageRepository;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 알_수_없는_역할의_발화는_거절되고_저장되지_않는다() {
        UserFixtures.setAuthentication(UserFixtures.createUser("role-refusal"));

        assertThatThrownBy(() -> controller.save(new ChatMessageSaveRequest(SESSION, "SYSTEM", "질문", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_CHAT_MESSAGE_ROLE);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessage()).doesNotContain("com.daquv");
                });
        assertThat(chatMessageRepository.countBySessionId(SESSION)).isZero();
    }
}
