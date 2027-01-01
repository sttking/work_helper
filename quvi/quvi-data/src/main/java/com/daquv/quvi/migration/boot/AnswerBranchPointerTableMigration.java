package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AnswerBranchPointerRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 사람의 답을 agent 가 고쳐 온 Branch 를 text_store(SURVEY, {@code "{universeId}:{userId}"}, "branch") 칸에서 Universe·사람
 * 마다의 행으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 읽을 수 없던 칸은 옛 코드도 없는 것으로 읽었으므로
 * 옮기지 않고 지운다. {@code "{universeId}"} 칸(옛 Survey 설정)은 이 변환의 것이 아니다 — 해체가 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnswerBranchPointerTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "answer-branch-pointer-table";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "branch";

    private final TextStoreService textStoreService;
    private final AnswerBranchPointerRepository pointerRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[AnswerBranchPointerTable] 답 Branch 기억 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 사람은 다음 답에서 Branch 를 새로 판다.
            log.error("[AnswerBranchPointerTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.SURVEY, LEGACY_FIELD).entrySet()) {
            String key = e.getKey();
            int colon = key.indexOf(':');
            Long universeId = colon < 0 ? null : parseLong(key.substring(0, colon));
            String userId = colon < 0 ? null : key.substring(colon + 1);
            Long versionId = parseLong(e.getValue());
            if (universeId != null && !userId.isEmpty() && versionId != null
                    && pointerRepository.findByUniverseIdAndUserId(universeId, userId).isEmpty()) {
                pointerRepository.insert(universeId, userId, versionId);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.SURVEY, key, LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
