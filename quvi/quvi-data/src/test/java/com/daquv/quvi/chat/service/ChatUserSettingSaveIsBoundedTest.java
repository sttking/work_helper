package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatUserSettingSaveRequest;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.exception.BusinessException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — chat 사용자 설정 저장은 화면이 쓰는 키와 열에 들어가는 길이의 값만 받는다.
 * 값이 없거나 길거나 키가 낯설면 flush 의 500 이 아니라 입력 거절이다.
 */
class ChatUserSettingSaveIsBoundedTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void aMissingOrOversizeValueOrKeyIsRefusedBeforeTheColumn() {
        assertThat(validator.validate(new ChatUserSettingSaveRequest("chat_side", "left"))).isEmpty();
        assertThat(validator.validate(new ChatUserSettingSaveRequest("chat_side", null))).isNotEmpty();
        assertThat(validator.validate(new ChatUserSettingSaveRequest("chat_side", "x".repeat(256)))).isNotEmpty();
        assertThat(validator.validate(new ChatUserSettingSaveRequest("k".repeat(101), "v"))).isNotEmpty();
    }

    @Test
    void aKeyTheScreenDoesNotWriteIsRefused_andNothingIsStored() {
        ChatUserSettingRepository repository = mock(ChatUserSettingRepository.class);
        when(repository.findByUserIdAndSettingKey("u", "invented")).thenThrow(new AssertionError("looked up"));
        ChatUserSettingService service = new ChatUserSettingService(repository);

        assertThatThrownBy(() -> service.save("u", "invented", "v")).isInstanceOf(BusinessException.class);
    }

    @Test
    void everyKeyTheScreenWritesIsAccepted() {
        ChatUserSettingRepository repository = mock(ChatUserSettingRepository.class);
        when(repository.findByUserIdAndSettingKey(any(), any()))
                .thenReturn(Optional.empty());
        ChatUserSettingService service = new ChatUserSettingService(repository);

        for (String key : new String[] {"chat_side", "result_place", "follow_ups", "chat_pane_width",
                "db_column_labels", "answer_sql_folded"}) {
            service.save("u", key, "v");
        }
    }
}
