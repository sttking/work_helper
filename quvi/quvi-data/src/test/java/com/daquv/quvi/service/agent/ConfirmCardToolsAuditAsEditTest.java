package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.tool.ImportTablesHandler;
import com.daquv.quvi.service.audit.AuditActionKind;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 확인 카드의 [적용] 으로 한 Semantic Layer 화면의 쓰기는 Audit Log 에서 "편집" 갈래다. 같은 쓰기를 화면에서 하면
 * /semantic-layer/ 아래의 경로라 "편집" 이므로, 카드가 남기는 tool 줄이 "그 밖" 이면 같은 일이 누가 했느냐로 갈려 첫 화면에서 빠진다.
 * 화면이 Semantic Layer 화면이 아닌 카드 도구는 아래에 이름을 둔다 — 새 카드 도구는 둘 중 하나를 골라야 이 시험을 지난다. 카드
 * 도구가 카드 없이 읽기만 한 줄(들이기의 Physical Table 목록)은 화면의 GET 처럼 조회다.
 *
 * Rule: AU-C5
 */
class ConfirmCardToolsAuditAsEditTest {

    // 화면이 Semantic Layer 화면 밖이다 — Universes·Issue·Document·분석 답변 리뷰·context·Eval 화면. 설정 카드는 영역마다
    // 화면이 달라 tool 이름이 아니라 요약의 영역으로 가른다 — QuFeed·Pipelines 화면은 Semantic Layer 화면이 아니다.
    private static final Set<ToolName> SCREEN_OUTSIDE_SEMANTIC_LAYER = EnumSet.of(ToolName.EDIT_UNIVERSES,
            ToolName.EDIT_ISSUES,
            ToolName.EDIT_DOCUMENT, ToolName.SUBMIT_ANALYSIS_REVIEW, ToolName.EDIT_CONTEXT, ToolName.DELETE_CONTEXT,
            ToolName.EDIT_RESOURCES, ToolName.EDIT_QU_FEED, ToolName.EDIT_PIPELINES, ToolName.EDIT_PROSPECTOR,
            ToolName.EDIT_STARTER_QUESTIONS, ToolName.EDIT_EVAL,
            // 고객 DB 에 쓴다 — 그 줄은 tool 줄이 아니라 Write 갈래의 줄이다.
            ToolName.EXECUTE_SQL);

    @Test
    void everySemanticLayerScreenCardIsAnEdit() {
        Set<ToolName> tools = EnumSet.copyOf(ConfirmCardApplyService.CONFIRMED_TOOLS);
        tools.removeAll(SCREEN_OUTSIDE_SEMANTIC_LAYER);
        assertThat(tools).contains(ToolName.IMPORT_TABLES);
        for (ToolName tool : tools) {
            assertThat(AuditActionKind.of("tool." + tool.wire(), null)).as(tool.wire())
                    .isEqualTo(AuditActionKind.EDIT);
        }
    }

    @Test
    void theImportsPhysicalTableListingIsARead() {
        assertThat(AuditActionKind.of("tool.ImportTables",
                "source=db " + ImportTablesHandler.LISTING_NOTE)).isEqualTo(AuditActionKind.READ);
        assertThat(AuditActionKind.of("tool.ImportTables", "source=db tables=[orders]"))
                .isEqualTo(AuditActionKind.EDIT);
    }

    // Eval Case 반입은 화면에서 /api/eval/sql/eval-cases/import 라 "편집" 이다 — 카드의 [적용] 과 그 카드를 세운 호출도 같은 갈래다.
    @Test
    void anEvalCaseImportFromACardIsAnEditLikeTheScreens() {
        assertThat(AuditActionKind.of("POST /api/eval/sql/eval-cases/import", null)).isEqualTo(AuditActionKind.EDIT);
        assertThat(AuditActionKind.of("tool.EditEval",
                "workflowId=w1 op=import file=cases.xlsx overwriteExisting=false sessionId=s1 sha256=ab confirm=true"))
                .isEqualTo(AuditActionKind.EDIT);
        assertThat(AuditActionKind.of("tool.EditEval", "workflowId=w1 file=cases.csv op=import"))
                .isEqualTo(AuditActionKind.EDIT);
    }
}
