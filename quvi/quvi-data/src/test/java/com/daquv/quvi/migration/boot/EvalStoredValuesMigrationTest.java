package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;

/**
 * Purpose: invariant — Agent Test 시절의 이름으로 저장된 값(text_store 종류 이름, Workflow 진입 유형 AGENT_TEST, 열린 PR 이 고정한
 * 선택의 entryKey 접두 test_case:)은 기동 보정이 한 번 Eval 이름으로 옮기고, 그 뒤 코드는 새 이름으로만 읽는다. Eval Case 의 질문 글은
 * 조각이 여럿이어도 새 종류로 읽히고, 같은 칸을 새 종류로 이미 썼으면 그 값이 남는다.
 *
 * Rule: DL-A2, TI-A104
 */
class EvalStoredValuesMigrationTest extends BaseIntegrationTest {

    private static final long PR = 9102L;

    @Autowired private EvalStoredValuesMigration migration;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void forgetEarlierRun() {
        startupCorrections.deleteById(EvalStoredValuesMigration.MARKER_ID);
    }

    @Test
    void everyFormerTextStoreKindIsReadUnderItsNewKind() {
        piece("SQL_TEST", "5", "inputQuestion", 0, "지역별 매출");
        piece("SQL_TEST", "5", "inputQuestion", 1, " 합계는?");
        piece("TEST_RUN", "9", "eval_settings", 0, "{}");
        piece("TEST_RUN_RESULT", "11", "result", 0, "r");
        piece("TEST_RUN_RESULT_TOOL_CALL_STEP", "11:0:0", "args", 0, "a");
        piece("TEST_PROFILE", "1", "profile-a", 0, "{\"attributes\":{}}");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, "5", "inputQuestion"))
                .isEqualTo("지역별 매출 합계는?");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN, "9", "eval_settings")).isEqualTo("{}");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT, "11", "result")).isEqualTo("r");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP, "11:0:0", "args"))
                .isEqualTo("a");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_PROFILE, "1", "profile-a"))
                .isEqualTo("{\"attributes\":{}}");
        assertThat(textStoreRepository.findAll()).extracting(TextStore::getEntityType)
                .doesNotContain("SQL_TEST", "TEST_RUN", "TEST_RUN_RESULT", "TEST_RUN_RESULT_TOOL_CALL_STEP",
                        "TEST_PROFILE");
        assertThat(startupCorrections.existsById(EvalStoredValuesMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFieldAlreadyWrittenUnderTheNewKindKeepsItsValue() {
        piece("SQL_TEST", "6", "goldSql", 0, "SELECT 1");
        textStoreService.write(TextStoreEntityType.EVAL_CASE, "6", "goldSql", "SELECT 2");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, "6", "goldSql")).isEqualTo("SELECT 2");
    }

    @Test
    void anEvalTurnKeepsItsEntryTypeUnderTheNewName_andOtherTypesAreLeftAlone() {
        workflow("wf-eval-old", "AGENT_TEST");
        workflow("wf-bot-test", WorkflowType.BOT_TEST);
        workflow("wf-nl2sql", WorkflowType.NL2SQL);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(typeOf("wf-eval-old")).isEqualTo(WorkflowType.EVAL);
        assertThat(typeOf("wf-bot-test")).as("BOT_TEST labels the old console conversation records and stays").isEqualTo("BOT_TEST");
        assertThat(typeOf("wf-nl2sql")).isEqualTo(WorkflowType.NL2SQL);
    }

    @Test
    void anOpenPrSelectionMadeWithTheOldPrefixMatchesTheNewEntryKey_once() {
        select("test_case:k-1");
        select("agent:node:SQL_AGENT");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        String evalCase = DiffCategory.EVAL_CASE.getValue() + ":k-1";
        List<PrSelectedEntry> stored = prSelectedEntryRepository.findAll().stream()
                .filter(e -> e.getVersionId() == PR).toList();
        assertThat(stored).extracting(PrSelectedEntry::getEntryKey)
                .containsExactlyInAnyOrder(evalCase, "agent:node:SQL_AGENT");
        assertThat(PrSelectionMatcher.ofStored(stored).contains(evalCase)).isTrue();

        select("test_case:late");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
        assertThat(prSelectedEntryRepository.findAll()).extracting(PrSelectedEntry::getEntryKey)
                .as("after the marker nothing is read again").contains("test_case:late");
    }

    private void piece(String kind, String entityId, String field, int seq, String content) {
        textStoreRepository.saveAndFlush(TextStore.builder().entityType(kind).entityId(entityId).fieldName(field)
                .seq(seq).content(content).build());
    }

    private void workflow(String id, String type) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(id).userId("u-eval").workflowType(type)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed).build());
    }

    private String typeOf(String id) {
        return workflowRepository.findByWorkflowId(id).orElseThrow().getWorkflowType();
    }

    private void select(String key) {
        prSelectedEntryRepository.saveAndFlush(PrSelectedEntry.builder().versionId(PR).entryKey(key)
                .entryKeyHash(PrSelectionMatcher.tokenOf(key)).build());
    }
}
