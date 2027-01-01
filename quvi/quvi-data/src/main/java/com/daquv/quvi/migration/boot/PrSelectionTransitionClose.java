package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * 지금의 선택 대조로는 merge 할 수 없는 선택을 든 열린 PR 을 취소한다 — 지문 없는 행(v2.6.0 이전)이나 소스 한정이 붙기 전
 * 형식의 semantic table·semantic column·Access Rule 키를 든 PR. 대조가 그 둘을 더는 넓혀 맞추지 않아, 두면 merge 때 미발견으로
 * 거부될 뿐이다. 취소는 제안자의 취소와 같다: branch 는 다시 편집할 수 있고, 제안자가 항목을 골라 다시 연다.
 *
 * <p>표시를 남기지 않는 이유: 지금 코드가 여는 PR 은 이런 행을 만들지 않으니 다음 기동은 열린 PR 의 선택만 읽고 아무것도 하지 않는다.
 */
@Slf4j
@Component
@Order(40)
public class PrSelectionTransitionClose implements ApplicationRunner {

    // 소스 한정 키는 "category:<universeSourceId>:..." — 소스는 언제나 있다(semantic table 의 universe_source_id 는 NOT NULL).
    private static final List<String> SOURCE_QUALIFIED_PREFIXES = List.of("table:", "column:", "rls:");
    private static final Pattern SOURCE_QUALIFIER = Pattern.compile("\\d+:.*", Pattern.DOTALL);

    private final LayerVersionRepository versionRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    public PrSelectionTransitionClose(LayerVersionRepository versionRepository,
                                      PrSelectedEntryRepository prSelectedEntryRepository,
                                      PlatformTransactionManager transactionManager) {
        this.versionRepository = versionRepository;
        this.prSelectedEntryRepository = prSelectedEntryRepository;
        this.transactionManager = transactionManager;
    }

    @Override
    public void run(ApplicationArguments args) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try {
            Set<Long> stale = tx.execute(s -> staleOpenPullRequests());
            int cancelled = 0;
            for (Long versionId : stale) {
                // 조건부 취소라 그사이 merge·닫힘·다른 instance 의 취소가 있었으면 0 이고 선택도 지우지 않는다.
                Boolean done = tx.execute(s -> {
                    if (versionRepository.cancelIfPrOpen(versionId, LocalDateTime.now()) == 0) {
                        return false;
                    }
                    prSelectedEntryRepository.deleteByVersionId(versionId);
                    return true;
                });
                if (Boolean.TRUE.equals(done)) {
                    cancelled++;
                    log.warn("[PrSelectionTransition] 옛 형식 선택을 든 PR 을 취소함 — branch versionId={}, 제안자가 다시 열어야 한다",
                            versionId);
                }
            }
            if (cancelled > 0) {
                log.info("[PrSelectionTransition] 완료 - cancelled={}", cancelled);
            }
        } catch (RuntimeException e) {
            // 다음 기동이 다시 훑는다. 그 사이 남은 PR 은 merge 때 미발견으로 거부된다 — 잘못 merge 되지는 않는다.
            log.warn("[PrSelectionTransition] 취소하지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    private Set<Long> staleOpenPullRequests() {
        List<PrSelectedEntry> rows = entityManager.createQuery(
                        "SELECT e FROM PrSelectedEntry e WHERE e.versionId IN "
                                + "(SELECT v.versionId FROM LayerVersion v WHERE v.status = :status)",
                        PrSelectedEntry.class)
                .setParameter("status", LayerVersionStatus.PR_OPEN)
                .getResultList();
        Set<Long> stale = new LinkedHashSet<>();
        for (PrSelectedEntry row : rows) {
            if (row.getEntryKeyHash() == null || lacksSourceQualifier(row.getEntryKey())) {
                stale.add(row.getVersionId());
            }
        }
        return stale;
    }

    // entryKey 는 500 바이트에서 잘린 라벨이지만 앞머리는 온전하다 — 판정은 앞머리만 읽는다.
    static boolean lacksSourceQualifier(String entryKey) {
        if (entryKey == null) {
            return false;
        }
        for (String prefix : SOURCE_QUALIFIED_PREFIXES) {
            if (entryKey.startsWith(prefix)) {
                return !SOURCE_QUALIFIER.matcher(entryKey.substring(prefix.length())).matches();
            }
        }
        return false;
    }
}
