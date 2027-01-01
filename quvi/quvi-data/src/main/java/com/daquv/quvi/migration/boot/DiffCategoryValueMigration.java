package com.daquv.quvi.migration.boot;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Agent·custom context 의 version diff category 값을 옛 이름({@code pipeline}·{@code strategy_rule})에서 새 이름으로 바꾼 것을
 * 열린 PR 이 고정해 둔 선택(entryKey 접두와 그 지문)에 옮긴다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옮긴 뒤
 * 코드는 새 값만 안다. Access Rule 의 {@code rls} 는 옮기지 않는다 — 옛 이름을 wire 에 남기기로 한 값이다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 끝 표시 뒤 그 instance 가 옛 접두로 저장한 선택이 남아 그 PR 의 merge 가 미발견으로
 * 거부된다. 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(35)
@RequiredArgsConstructor
public class DiffCategoryValueMigration implements ApplicationRunner {

    static final String MARKER_ID = "diff-category-values";
    static final String FORMER_AGENT = "pipeline";
    static final String FORMER_CUSTOM_CONTEXT = "strategy_rule";

    private static final List<String[]> PREFIXES = List.of(
            new String[] {FORMER_AGENT + ":", DiffCategory.AGENT.getValue() + ":"},
            new String[] {FORMER_CUSTOM_CONTEXT + ":", DiffCategory.CUSTOM_CONTEXT.getValue() + ":"});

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
            Integer rows = new TransactionTemplate(transactionManager).execute(status -> migrate());
            if (rows != null && rows > 0) {
                log.info("[DiffCategoryValue] 열린 PR 의 선택 {}건을 새 category 값으로 옮김", rows);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다. 그 사이 옛 접두의 선택을 든 PR 은 merge 때 미발견으로 거부된다 — 잘못 merge 되지는 않는다.
            log.warn("[DiffCategoryValue] 옮기지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (String[] p : PREFIXES) {
            moved += moveEntryKeys(p[0], p[1]);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    // 지문은 PrSelectionMatcher 의 것을 그대로 쓴다 — 다르면 옮긴 선택이 조용히 매칭에 실패한다. 500 바이트에서 잘려 저장된 원문은
    // 지문이 잘리기 전 원문의 것이라 새 지문을 셀 수 없어 옮기지 않는다(그 PR 의 그 선택은 미발견으로 보고된다).
    @SuppressWarnings("unchecked")
    private int moveEntryKeys(String from, String to) {
        int moved = 0;
        // LIKE 의 '_' 는 아무 한 글자와 맞는다 — 고르는 것은 아래 startsWith 다.
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT entry_id, entry_key, entry_key_hash FROM quvi_pr_selected_entry WHERE entry_key LIKE ?1")
                .setParameter(1, from + "%").getResultList();
        for (Object[] row : rows) {
            String key = (String) row[1];
            String hash = (String) row[2];
            if (key == null || !key.startsWith(from)
                    || hash != null && !hash.equals(PrSelectionMatcher.tokenOf(key))) {
                continue;
            }
            String next = to + key.substring(from.length());
            moved += entityManager.createNativeQuery(
                            "UPDATE quvi_pr_selected_entry SET entry_key = ?1, entry_key_hash = ?2 WHERE entry_id = ?3")
                    .setParameter(1, next).setParameter(2, hash == null ? null : PrSelectionMatcher.tokenOf(next))
                    .setParameter(3, ((Number) row[0]).longValue()).executeUpdate();
        }
        return moved;
    }
}
