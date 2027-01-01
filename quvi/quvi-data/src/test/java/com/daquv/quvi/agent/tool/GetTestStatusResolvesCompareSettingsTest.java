package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.GlobalEvalSettings;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: refactor-safety — 케이스의 결과 비교 설정 여섯 가지가 모두 실린다. 케이스가 정한 값은 from=case 로, 정하지 않은
 *          값은 전역값과 함께 from=global 로 나온다.
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusResolvesCompareSettingsTest {

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    @Test
    void everyCompareSetting_comesFromTheCaseWhenSet_andFromGlobalOtherwise() throws Exception {
        List<EvalCase> cases = List.of(EvalCase.builder().id(101).versionId(1L).displayNo(1)
                .tolerance(0.01).ignoreRowOrder(false).codeLabelEquivalent(true).build());
        ReadEvalStatusHandler handler = new ReadEvalStatusHandler(
                evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                EvalCaseVersionFixtures.oneVersion(1L, cases), evalExecutionService, evalRunComparisonService);
        AgentState state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(7L);
        given(quviEvalCaseRepository.findByVersionIdWithToolLimits(1L)).willReturn(cases);
        given(evalExecutionService.globalEvalSettings(any(), any(), any())).willReturn(GlobalEvalSettings.builder()
                .tolerance(0.5).ignoreRowOrder(true).ignoreColumnOrder(true).allowExtraColumn(false)
                .allowWiderRange(true).codeLabelEquivalent(false).build());

        JsonNode root = JsonMappers.DEFAULT.readTree(
                whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(1)))));
        JsonNode compare = root.path("data").path("details").path(0).path("compare");

        assertThat(root.path("success").asBoolean()).as(root.toString()).isTrue();
        assertSetting(compare, "tolerance", "0.01", "case");
        assertSetting(compare, "ignoreRowOrder", "false", "case");
        assertSetting(compare, "ignoreColumnOrder", "true", "global");
        assertSetting(compare, "allowExtraColumn", "false", "global");
        assertSetting(compare, "allowWiderRange", "true", "global");
        assertSetting(compare, "codeLabelEquivalent", "true", "case");
    }

    private static void assertSetting(JsonNode compare, String key, String value, String from) {
        assertThat(compare.path(key).path("value").asText()).as(key + " in " + compare).isEqualTo(value);
        assertThat(compare.path(key).path("from").asText()).as(key + " in " + compare).isEqualTo(from);
    }
}
