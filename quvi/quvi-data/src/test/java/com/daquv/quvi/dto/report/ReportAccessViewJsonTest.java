package com.daquv.quvi.dto.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 보고서 목록 행과 상세의 소유·공유 칸은 화면(web_quvi 가 그대로 넘기고 JS 가 읽는다)에 최상위
 * 칸으로 펴져 간다. 한 겹 {@code access} 로 들어가면 소유 표시·편집 버튼·공유 배지가 에러 없이 전부 비어 보인다.
 */
class ReportAccessViewJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final ReportAccessView OTHERS_SHARED =
            new ReportAccessView(true, "USERS", false, true, "user2", "김도윤", true);

    @Test
    void summaryCarriesAccessFieldsAtTopLevel() {
        JsonNode json = MAPPER.valueToTree(ReportSummaryResponse.builder()
                .reportId(7L).access(OTHERS_SHARED).build());

        assertFlat(json);
        assertThat(json.get("reportId").asLong()).isEqualTo(7L);
    }

    @Test
    void detailCarriesAccessFieldsAtTopLevel() {
        JsonNode json = MAPPER.valueToTree(ReportDetailResponse.builder()
                .reportId(7L).access(OTHERS_SHARED).emptyForViewer(true).build());

        assertFlat(json);
        assertThat(json.get("emptyForViewer").asBoolean()).isTrue();
    }

    private static void assertFlat(JsonNode json) {
        assertThat(json.has("access")).isFalse();
        assertThat(json.get("shared").asBoolean()).isTrue();
        assertThat(json.get("shareScope").asText()).isEqualTo("USERS");
        assertThat(json.get("mine").asBoolean()).isFalse();
        assertThat(json.get("writable").asBoolean()).isTrue();
        assertThat(json.get("ownerUserId").asText()).isEqualTo("user2");
        assertThat(json.get("ownerName").asText()).isEqualTo("김도윤");
        assertThat(json.get("reexecuted").asBoolean()).isTrue();
    }
}
