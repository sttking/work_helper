package com.daquv.quvi.migration.boot;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.util.LikePatterns;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Suggestion 의 옛 반영 중 표시 칸(SUGGESTION 의 {@code <출처>_APPLYING_<번호>})을 한 번 지운다. 반영 중인지는 {@code quvi_lease} 만
 * 가르고, 남은 칸은 반영하던 JVM 이 죽어 거두지 못한 것뿐이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SuggestionApplyingMarkPurge implements ApplicationRunner {

    static final String MARKER = "suggestion-applying-mark";
    // 옛 칸의 fieldName 가운데 — 배포에 저장된 키라 바꾸지 않는다.
    static final String INFIX = "_APPLYING_";

    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER)) {
            return;
        }
        try {
            Integer removed = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = 0;
                for (Suggestion.Source source : Suggestion.Source.values()) {
                    rows += textStoreRepository.deleteByEntityTypeAndFieldNamePrefix(TextStoreEntityType.SUGGESTION.code(),
                            LikePatterns.keyPrefix(source.name() + INFIX));
                }
                startupCorrections.markDone(MARKER);
                return rows;
            });
            log.info("[SuggestionApplyingMark] 옛 반영 중 표시 칸 {}행을 지움", removed);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 남은 칸은 읽는 이가 없을 뿐 해는 없다.
            log.warn("[SuggestionApplyingMark] 지우지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }
}
