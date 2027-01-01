package com.daquv.quvi.migration.boot;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.service.document.DocumentVersions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document Query 를 Version 축에 올린다 — version 이 없던 옛 문장을 그 Universe 의 active main 에 앉힌다. 행 id 와 ref 가
 * 그대로라 문장 본문(text_store)도, 이미 선 Document 의 좌표도 그대로 이어진다.
 *
 * <p>지난 main 커밋과 열린 Branch 에는 싣지 않는다 — 쓰던 배포가 없어 revert 로 돌아갈 옛 문장이 없다. active main 이 없는
 * Universe 의 옛 행은 그대로 두고, 그 Universe 에 첫 main 이 생기는 자리({@link LegacyVersionAxisAdoption})나 다음 기동이
 * 다시 본다.
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class DocumentQueryVersionAxisMigration implements ApplicationRunner {

    private final DocumentQueryRepository queryRepository;
    private final DocumentVersions versions;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        Set<Long> universeIds = new LinkedHashSet<>();
        for (DocumentQuery query : queryRepository.findByVersionIdIsNull()) {
            universeIds.add(query.getUniverseId());
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        // Universe 하나가 트랜잭션 하나다 — 한 Universe 의 이름 충돌이 다른 Universe 의 이동을 되돌리거나 기동을 막지 않는다.
        for (Long universeId : universeIds) {
            try {
                tx.executeWithoutResult(status -> migrateUniverse(universeId));
            } catch (RuntimeException e) {
                log.error("[document-query] version 축 이동 실패 — 다음 기동에 다시 시도한다: universeId={}", universeId, e);
            }
        }
    }

    /** 트랜잭션은 호출자가 연다. */
    public void migrateUniverse(Long universeId) {
        Long main = versions.activeMain(universeId).orElse(null);
        if (main == null) {
            return;
        }
        List<DocumentQuery> legacy = queryRepository.findByUniverseIdAndVersionIdIsNull(universeId);
        // main 에 같은 이름이 먼저 서 있으면 옮기는 순간 (universe, version, name) 유일 제약에 걸린다 — 그 Universe 는 사람이 정리할 때까지 둔다.
        Set<String> onMain = new HashSet<>();
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(main)) {
            onMain.add(query.getName());
        }
        for (DocumentQuery query : legacy) {
            if (onMain.contains(query.getName())) {
                log.warn("[document-query] active main 에 같은 이름이 있어 옛 문장을 옮기지 못했다: universeId={}, name={}",
                        universeId, query.getName());
                return;
            }
        }
        for (DocumentQuery query : legacy) {
            query.setVersionId(main);
            if (query.getRef() == null || query.getRef() == 0L) {
                query.setRef(query.getId());
            }
        }
        queryRepository.saveAllAndFlush(legacy);
        if (!legacy.isEmpty()) {
            log.info("[document-query] version 이 없던 문장 {}건을 active main 에 앉혔다: universeId={}", legacy.size(), universeId);
        }
    }
}
