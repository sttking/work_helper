package com.daquv.quvi.migration.boot;

import com.daquv.quvi.chat.entity.ChatUserSetting;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.user.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * chat 사용자 설정에 있던 다크 모드 값({@code theme})을 사용자 행의 {@code ui_theme} 로 한 번 옮기고 그 설정 행을
 * 지운다. 지운 뒤에는 읽을 행이 없으므로 매 기동 돌아도 된다.
 *
 * <p>설정 행은 옮기지 못한 것도 지운다(사람이 없거나 값이 둘 밖이거나) — 남기면 저장소가 다시 둘이 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public class UiThemeSettingMigration implements ApplicationRunner {

    static final String LEGACY_KEY = "theme";

    private final ChatUserSettingRepository chatUserSettingRepository;
    private final UserRepository userRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> migrate());
        } catch (RuntimeException e) {
            // 설정 행이 남으니 다음 기동이 다시 시도한다 — 그 사이 그 사람들은 밝은 화면으로 뜬다.
            log.warn("[UiThemeSetting] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 사용자 행과 설정 행 삭제가 함께 되돌려져야 한다. */
    public void migrate() {
        List<ChatUserSetting> legacy = chatUserSettingRepository.findBySettingKey(LEGACY_KEY);
        if (legacy.isEmpty()) {
            return;
        }
        int carried = 0;
        for (ChatUserSetting row : legacy) {
            if (!UserService.UI_THEMES.contains(row.getSettingValue())) {
                continue;
            }
            // 사용자 행에 이미 값이 있으면 그것이 새 저장소에서 고른 값이다 — 옛 값으로 덮지 않는다.
            carried += userRepository.findLive(row.getUserId())
                    .filter(user -> user.getUiTheme() == null)
                    .map(user -> {
                        user.chooseUiTheme(row.getSettingValue());
                        return 1;
                    })
                    .orElse(0);
        }
        chatUserSettingRepository.deleteAll(legacy);
        log.info("[UiThemeSetting] chat 설정 {}행 정리, 사용자 행에 {}건 옮김", legacy.size(), carried);
    }
}
