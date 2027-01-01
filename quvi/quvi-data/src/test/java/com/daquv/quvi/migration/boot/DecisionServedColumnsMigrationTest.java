package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Training Example 의 운영 판정이 text_store 칸에서 예제 행의 컬럼으로 옮겨질 때, 배포에 저장돼 있던 값이 기동
 * 한 번으로 같은 뜻 그대로 컬럼에 서고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 새 코드가 먼저 쓴 컬럼 값은 덮이지 않는다.
 *
 * Rule: DL-A2
 */
class DecisionServedColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private DecisionServedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private DecisionExampleRepository exampleRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DecisionServedColumnsMigration.MARKER_ID);
    }

    @Test
    void aStoredPickMovesToTheRowsColumnsAndIsNotReadAgain() {
        Long id = example(null);
        served(id, "{\"head\":7,\"pick\":\"reword\",\"at\":\"2026-11-20T09:30:00\"}");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        DecisionExample moved = exampleRepository.findById(id).orElseThrow();
        assertThat(moved.getServedHeadId()).isEqualTo(7L);
        assertThat(moved.getServedPick()).isEqualTo("reword");
        assertThat(moved.getServedAt()).isEqualTo(LocalDateTime.of(2026, 11, 20, 9, 30));
        assertThat(startupCorrections.existsById(DecisionServedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnWrittenByNewCodeIsNotOverwritten() {
        Long id = example(9L);
        served(id, "{\"head\":7,\"pick\":\"reword\"}");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        DecisionExample kept = exampleRepository.findById(id).orElseThrow();
        assertThat(kept.getServedHeadId()).isEqualTo(9L);
        assertThat(kept.getServedPick()).isEqualTo("asis");
    }

    @Test
    void anUnreadableOrHeadlessValueIsNotMoved() {
        Long garbled = example(null);
        served(garbled, "{not json");
        Long headless = example(null);
        served(headless, "{\"pick\":\"reword\"}");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        assertThat(exampleRepository.findById(garbled).orElseThrow().getServedHeadId()).isNull();
        assertThat(exampleRepository.findById(headless).orElseThrow().getServedPick()).isNull();
    }

    private Long example(Long servedHead) {
        return exampleRepository.save(DecisionExample.builder()
                .universeId(1L)
                .nodeType(NodeType.LABEL_REVIEW)
                .itemName("served-migration-" + System.nanoTime())
                .source(DecisionExampleSource.MANUAL)
                .status(TrainingExampleStatus.USED)
                .servedHeadId(servedHead)
                .servedPick(servedHead == null ? null : "asis")
                .build()).getId();
    }

    private void served(Long id, String json) {
        textStoreService.write(TextStoreEntityType.DECISION_EXAMPLE, String.valueOf(id),
                DecisionServedColumnsMigration.SERVED_FIELD, json);
    }
}
