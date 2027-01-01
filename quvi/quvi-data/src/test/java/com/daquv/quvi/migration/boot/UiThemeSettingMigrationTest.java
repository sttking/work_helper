package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatUserSetting;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 업그레이드 전에 chat 에서 고른 다크 모드는 업그레이드 뒤 사용자 행의 값으로 같은 화면을 내고,
 * chat 사용자 설정에는 테마 행이 남지 않는다. 사용자 행에 이미 고른 값이 있으면 옛 값으로 덮지 않는다.
 */
class UiThemeSettingMigrationTest extends BaseIntegrationTest {

    @Autowired private UiThemeSettingMigration migration;
    @Autowired private ChatUserSettingRepository settings;
    @Autowired private UserRepository users;

    @Test
    void chatThemeMovesToTheUserRow_andTheSettingRowIsGone() {
        users.save(User.builder().userId("theme-dark").userNm("d").build());
        settings.save(ChatUserSetting.builder().userId("theme-dark").settingKey("theme").settingValue("BLACK").build());
        settings.save(ChatUserSetting.builder().userId("theme-dark").settingKey("chat_side").settingValue("left").build());

        migration.migrate();

        assertThat(users.findLive("theme-dark").orElseThrow().getUiTheme()).isEqualTo("BLACK");
        assertThat(settings.findBySettingKey(UiThemeSettingMigration.LEGACY_KEY)).isEmpty();
        assertThat(settings.findByUserIdAndSettingKey("theme-dark", "chat_side")).isPresent();
    }

    @Test
    void aValueAlreadyOnTheUserRow_isNotOverwritten() {
        User chosen = User.builder().userId("theme-chosen").userNm("c").build();
        chosen.chooseUiTheme("WHITE");
        users.save(chosen);
        settings.save(ChatUserSetting.builder().userId("theme-chosen").settingKey("theme").settingValue("BLACK").build());

        migration.migrate();

        assertThat(users.findLive("theme-chosen").orElseThrow().getUiTheme()).isEqualTo("WHITE");
        assertThat(settings.findBySettingKey(UiThemeSettingMigration.LEGACY_KEY)).isEmpty();
    }
}
