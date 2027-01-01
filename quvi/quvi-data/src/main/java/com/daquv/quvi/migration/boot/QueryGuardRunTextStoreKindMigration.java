package com.daquv.quvi.migration.boot;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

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
 * Query Guard 주기 실행 기록의 text_store 종류 이름을 옛 {@code YAJA_PIPELINE_RUN} 에서 {@link TextStoreEntityType#QUERY_GUARD_RUN}
 * 으로 한 번 옮긴다 — 테이블 이름은 v3.3.0 changeset 이 옮겼다. 다 옮기면 끝났다는 표시를 남기고, 그 뒤 코드는 새 이름만 안다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 같은 칸이 두 이름에 다 있으면 새 이름의 것이 이긴다(새 코드가 나중에 쓴 값이다). 도중에
 * 실패하면 표시가 없어 다음 기동이 다시 옮긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueryGuardRunTextStoreKindMigration implements ApplicationRunner {

    static final String MARKER_ID = "query-guard-run-text-store-kind";
    // 옛 이름은 문자열로만 둔다 — enum 에서는 바꿨다.
    static final String FORMER_KIND = "YAJA_PIPELINE_RUN";

    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = move();
                startupCorrections.markDone(MARKER_ID);
                return rows;
            });
            log.info("[QueryGuardRunTextStoreKind] 완료 - rows={}", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다. 그 사이 옛 이름의 실행 오류 글·지표는 화면에 비어 보인다.
            log.warn("[QueryGuardRunTextStoreKind] 옮기지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private int move() {
        String kind = TextStoreEntityType.QUERY_GUARD_RUN.code();
        // entity_type 은 PK 의 일부라, 새 이름으로 이미 쓴 칸의 옛 조각을 두면 UPDATE 가 PK 에 부딪혀 이 보정이 기동마다 실패한다.
        List<Object[]> shadowed = entityManager.createNativeQuery(
                        "SELECT DISTINCT o.entity_id, o.field_name FROM quvi_text_store o WHERE o.entity_type = ?1"
                                + " AND EXISTS (SELECT 1 FROM quvi_text_store n WHERE n.entity_type = ?2"
                                + " AND n.entity_id = o.entity_id AND n.field_name = o.field_name)")
                .setParameter(1, FORMER_KIND).setParameter(2, kind).getResultList();
        for (Object[] row : shadowed) {
            textStoreRepository.deleteByEntityTypeAndEntityIdAndFieldName(FORMER_KIND, (String) row[0], (String) row[1]);
        }
        return entityManager.createNativeQuery("UPDATE quvi_text_store SET entity_type = ?1 WHERE entity_type = ?2")
                .setParameter(1, kind).setParameter(2, FORMER_KIND).executeUpdate();
    }
}
