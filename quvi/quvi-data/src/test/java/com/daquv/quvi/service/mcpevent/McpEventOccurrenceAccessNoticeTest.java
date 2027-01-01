package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Access Rule 이 걸린 확인에서 나온 알림은 행 칸과 따로 Access Rule 고지 문장({@code notices.access})과
 * 규칙 이름표({@code accessRules})를 싣고, 고지 문장은 다른 표면과 같은 글자다. 권한으로 좁혀진 "맞은 행"·"새 행" 이 "데이터 없음"
 * 으로 읽히지 않게. 셰이핑이 없는 확인의 알림에는 두 칸이 없다.
 *
 * Rule: AS-C2
 */
class McpEventOccurrenceAccessNoticeTest {

    private static final AccessShaper.AppliedRule DEPT_ONLY =
            new AccessShaper.AppliedRule("orders", "where", "dept = 'A'", "Orders", "내 부서 주문만");

    @Test
    void aShapedCheckCarriesTheNoticeAndTheRuleTagsBesideTheRows() {
        Set<String> distortion = Set.of("aggregate");
        McpEventJudge.Outcome outcome = McpEventEvaluator.outcomeOf(held(true, distortion, List.of(DEPT_ONLY), "A"));

        ObjectNode data = McpEventJudge.judge(condition(), new McpEventSubscription(), outcome).orElseThrow();

        assertThat(data.path("notices").path("access")).extracting(JsonNode::asText)
                .containsExactlyElementsOf(AccessNotices.build(true, distortion));
        JsonNode tag = data.path("accessRules").get(0);
        assertThat(tag.path("table").asText()).isEqualTo("Orders");
        assertThat(tag.path("type").asText()).isEqualTo("where");
        assertThat(tag.path("description").asText()).isEqualTo("내 부서 주문만");
        assertThat(tag.has("expression")).as("규칙 표현식은 나가지 않는다").isFalse();
        assertThat(data.path("rows").get(0).get(0).asText()).isEqualTo("A");
    }

    @Test
    void anUnshapedCheckHasNeitherSlot() {
        McpEventJudge.Outcome outcome = McpEventEvaluator.outcomeOf(held(false, Set.of(), List.of(), "A"));

        ObjectNode data = McpEventJudge.judge(condition(), new McpEventSubscription(), outcome).orElseThrow();

        assertThat(data.has("notices")).isFalse();
        assertThat(data.has("accessRules")).isFalse();
    }

    private static MaskedHeadRunner.Held held(boolean applied, Set<String> distortion,
                                              List<AccessShaper.AppliedRule> rules, String... keys) {
        List<Object[]> rows = new ArrayList<>();
        for (String k : keys) rows.add(new Object[]{k});
        SqlResult head = new SqlResult(List.of(new ColumnHeader("item", ColumnType.VARCHAR)), rows);
        return new MaskedHeadRunner.Held(head, rows.size(), false, applied, distortion, rules, null);
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setName("orders.new");
        c.setNotifyOn(McpEventCondition.Notify.NEW_ROWS);
        c.setKeyColumn("item");
        c.setPayload(McpEventCondition.Payload.ROWS);
        return c;
    }
}
