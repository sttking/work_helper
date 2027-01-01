package com.daquv.quviagent.store;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.words.Words;

/**
 * 앱이 옛 이름으로 지어 둔 기본 채팅의 제목을 지금 이름으로 바꾼다. 끈 사람의 것도 바꾼다 — 끄면 제목이 목록에 보인다.
 *
 * <p>불변식: 기본 채팅으로 적힌 대화의, 앱이 지은 제목 그대로인 것만 바꾼다. 사람이 지은 제목은 그대로다.
 */
@Slf4j
@Component
class DefaultChatTitles implements ApplicationRunner {

    private final QuringSessionRepository sessions;
    private final TransactionTemplate tx;

    DefaultChatTitles(QuringSessionRepository sessions, PlatformTransactionManager transactionManager) {
        this.sessions = sessions;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            tx.executeWithoutResult(status -> {
                sessions.retitleDefaultChats("기본 채팅", Words.in("ko", "chat.default"));
                sessions.retitleDefaultChats("Default chat", Words.in("en", "chat.default"));
            });
        } catch (DataAccessException e) {
            // 제목 때문에 기동을 막지 않는다 — 다음 기동에 다시 본다.
            log.warn("[default-chat] the earlier titles could not be changed; it tries again at the next start: {}",
                    e.getClass().getSimpleName());
        }
    }
}
