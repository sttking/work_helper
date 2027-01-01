package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.VersionItemLatestRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Resources Version·Users Version 에서 항목마다의 마지막 건 표시를 text_store({@code i-<항목 key 의 sha256>}, "body") 칸에서
 * {@code quvi_version_item_latest} 의 행으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 이름이 더 큰 건을 가리키는 쪽이 남는다 — 마지막 건은 이름이 가장 큰 건이다. 사슬의 건(본문)은 그대로다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VersionItemLatestTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "version-item-latest-table";

    // 옛 text_store 칸의 entityId 머리와 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_PREFIX = "i-";
    static final String LEGACY_FIELD = "body";

    // 사슬 이름은 VersionChain 의 이름이다 — 저장된 값이라 바꾸지 않는다.
    private static final Map<String, TextStoreEntityType> CHAINS = Map.of(
            "RESOURCES", TextStoreEntityType.RESOURCES_VERSION,
            "USERS", TextStoreEntityType.USERS_VERSION);

    private final TextStoreService textStoreService;
    private final VersionItemLatestRepository latestRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[VersionItemLatestTable] 마지막 건 표시 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 항목은 기록이 없는 항목처럼 재인다.
            log.error("[VersionItemLatestTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, TextStoreEntityType> chain : CHAINS.entrySet()) {
            List<String> ids = textStoreService.listEntityIdsByPrefix(chain.getValue(), LEGACY_PREFIX);
            if (ids.isEmpty()) continue;
            for (Map.Entry<String, String> e : textStoreService.readBatch(chain.getValue(), ids, LEGACY_FIELD).entrySet()) {
                String hash = e.getKey().substring(LEGACY_PREFIX.length());
                String entryId = e.getValue() == null ? null : e.getValue().strip();
                if (hash.isEmpty() || entryId == null || entryId.isEmpty()) continue;
                if (latestRepository.advance(chain.getKey(), hash, entryId) > 0) {
                    moved++;
                } else if (!latestRepository.existsByVersionChainAndItemHash(chain.getKey(), hash)) {
                    latestRepository.insert(chain.getKey(), hash, entryId);
                    moved++;
                }
            }
            textStoreService.deleteByEntityIds(chain.getValue(), ids);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }
}
