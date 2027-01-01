package com.daquv.quvi.service.audit;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — tool 인자 → Audit Log 대상 이름. 공통 입구의 줄과 같은 모양이어야 Model 화면의
 * 대상 조각 거르기에 사람이 고친 줄과 agent 가 고친 줄이 함께 걸린다.
 */
class ToolAuditTargetTest {

    @Test
    void semanticLayerItemsUseTheSameShapeAsTheHttpEntrance() {
        assertThat(ToolAuditTarget.of("AddExpression", Map.of("name", "net", "expr", "SUM(t.amt)")))
                .contains("expression net");
        assertThat(ToolAuditTarget.of("EditExpression", Map.of("name", "net", "newExpr", "SUM(t.amt)")))
                .contains("expression net");
        assertThat(ToolAuditTarget.of("DeleteExpression", Map.of("name", "net"))).contains("expression net");
        assertThat(ToolAuditTarget.of("AddJoin", Map.of("name", "o_c", "expr", "JOIN c ON a.id = c.id")))
                .contains("join o_c");
        assertThat(ToolAuditTarget.of("EditJoin", Map.of("name", "o_c", "newName", "o_c2"))).contains("join o_c");
        assertThat(ToolAuditTarget.of("DeleteJoin", Map.of("name", "o_c"))).contains("join o_c");
        assertThat(ToolAuditTarget.of("SuggestAddExpression", Map.of("name", "net", "expr", "SUM(t.amt)")))
                .contains("expression net");
        assertThat(ToolAuditTarget.of("EditTable", Map.of("tableName", "ORDERS", "description", "d")))
                .contains("table ORDERS");
        assertThat(ToolAuditTarget.of("EditColumn", Map.of("columnName", "ORDERS.AMT"))).contains("column ORDERS.AMT");
        assertThat(ToolAuditTarget.of("EditColumnLabel", Map.of("column", "ORDERS.AMT", "label", "금액")))
                .contains("column ORDERS.AMT");
        assertThat(ToolAuditTarget.of("GetTableSchema", Map.of("tables", List.of("ORDERS", "ITEMS"))))
                .contains("table ORDERS, ITEMS");
        assertThat(ToolAuditTarget.of("CreateBranch", Map.of("name", "fix-net", "description", "d")))
                .contains("Branch fix-net");
    }

    @Test
    void contextAndSuggestionItemsCarryTheirKind() {
        assertThat(ToolAuditTarget.of("EditContext", Map.of("type", "memory", "name", "rules")))
                .contains("context memory rules");
        assertThat(ToolAuditTarget.of("ListContexts", Map.of("type", "skill"))).contains("context skill");
        assertThat(ToolAuditTarget.of("SuggestEditEvalCase", Map.of("evalCaseId", 12, "question", "q")))
                .contains("eval case 12");
        assertThat(ToolAuditTarget.of("ReviewSuggestion", Map.of("id", 3)))
                .contains("suggestion 3");
    }

    @Test
    void longFragmentsAreCutAndUnknownShapesAreEmpty() {
        String name = "x".repeat(300);
        assertThat(ToolAuditTarget.of("AddExpression", Map.of("name", name, "expr", "1")))
                .hasValueSatisfying(v -> assertThat(v).hasSizeLessThan(220).endsWith("…"));
        assertThat(ToolAuditTarget.of("EditEval", Map.of())).isEmpty();
        assertThat(ToolAuditTarget.of("Skill", Map.of("skill", "s"))).isEmpty();
        assertThat(ToolAuditTarget.of(null, Map.of("name", "x"))).isEmpty();
    }
}
