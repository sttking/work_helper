package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatUserSetting;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.chat.service.ChatUserSettingService;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — chat 이나 workspace 가 열려 있는가는 사용자 설정으로 남지 않는다. 새로 저장하려 하면 거절되고,
 * 업그레이드 전에 저장된 행은 기동이 지우며, 다른 화면 설정은 그대로 둔다.
 * Rule: CW-C22
 */
class RetiredChatSettingPurgeTest extends BaseIntegrationTest {

    @Autowired private RetiredChatSettingPurge purge;
    @Autowired private ChatUserSettingService service;
    @Autowired private ChatUserSettingRepository settings;

    @Test
    void whetherChatOrWorkspaceIsOpen_isRefusedAsASetting() {
        for (String key : RetiredChatSettingPurge.RETIRED_KEYS) {
            assertThatThrownBy(() -> service.save("open-new", key, "true")).isInstanceOf(BusinessException.class);
        }
        assertThat(settings.findByUserId("open-new")).isEmpty();
    }

    @Test
    void storedOpenRowsAreGone_andOtherSettingsStay() {
        for (String key : RetiredChatSettingPurge.RETIRED_KEYS) {
            settings.save(ChatUserSetting.builder().userId("open-old").settingKey(key).settingValue("true").build());
        }
        settings.save(ChatUserSetting.builder().userId("open-old").settingKey("chat_side").settingValue("right").build());

        purge.purge();

        assertThat(settings.findByUserId("open-old"))
                .extracting(ChatUserSetting::getSettingKey)
                .containsExactly("chat_side");
    }
}
