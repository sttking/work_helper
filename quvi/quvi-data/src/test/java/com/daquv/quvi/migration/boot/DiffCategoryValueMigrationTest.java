package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;

/**
 * Purpose: invariant — Agent·custom context 의 diff category 값을 새 이름으로 바꾼 뒤에도 열린 PR 이 옛 값으로 고정해 둔
 * 선택은 새 entryKey 로 매칭된다(지문까지 다시 세어). 옮기는 것은 한 번이고 끝 표시 뒤에는 다시 읽지 않는다. 옮긴 뒤 코드는 새 값만
 * 알기 때문에, 옮기지 못하면 그 PR 의 선택은 미발견으로 떨어진다.
 *
 * Rule: DL-A2
 */
class DiffCategoryValueMigrationTest extends BaseIntegrationTest {

    private static final long PR = 9101L;

    @Autowired private DiffCategoryValueMigration migration;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(DiffCategoryValueMigration.MARKER_ID);
    }

    @Test
    void anOpenPrSelectionMadeWithTheOldValuesMatchesTheNewEntryKeys_once() {
        select("pipeline:node:SQL_AGENT");
        select("strategy_rule:rule1");
        select("rls:3:orders");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        String agent = DiffCategory.AGENT.getValue() + ":node:SQL_AGENT";
        String customContext = DiffCategory.CUSTOM_CONTEXT.getValue() + ":rule1";
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(stored());
        assertThat(matcher.contains(agent)).isTrue();
        assertThat(matcher.contains(customContext)).isTrue();
        assertThat(matcher.contains("rls:3:orders")).as("Access Rule keeps its old value").isTrue();
        assertThat(stored()).extracting(PrSelectedEntry::getEntryKey)
                .containsExactlyInAnyOrder(agent, customContext, "rls:3:orders");

        assertThat(startupCorrections.existsById(DiffCategoryValueMigration.MARKER_ID)).isTrue();
        select("pipeline:node:LATE");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
        assertThat(stored()).extracting(PrSelectedEntry::getEntryKey)
                .as("after the marker nothing is read again").contains("pipeline:node:LATE");
    }

    @Test
    void aKeyTruncatedWhenStoredIsLeftAlone() {
        // 저장 때 잘린 원문 — 지문은 잘리기 전 원문의 것이라 원문과 맞지 않는다
        String truncated = "pipeline:node:SQL_AGENT";
        prSelectedEntryRepository.saveAndFlush(PrSelectedEntry.builder().versionId(PR).entryKey(truncated)
                .entryKeyHash(PrSelectionMatcher.tokenOf(truncated + "-longer")).build());

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(stored()).extracting(PrSelectedEntry::getEntryKey).containsExactly(truncated);
    }

    private void select(String key) {
        prSelectedEntryRepository.saveAndFlush(PrSelectedEntry.builder().versionId(PR).entryKey(key)
                .entryKeyHash(PrSelectionMatcher.tokenOf(key)).build());
    }

    private List<PrSelectedEntry> stored() {
        return prSelectedEntryRepository.findAll().stream().filter(e -> e.getVersionId() == PR).toList();
    }
}
