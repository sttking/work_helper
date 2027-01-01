package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.ToolHistoryEntry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>그 turn 이 무엇을 하려 했는지는 turn 이 끝난 뒤에도 읽히고, 무엇을
 * 받았는지는 남지 않는다.</b> 저작 시점에 과정 문장의 질문을 세우려면 그 문장 앞의 의도가
 * 필요한데, 지금까지 그 기록은 agent state 안에서만 살다 turn 과 함께 사라졌다.
 *
 * <p>결과 값({@code toolResponse})을 빼는 것은 양 때문만이 아니다 — 질문은 데이터가 아니라
 * 의도에서 나와야 하고, 결과를 남겨 두면 질문이 그 시점 데이터에 못 박힌다.
 */
class ToolHistoryOutlivesTheTurnTest extends BaseIntegrationTest {

    @Autowired
    private Nl2sqlResultStorageService storageService;

    @Test
    void theIntentSurvivesTheTurn_butTheAnswerItGotDoesNot() {
        String workflowId = "wf-tool-history";
        save(workflowId, List.of(
                new ToolHistoryEntry("영업 매출을 먼저 적재한다", "{\"tool\":\"executeSql\"}", "12 rows"),
                new ToolHistoryEntry("적재한 것과 인사 인원을 조인한다", "{\"tool\":\"executeSql\"}", "3 rows")));

        List<ToolHistoryEntry> read = storageService.readToolHistory(workflowId);

        assertThat(read).hasSize(2);
        assertThat(read.get(0).getReasoning()).isEqualTo("영업 매출을 먼저 적재한다");
        assertThat(read.get(1).getToolCall()).contains("executeSql");
        assertThat(read).allSatisfy(entry -> assertThat(entry.getToolResponse()).isNull());
    }

    @Test
    void aTurnWithoutToolCallsLeavesNothingBehind() {
        String workflowId = "wf-tool-history-empty";
        save(workflowId, List.of());

        assertThat(storageService.readToolHistory(workflowId)).isEmpty();
    }

    @Test
    void resultsFromBeforeThisFieldExistedReadAsEmpty_notAsAnError() {
        String workflowId = "wf-tool-history-legacy";
        save(workflowId, null);

        assertThat(storageService.readToolHistory(workflowId)).isEmpty();
    }

    /**
     * 상한을 넘으면 오래된 쪽의 의도부터 버린다 — 뒤 문장일수록 바로 앞의 의도가 더 필요하다.
     * 호출 자체는 전부 남아야 한다: 몇 번을 무엇으로 불렀는지가 없으면 문장과 짝이 안 맞는다.
     */
    @Test
    void whenTooLarge_theOldestIntentIsDropped_beforeAnyCallIs() {
        String workflowId = "wf-tool-history-huge";
        String longReasoning = "가".repeat(2000);
        List<ToolHistoryEntry> entries = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            entries.add(new ToolHistoryEntry(longReasoning, "{\"tool\":\"executeSql\",\"n\":" + i + "}", null));
        }
        save(workflowId, entries);

        List<ToolHistoryEntry> read = storageService.readToolHistory(workflowId);

        assertThat(read).hasSize(60);
        assertThat(read.get(0).getReasoning()).isNull();
        assertThat(read.get(59).getReasoning()).isNotBlank();
        assertThat(read).allSatisfy(entry -> assertThat(entry.getToolCall()).contains("executeSql"));
    }

    @Test
    void aSingleOverlongReasoningIsTruncated_notDropped() {
        String workflowId = "wf-tool-history-long-one";
        save(workflowId, List.of(
                new ToolHistoryEntry("나".repeat(5000), "{\"tool\":\"executeSql\"}", null)));

        List<ToolHistoryEntry> read = storageService.readToolHistory(workflowId);

        assertThat(read).hasSize(1);
        assertThat(read.get(0).getReasoning()).hasSizeLessThan(5000).startsWith("나나");
    }

    private void save(String workflowId, List<ToolHistoryEntry> toolHistory) {
        storageService.finalizeTurn(workflowId, "u-tool-history",
                new Nl2sqlResultStorageService.TurnRecord("답변", toolHistory, List.of()));
    }
}
