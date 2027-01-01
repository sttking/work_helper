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
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 분석 의도가 둘로 줄기 전에 저장된 값은 기동 한 번으로 모두 {@code analysis} 가 되고(turn 의 판정, 예제의
 * 정답·참고 판정·운영 판정), 지금의 값과 다른 node 의 값은 그대로이며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class AnalysisIntentTwoWayMigrationTest extends BaseIntegrationTest {

    @Autowired private AnalysisIntentTwoWayMigration migration;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private DecisionExampleRepository exampleRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(AnalysisIntentTwoWayMigration.MARKER_ID);
    }

    @Test
    void everyRetiredKindBecomesAnalysisAndTheCurrentValuesStay() {
        for (String kind : AnalysisIntentTwoWayMigration.RETIRED) {
            turn("wf-two-way-" + kind, kind);
        }
        turn("wf-two-way-plain", AnalysisIntentDecision.NOT_ANALYSIS);
        turn("wf-two-way-unjudged", null);

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        for (String kind : AnalysisIntentTwoWayMigration.RETIRED) {
            assertThat(intentOf("wf-two-way-" + kind)).as(kind).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        }
        assertThat(intentOf("wf-two-way-plain")).isEqualTo(AnalysisIntentDecision.NOT_ANALYSIS);
        assertThat(intentOf("wf-two-way-unjudged")).isNull();
        assertThat(startupCorrections.existsById(AnalysisIntentTwoWayMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anExampleKeepsNothingOfTheRetiredKindsAndAnotherNodesExampleIsLeftAlone() {
        Long mine = example(NodeType.ANALYSIS_INTENT, "trend", "cause", "effect");
        Long current = example(NodeType.ANALYSIS_INTENT, AnalysisIntentDecision.NOT_ANALYSIS, null, null);
        // 다른 node 의 선택지가 우연히 옛 이름과 같아도 건드리지 않는다
        Long another = example(NodeType.LABEL_REVIEW, "other", "other", "other");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        DecisionExample changed = exampleRepository.findById(mine).orElseThrow();
        assertThat(changed.getAnswer()).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        assertThat(changed.getReferenceAnswer()).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        assertThat(changed.getServedPick()).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        DecisionExample kept = exampleRepository.findById(current).orElseThrow();
        assertThat(kept.getAnswer()).isEqualTo(AnalysisIntentDecision.NOT_ANALYSIS);
        assertThat(kept.getReferenceAnswer()).isNull();
        DecisionExample untouched = exampleRepository.findById(another).orElseThrow();
        assertThat(untouched.getAnswer()).isEqualTo("other");
        assertThat(untouched.getServedPick()).isEqualTo("other");
    }

    @Test
    void aStoredValueReadsAsTheCurrentChoiceItBecame() {
        assertThat(AnalysisIntentTwoWayMigration.current(" trend\n")).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        assertThat(AnalysisIntentTwoWayMigration.current(AnalysisIntentDecision.NOT_ANALYSIS))
                .isEqualTo(AnalysisIntentDecision.NOT_ANALYSIS);
        assertThat(AnalysisIntentTwoWayMigration.current("causal")).isNull();
        assertThat(AnalysisIntentTwoWayMigration.current(null)).isNull();
    }

    private String intentOf(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow().getAnalysisIntent();
    }

    private void turn(String workflowId, String intent) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowType(WorkflowType.NL2SQL).workflowStatus(WorkflowStatus.completed)
                .workflowStart(LocalDateTime.now()).analysisIntent(intent).build());
    }

    private Long example(NodeType node, String answer, String reference, String served) {
        return exampleRepository.save(DecisionExample.builder().universeId(1L).nodeType(node)
                .itemName("item-" + System.nanoTime()).source(DecisionExampleSource.MANUAL)
                .status(TrainingExampleStatus.USED).answer(answer).referenceAnswer(reference)
                .servedPick(served).build()).getId();
    }
}
