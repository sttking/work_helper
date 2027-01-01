package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.GenerationInput;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — LLM 호출의 tool choice 가 text_store 칸에서 호출 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 값은 기동 한 번으로
 * 그 호출의 행에 서고 옛 칸은 사라지며, 새 코드가 먼저 쓴 값은 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 응답 형식은
 * text_store 에 남는 본문이라 건드리지 않는다.
 *
 * Rule: DL-A2
 */
class GenerationInputColumnsMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.GENERATION;

    @Autowired private GenerationInputColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private GenerationRepository generationRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(GenerationInputColumnsMigration.MARKER_ID);
    }

    @Test
    void storedToolChoiceLandsOnItsOwnCallsRowAndTheOldFieldGoes() {
        String id = newGeneration("gen-input-mig-1");
        String format = "{\"name\":\"answer\",\"schema\":{\"type\":\"object\"}}";
        old(id, GenerationInputColumnsMigration.TOOL_CHOICE_FIELD, "specific(ExecuteSql)");
        old(id, GenerationInput.FIELD_RESPONSE_FORMAT, format);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(generationRepository.findById(id).orElseThrow().getToolChoice()).isEqualTo("specific(ExecuteSql)");
        assertThat(textStoreService.read(TYPE, id, GenerationInputColumnsMigration.TOOL_CHOICE_FIELD)).isNull();
        assertThat(textStoreService.read(TYPE, id, GenerationInput.FIELD_RESPONSE_FORMAT))
                .as("응답 형식은 본문으로 text_store 에 남는다").isEqualTo(format);
        assertThat(startupCorrections.existsById(GenerationInputColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeWroteFirstIsKept() {
        String written = newGeneration("gen-input-mig-2");
        Generation row = generationRepository.findById(written).orElseThrow();
        row.setToolChoice("auto");
        generationRepository.saveAndFlush(row);
        old(written, GenerationInputColumnsMigration.TOOL_CHOICE_FIELD, "required");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(generationRepository.findById(written).orElseThrow().getToolChoice()).isEqualTo("auto");
    }

    @Test
    void aFinishedRunReadsNothing() {
        String late = newGeneration("gen-input-mig-3");

        migration.run(null);
        old(late, GenerationInputColumnsMigration.TOOL_CHOICE_FIELD, "required");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(generationRepository.findById(late).orElseThrow().getToolChoice()).isNull();
        assertThat(textStoreService.read(TYPE, late, GenerationInputColumnsMigration.TOOL_CHOICE_FIELD)).isEqualTo("required");
    }

    private String newGeneration(String id) {
        generationRepository.saveAndFlush(Generation.builder().id(id).generationStart(LocalDateTime.now()).build());
        return id;
    }

    private void old(String id, String field, String value) {
        textStoreService.write(TYPE, id, field, value);
    }
}
