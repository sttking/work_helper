package com.daquv.quvi.migration.boot;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 걷어낸 Drift 무시의 칸(SL_DRIFT_WATCH 의 "ignored")을 한 번 지운다. 무시한 표시는 감지 결과(state)에 OPEN 으로 남아 있어,
 * 이 칸이 사라지면 다음 화면부터 열린 Drift 로 다시 보인다 — 감춘 채 지우지 않고 다시 연다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RetiredDriftIgnorePurge implements ApplicationRunner {

    static final String MARKER = "retired-drift-ignored";
    static final String FIELD = "ignored";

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
                int rows = textStoreRepository.deleteByEntityTypeAndFieldName(TextStoreEntityType.SL_DRIFT_WATCH.code(), FIELD);
                startupCorrections.markDone(MARKER);
                return rows;
            });
            log.info("[RetiredDriftIgnore] 걷어낸 Drift 무시 칸 {}행을 지움 — 무시했던 Drift 는 다시 열린다", removed);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 남은 칸은 읽는 이가 없을 뿐 해는 없다.
            log.warn("[RetiredDriftIgnore] 지우지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }
}
