package com.daquv.quvi.migration.boot;

import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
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
 * chat 사용자 설정에 남은, 화면 안 상태가 된 키(chat·workspace 가 열려 있는가)의 행을 지운다. 지운 뒤에는 지울 행이
 * 없으므로 매 기동 돌아도 된다. 키 이름은 문자열로만 둔다 — 받는 키 목록에서는 걷어냈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public class RetiredChatSettingPurge implements ApplicationRunner {

    static final List<String> RETIRED_KEYS = List.of("chat_open", "workspace_open");

    private final ChatUserSettingRepository chatUserSettingRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> purge());
        } catch (RuntimeException e) {
            // 행이 남으니 다음 기동이 다시 시도한다 — 그 사이 남은 행은 읽는 이가 없을 뿐 해는 없다.
            log.warn("[RetiredChatSetting] 지우지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    /** 트랜잭션은 호출자가 연다. */
    public void purge() {
        int removed = chatUserSettingRepository.deleteBySettingKeyIn(RETIRED_KEYS);
        if (removed > 0) {
            log.info("[RetiredChatSetting] 화면 안 상태가 된 chat 설정 {}행을 지움", removed);
        }
    }
}
