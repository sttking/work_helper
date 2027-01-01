package com.daquv.quvi.migration.boot;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * semantic table 의 Unverified 표시를 text_store(GRAPH_TABLE) 칸에서 그 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝 표시를 남기고 그
 * 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — semantic table 을 지울 때 함께 지워진다.
 *
 * <p>옛 칸은 <b>있는 것</b>이 표시였다 — 내용은 보지 않는다. 주인 행이 없는 칸은 옮기지 않는다.
 *
 * <p>함정: 옛 GRAPH_MODEL 칸을 GRAPH_TABLE 로 고치는 {@link SemanticTableStoredKeyMigration} 뒤에 돌아야 한다 — {@code @Order} 를
 * 달지 않아 순서가 정해진 기동 보정들보다 늦게 돈다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 표시가 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnverifiedColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "semantic-table-unverified-column";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String UNVERIFIED_FIELD = "unverified";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final SemanticTableRepository tableRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[UnverifiedColumn] Unverified 표시 {}개를 semantic table 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[UnverifiedColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        for (String key : textStoreService.readAllByField(TextStoreEntityType.GRAPH_TABLE, UNVERIFIED_FIELD).keySet()) {
            SemanticTable.PK pk = parse(key);
            if (pk == null) continue;
            moved += tableRepository.findById(pk)
                    .filter(row -> !row.isUnverified())
                    .map(row -> {
                        row.markUnverified();
                        tableRepository.save(row);
                        return 1;
                    }).orElse(0);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    // 옛 칸의 entityId 는 "{versionId}:{tableId}" 다.
    private static SemanticTable.PK parse(String key) {
        int colon = key == null ? -1 : key.indexOf(':');
        if (colon < 0) return null;
        try {
            return new SemanticTable.PK(Long.valueOf(key.substring(colon + 1).strip()),
                    Long.valueOf(key.substring(0, colon).strip()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
