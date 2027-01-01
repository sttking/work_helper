package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.report.ReportStandaloneHtml;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a report's single-file HTML is made from the document, datasets and notices the caller sends and nothing
 * else, comes back as text in the result and never cut, and the tool stands only where the deployment lets the person download
 * reports as HTML.
 *
 * Rule: MSF-SC18
 */
class McpReportHtmlToolTest {

    private static final String USER = "user1";
    private static final String REPORT = "<!DOCTYPE html><html><head><title>Monthly</title></head>"
            + "<body><div id=app></div><script>/*report*/</script></body></html>";

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatUiPolicyService> uiPolicy = mock(ObjectProvider.class);
    private final McpReportFileTools.ExportHtmlTool tool =
            new McpReportFileTools.ExportHtmlTool(new ReportStandaloneHtml(new ObjectMapper()), uiPolicy);

    @Test
    void theFileComesBackAsTextWithTheDatasetsAndNoticesSent() {
        JsonNode data = tool.call(USER, Map.of("html", REPORT, "title", "Monthly: sales",
                "notices", List.of("Masked columns are shown as ***."),
                "datasets", Map.of("0", Map.of("data", List.of(Map.of("a", 1))))));

        JsonNode file = data.path("file");
        String text = file.path("text").asText();
        assertThat(file.path("name").asText()).isEqualTo("Monthly_ sales.html");
        assertThat(file.path("mimeType").asText()).isEqualTo("text/html");
        assertThat(file.path("bytes").asInt()).isEqualTo(text.getBytes(StandardCharsets.UTF_8).length);
        assertThat(file.has("base64")).isFalse();
        assertThat(text).startsWith("<!DOCTYPE html>").contains("Masked columns are shown as ***.");
        assertThat(text.replace("&amp;", "&").replace("&#39;", "'")).contains("var DATA={\"0\":{\"data\":[{\"a\":1}]}}");
    }

    @Test
    void theFileCallsNothingOutside_andTheKitWordsFollowTheLanguageAsked() {
        String en = tool.call(USER, Map.of("html", REPORT)).path("file").path("text").asText();
        String ko = tool.call(USER, Map.of("html", REPORT, "language", "ko")).path("file").path("text").asText();

        assertThat(en).contains("connect-src 'none'").contains("frame-src about: data: blob:")
                .contains("window.__qvKitWords={\"empty\":\"No data\"");
        assertThat(ko).contains("window.__qvKitWords={\"empty\":\"데이터 없음\"");
    }

    @Test
    void aMissingOrMalformedArgumentIsRefusedAsInvalidInput() {
        assertThatThrownBy(() -> tool.call(USER, Map.of()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'html' is required");
        assertThatThrownBy(() -> tool.call(USER, Map.of("html", " ")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'html' is required");
        assertThatThrownBy(() -> tool.call(USER, Map.of("html", REPORT, "datasets", "x")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'datasets' must be an object");
        assertThatThrownBy(() -> tool.call(USER, Map.of("html", REPORT, "notices", "x")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'notices' must be an array");
        assertThatThrownBy(() -> tool.call(USER, Map.of("html", REPORT, "language", "fr")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'language' must be ko or en");
    }

    @Test
    void aFileOverTheLimitIsRefusedNotCut() {
        // 데이터가 한도를 넘기면 거절한다 — 잘린 HTML 은 닫히지 않은 문서다.
        String big = "x".repeat(McpExportFiles.MAX_FILE_BYTES);

        assertThatThrownBy(() -> tool.call(USER, Map.of("html", REPORT, "datasets", Map.of("0", Map.of("v", big)))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("larger than 20 MB");
    }

    @Test
    void theToolStandsOnlyWhereTheDeploymentLetsThePersonDownloadHtml() {
        ChatUiPolicyService policy = mock(ChatUiPolicyService.class);
        when(uiPolicy.getIfAvailable()).thenReturn(policy);
        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_HTML.key(), false,
                ChatSurface.REPORT_PPTX.key(), true));
        assertThat(tool.openTo(USER)).isFalse();

        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_HTML.key(), true));
        assertThat(tool.openTo(USER)).isTrue();
    }
}
