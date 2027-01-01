package com.daquv.quvi.migration.boot;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * seed 맞추기의 Universe 마다 지문이 text_store(CONTEXT_SCOPE, {@value #LEGACY_FIELD})에서 {@code quvi_universe.seed_boot_stamp}
 * 로 옮겨 가며 남은 옛 칸을 한 번 지운다. 다 지우면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>옛 값은 옮기지 않는다 — 지문에는 맞추기 코드(SeedLoader 의 class 파일)가 들어 있고 이 칸을 옮긴 릴리스가 그 코드를 바꿨으므로, 옛
 * 값은 새 코드가 만드는 지문과 맞을 수 없다. 그래서 이 릴리스의 첫 기동은 모든 Universe 를 한 번 맞춘다(옮겨도 같다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeedBootStampColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "seed-boot-stamp-column";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "seedBootStamp";

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 Universe id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.CONTEXT_SCOPE;

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int dropped = migrate();
            if (dropped > 0) {
                log.info("[SeedBootStampColumn] Universe {}개의 옛 seed 맞추기 지문 칸을 지움", dropped);
            }
        } catch (RuntimeException e) {
            log.error("[SeedBootStampColumn] 지우지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 지운 칸 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int dropped = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, LEGACY_FIELD, after, PAGE);
            if (ids.isEmpty()) {
                break;
            }
            tx.executeWithoutResult(s -> ids.forEach(id -> textStoreService.deleteByField(TYPE, id, LEGACY_FIELD)));
            dropped += ids.size();
            after = ids.get(ids.size() - 1);
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return dropped;
    }
}
