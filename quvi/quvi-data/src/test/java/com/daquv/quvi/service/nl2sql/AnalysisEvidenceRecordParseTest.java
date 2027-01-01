package com.daquv.quvi.service.nl2sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: refactor-safety — JSON 으로 읽히지 않는 분석 근거 기록 한 건은 건너뛰고 나머지를 읽지만, JSON 파싱이 아닌
 * 실패는 건너뛰지 않고 올라간다 — 프로그래밍 오류가 기록마다 WARN 한 줄로 바뀌어 집계가 조용히 줄지 않는다.
 */
class AnalysisEvidenceRecordParseTest {

    @Test
    void JSON_으로_읽히지_않는_기록만_건너뛴다() {
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("wf-ok", "{\"tables\":[]}");
        raw.put("wf-broken", "{\"tables\":[");

        Map<String, JsonNode> out = AnalysisEvidenceReadService.readRecords(store(raw), workflows("wf-ok", "wf-broken"));

        assertThat(out).containsOnlyKeys("wf-ok");
    }

    @Test
    void JSON_파싱이_아닌_실패는_올라간다() {
        Map<String, String> raw = new HashMap<>();
        raw.put("wf-null", null);

        assertThatThrownBy(() -> AnalysisEvidenceReadService.readRecords(store(raw), workflows("wf-null")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static TextStoreService store(Map<String, String> raw) {
        TextStoreService textStoreService = mock(TextStoreService.class);
        when(textStoreService.readBatch(eq(TextStoreEntityType.WORKFLOW), any(), eq(AnalysisEvidenceRecorder.FIELD)))
                .thenReturn(raw);
        return textStoreService;
    }

    private static List<Workflow> workflows(String... ids) {
        return Arrays.stream(ids).map(id -> Workflow.builder().workflowId(id).build()).toList();
    }
}
