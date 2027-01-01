package com.daquv.quvi.dto.agent.content;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — ContentPart 다형 직렬화 계약 잠금. (1) data_type discriminator 가
 * snake_case 리터럴로 정확히 나가고 다시 타입으로 복원되는지, (2) <b>미등록 data_type → DataPart
 * fallback</b>(forward-compat 불변식)인지. web_quvi content-item(`data_type`)과 wire 정렬을 보증.
 */
class ContentPartJacksonTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    void textPart_roundtrips_with_snake_discriminator() throws Exception {
        String json = om.writeValueAsString(TextPart.of("hello"));
        assertThat(json).contains("\"data_type\":\"text\"").contains("\"text\":\"hello\"");

        ContentPart back = om.readValue(json, ContentPart.class);
        assertThat(back).isInstanceOf(TextPart.class);
        assertThat(((TextPart) back).getText()).isEqualTo("hello");
    }

    @Test
    void tablePart_roundtrips_snake_fields() throws Exception {
        TablePart tp = TablePart.builder()
                .dataType("table").sqlQuery("SELECT 1").rowCount(1).workflowId("wf-9").build();
        String json = om.writeValueAsString(tp);
        assertThat(json)
                .contains("\"data_type\":\"table\"")
                .contains("\"sql_query\":\"SELECT 1\"")
                .contains("\"row_count\":1")
                .contains("\"workflow_id\":\"wf-9\"");

        ContentPart back = om.readValue(json, ContentPart.class);
        assertThat(back).isInstanceOf(TablePart.class);
        assertThat(((TablePart) back).getSqlQuery()).isEqualTo("SELECT 1");
    }

    @Test
    void unknown_data_type_falls_back_to_DataPart() throws Exception {
        // quvi-data 가 미래에 "chart" part 를 보내도 구 클라이언트는 깨지지 않고 DataPart 로 받는다.
        String json = "{\"data_type\":\"chart\",\"spec\":{\"x\":\"month\"}}";
        ContentPart back = om.readValue(json, ContentPart.class);

        assertThat(back).isInstanceOf(DataPart.class);
        assertThat(back.getDataType()).isEqualTo("chart");
        assertThat(((DataPart) back).getPayload()).containsKey("spec");
    }

    @Test
    void list_of_mixed_parts_roundtrips() throws Exception {
        List<ContentPart> parts = List.of(
                TextPart.of("answer"),
                TablePart.builder().dataType("table").sqlQuery("SELECT 2").build());
        String json = om.writeValueAsString(parts);

        List<ContentPart> back = om.readValue(json, new TypeReference<List<ContentPart>>() {});
        assertThat(back).hasSize(2);
        assertThat(back.get(0)).isInstanceOf(TextPart.class);
        assertThat(back.get(1)).isInstanceOf(TablePart.class);
    }

    @Test
    void explicit_dataPart_roundtrips() throws Exception {
        DataPart dp = new DataPart("report", Map.of("html_css", "<div/>"));
        String json = om.writeValueAsString(dp);
        assertThat(json).contains("\"data_type\":\"report\"").contains("html_css");

        ContentPart back = om.readValue(json, ContentPart.class);
        assertThat(back).isInstanceOf(DataPart.class);
        assertThat(back.getDataType()).isEqualTo("report");
        assertThat(((DataPart) back).getPayload()).containsEntry("html_css", "<div/>");
    }
}
