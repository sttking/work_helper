package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.audit.AuditActionKind;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 가 tool 로 Branch 에 쓴 편집은 Audit Log 에서 "편집" 갈래이고, Audit Log 가 처음 여는 범위(바뀐 것·막힌
 * 것)에 든다. 같은 편집을 사람이 Semantic Layer 화면에서 하면 "편집" 이므로, tool 줄만 "그 밖" 으로 빠지면 agent 의 편집이 첫 화면에서
 * 사라진다. Decision Training 의 run 과 head 를 다루는 tool 도 그 화면(Semantic Layer 아래)의 쓰기와 같은 갈래다.
 *
 * Rule: AU-C5
 */
class BranchWriteToolsAuditAsEditTest {

    // 화면의 같은 편집(/document/…)도 "그 밖" 이라 사람과 agent 사이에서 갈리지는 않는다 — 둘을 함께 옮길 일이다.
    private static final Set<ToolName> SCREEN_ALSO_OTHER = EnumSet.of(ToolName.EDIT_DOCUMENT);

    @Test
    void everyBranchWriteToolIsAnEdit() {
        Set<ToolName> writes = EnumSet.copyOf(BranchWriteTools.WRITES);
        writes.addAll(BranchWriteTools.CONSOLE_WRITES);
        writes.removeAll(SCREEN_ALSO_OTHER);
        for (ToolName tool : writes) {
            assertEdit(tool);
        }
    }

    @Test
    void everyDecisionTrainingWriteIsAnEdit() {
        // op 마다 갈리지 않는다 — Training Run 과 Decision Head 를 다루는 op 도 한 이름(EditTraining)으로 남는다.
        assertEdit(ToolName.EDIT_TRAINING);
    }

    private static void assertEdit(ToolName tool) {
        assertThat(AuditActionKind.of("tool." + tool.wire(), null)).as(tool.wire()).isEqualTo(AuditActionKind.EDIT);
    }
}
