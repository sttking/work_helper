package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.entity.ChatUserSetting;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 브라우저 화면 표현에 대한 사용자별 선호.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Transactional
public class ChatUserSettingService implements UserDeletionParticipant {

    // 화면이 쓰는 키만 받는다 — 열어 두면 사람마다 행이 끝없이 늘고 settingsOf 가 매 호출 전부 읽는다.
    static final Set<String> KEYS = Set.of("chat_side", "result_place", "follow_ups", "chat_pane_width",
            "db_column_labels", "answer_sql_folded");

    private final ChatUserSettingRepository chatUserSettingRepository;

    @Transactional(readOnly = true)
    public Map<String, String> settingsOf(String userId) {
        Map<String, String> settings = new LinkedHashMap<>();
        chatUserSettingRepository.findByUserId(userId)
                .forEach(s -> settings.put(s.getSettingKey(), s.getSettingValue()));
        return settings;
    }

    public void save(String userId, String key, String value) {
        if (!KEYS.contains(key)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "알 수 없는 화면 설정 키: " + key);
        }
        chatUserSettingRepository.findByUserIdAndSettingKey(userId, key)
                .ifPresentOrElse(
                        existing -> existing.changeValue(value),
                        () -> chatUserSettingRepository.save(ChatUserSetting.builder()
                                .userId(userId)
                                .settingKey(key)
                                .settingValue(value)
                                .build()));
    }

    @Override
    public void purgeForUserDeletion(String userId) {
        chatUserSettingRepository.deleteByUserId(userId);
    }
}
