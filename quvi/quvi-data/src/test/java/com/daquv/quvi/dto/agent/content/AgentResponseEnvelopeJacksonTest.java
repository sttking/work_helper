package com.daquv.quvi.dto.agent.content;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.agent.AgentResponse;
import com.daquv.quvi.dto.agent.AgentStatus;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — report 의 additive dual-emit wire 계약 잠금.
 * (1) 미등록 data_type 이 snake_case payload 와 함께 직렬화되고 {@link DataPart}(forward-compat
 * fallback)로 복원되는지, (2) 전체 봉투가 top-level camelCase + part 내부 snake_case 로 round-trip
 * 되는지. producer(quvi)/consumer(web_quvi) 가 별 JVM 이라 이 직렬화 모양이 유일한 계약이다.
 */
class AgentResponseEnvelopeJacksonTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    void reportDataPart_fullPayload_roundtrips_with_snake_keys() throws Exception {
        DataPart dp = new DataPart("report", Map.of(
                "html_css", "<div/>",
                "suggested_title", "t",
                "template_source", "s",
                "draft_id", "d"));

        String json = om.writeValueAsString(dp);
        assertThat(json)
                .contains("\"data_type\":\"report\"")
                .contains("\"html_css\":\"<div/>\"")
                .contains("\"suggested_title\":\"t\"")
                .contains("\"template_source\":\"s\"")
                .contains("\"draft_id\":\"d\"");

        ContentPart back = om.readValue(json, ContentPart.class);
        assertThat(back).isInstanceOf(DataPart.class);
        assertThat(back.getDataType()).isEqualTo("report");
        assertThat(((DataPart) back).getPayload())
                .containsEntry("html_css", "<div/>")
                .containsEntry("suggested_title", "t")
                .containsEntry("template_source", "s")
                .containsEntry("draft_id", "d");
    }

    @Test
    void reportEnvelope_topLevel_camelCase_part_snake_roundtrips() throws Exception {
        DataPart reportPart = new DataPart("report", Map.of(
                "html_css", "<div/>",
                "suggested_title", "t",
                "template_source", "s",
                "draft_id", "d"));
        AgentResponse envelope = AgentResponse.builder()
                .status(AgentStatus.COMPLETED)
                .workflowId("wf-1")
                .content(List.of(reportPart))
                .build();

        String json = om.writeValueAsString(envelope);
        // top-level 봉투 필드는 camelCase, part 내부는 snake_case.
        assertThat(json)
                .contains("\"status\":\"COMPLETED\"")
                .contains("\"workflowId\":\"wf-1\"")
                .contains("\"data_type\":\"report\"")
                .contains("\"html_css\":\"<div/>\"");

        AgentResponse back = om.readValue(json, AgentResponse.class);
        assertThat(back.getStatus()).isEqualTo(AgentStatus.COMPLETED);
        assertThat(back.getWorkflowId()).isEqualTo("wf-1");
        assertThat(back.getContent()).hasSize(1);
        ContentPart part = back.getContent().get(0);
        assertThat(part).isInstanceOf(DataPart.class);
        assertThat(part.getDataType()).isEqualTo("report");
        assertThat(((DataPart) part).getPayload()).containsEntry("draft_id", "d");
    }

    @Test
    void unregistered_data_types_fall_back_to_DataPart() throws Exception {
        // 미등록 data_type 은 @JsonSubTypes 에 없으므로 defaultImpl(DataPart)로 받는다.
        String reportJson = "{\"data_type\":\"report\",\"html_css\":\"<div/>\"}";
        ContentPart report = om.readValue(reportJson, ContentPart.class);
        assertThat(report).isInstanceOf(DataPart.class);
        assertThat(report.getDataType()).isEqualTo("report");

        // 이 JVM 이 모르는 종류도 payload 를 잃지 않고 통과한다 — producer 가 먼저 배포될 수 있다.
        String futureJson = "{\"data_type\":\"not_yet_known\",\"items\":[]}";
        ContentPart future = om.readValue(futureJson, new TypeReference<ContentPart>() {});
        assertThat(future).isInstanceOf(DataPart.class);
        assertThat(future.getDataType()).isEqualTo("not_yet_known");
        assertThat(((DataPart) future).getPayload()).containsKey("items");
    }
}
