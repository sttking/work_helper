package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — ListWorkflows 의 {@code workflowType} enum 은 {@link WorkflowType} 의 살아 있는 값과 같다.
 *
 * <p>enum 을 강제하는 provider 에서는 여기 없는 값으로 거를 수 없고, 은퇴한 값이 남아 있으면 agent 가 이름 없는 유형을 고른다.
 * 은퇴한 값은 {@link #RETIRED} 에만 적는다 — 옛 행은 {@code workflowType} 없이 부르면 그대로 나온다.
 */
class ListWorkflowsTypeEnumTest {

    private static final List<String> RETIRED = List.of(WorkflowType.ASSAYER, WorkflowType.FORMER_EVAL);

    @Test
    void theEnumListsEveryLiveWorkflowType_andNoRetiredOne() throws Exception {
        JsonNode schema = JsonMappers.DEFAULT.readTree(SeedManifest.readSeededToolParameters().get("ListWorkflows"));
        List<String> offered = new ArrayList<>();
        schema.path("properties").path("workflowType").path("enum").forEach(n -> offered.add(n.asText()));

        List<String> live = new ArrayList<>();
        for (Field f : WorkflowType.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                String value = (String) f.get(null);
                if (!RETIRED.contains(value)) {
                    live.add(value);
                }
            }
        }

        assertThat(offered).containsExactlyInAnyOrderElementsOf(live);
    }
}
