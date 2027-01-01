package com.daquv.quvi.migration.boot;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QuviBotBranchPointerRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 콘솔 agent 채널의 Branch 포인터를 text_store(QUVIBOT_SESSION, {@code quvibot:<userId>:<universeId>})의 두 칸에서 사람·Universe
 * 마다의 행으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 시각이 없는 옛 포인터는 옛 코드도 만료로 읽었으므로
 * 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuviBotBranchPointerTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "quvibot-branch-pointer-table";

    // 옛 text_store 칸의 entityId 접두와 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_KEY_PREFIX = "quvibot:";
    static final String LEGACY_BRANCH_FIELD = "activeBranch";
    static final String LEGACY_TOUCHED_AT_FIELD = "activeBranchAt";

    private final TextStoreService textStoreService;
    private final QuviBotBranchPointerRepository pointerRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[QuviBotBranchPointerTable] Branch 포인터 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 사람은 main 에서 다시 고른다.
            log.error("[QuviBotBranchPointerTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (String key : textStoreService.listEntityIdsByPrefix(TextStoreEntityType.QUVIBOT_SESSION, LEGACY_KEY_PREFIX)) {
            if (!QuviBotSessionStore.isChannelPointerKey(key)) {
                continue;
            }
            int last = key.lastIndexOf(':');
            String userId = key.substring(LEGACY_KEY_PREFIX.length(), last);
            Long universeId = parseLong(key.substring(last + 1));
            Long versionId = parseLong(
                    textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, key, LEGACY_BRANCH_FIELD));
            Long touchedAtMillis = parseLong(
                    textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, key, LEGACY_TOUCHED_AT_FIELD));
            if (universeId != null && versionId != null && touchedAtMillis != null
                    && pointerRepository.findByUserIdAndUniverseId(userId, universeId).isEmpty()) {
                // 옛 칸은 epoch millis, 행은 entity 의 LocalDateTime 이 읽고 쓰이는 시계(JVM 기본 존)의 벽시계 시각이다.
                LocalDateTime touchedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(touchedAtMillis), ZoneId.systemDefault());
                pointerRepository.insert(userId, universeId, versionId, touchedAt);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.QUVIBOT_SESSION, key, LEGACY_BRANCH_FIELD);
            textStoreService.deleteByField(TextStoreEntityType.QUVIBOT_SESSION, key, LEGACY_TOUCHED_AT_FIELD);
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
