package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Eval Case 의 원 발화는 Version diff 에 줄로 오르지 않지만 Branch 사본과 merge 에는 질문을
 * 따라간다. 원 발화만 다른 두 version 은 diff 에 아무 항목도 내지 않고, 질문이 바뀐 merge 는 새 질문의 원 발화를
 * 함께 옮긴다.
 */
class SourceUtteranceStaysOutOfTheDiffTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String UTTERANCE = "그 다음달은?";

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private TextStoreService textStoreService;

    @Test
    void anUtteranceOnlyDifferenceIsNotADiffEntry() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion main = mainWithRegisteredCase(universeId);
        LayerVersion fork = versionService.createBranchForUniverse(universeId, "fork", "b", "tester");

        assertThat(utteranceOf(universeId, fork.getVersionId())).as("사본은 원 발화를 든다").isEqualTo(UTTERANCE);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(idOf(universeId, fork.getVersionId())),
                EvalCrudService.FIELD_SOURCE_UTTERANCE, "다른 발화");

        assertThat(versionService.diffVersions(main.getVersionId(), fork.getVersionId()).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.EVAL_CASE);
    }

    @Test
    void mergingAChangedQuestionCarriesItsUtterance() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion main = mainWithRegisteredCase(universeId);
        LayerVersion fix = versionService.createBranchForUniverse(universeId, "fix", "b", "tester");
        evalCrudService.updateEvalCase(idOf(universeId, fix.getVersionId()), caseOf("4월 잔액 알려줘", "SELECT 2"));
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(idOf(universeId, fix.getVersionId())),
                EvalCrudService.FIELD_SOURCE_UTTERANCE, "그 다음은?");

        List<DiffEntry> entries = versionService.diffVersions(main.getVersionId(), fix.getVersionId()).getEntries()
                .stream().filter(e -> e.getCategory() == DiffCategory.EVAL_CASE).toList();
        assertThat(entries).singleElement().satisfies(e ->
                assertThat(e.getChanges()).extracting(FieldChange::getField)
                        .contains("inputQuestion", "goldSql")
                        .doesNotContain(EvalCrudService.FIELD_SOURCE_UTTERANCE));

        LayerVersion newMain = mergeService.merge("tester", fix.getVersionId());

        assertThat(utteranceOf(universeId, newMain.getVersionId())).isEqualTo("그 다음은?");
    }

    private LayerVersion mainWithRegisteredCase(Long universeId) {
        LayerVersion seed = versionService.createBranchForUniverse(universeId, "seed", "b", "tester");
        EvalCaseRequest registered = caseOf("3월 잔액 알려줘", "SELECT 1");
        registered.setSourceUtterance(UTTERANCE);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(), List.of(registered)));
        return mergeService.merge("tester", seed.getVersionId());
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private Integer idOf(Long universeId, Long versionId) {
        return evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().get(0).getId();
    }

    private String utteranceOf(Long universeId, Long versionId) {
        return textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(idOf(universeId, versionId)),
                EvalCrudService.FIELD_SOURCE_UTTERANCE);
    }
}
