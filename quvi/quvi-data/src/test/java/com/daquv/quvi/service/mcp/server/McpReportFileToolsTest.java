package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.report.ReportPptxWriter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a report's PowerPoint is made from the layout the caller sends and nothing else, comes back as a file
 * in the result, and the tools stand only where the deployment lets the person download reports as PowerPoint; the formats a person is told are the ones left open, each on its own.
 *
 * Rule: MSF-SC16, CR-C30
 */
class McpReportFileToolsTest {

    private static final String USER = "user1";

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatUiPolicyService> uiPolicy = mock(ObjectProvider.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final ReportPptxWriter writer = new ReportPptxWriter();

    private static Map<String, Object> box() {
        return Map.of("kind", "box", "x", 20, "y", 20, "w", 600, "h", 120, "fill", "#313D44");
    }

    private static Map<String, Object> slide(String title) {
        return Map.of("title", title, "width", 1280, "height", 800, "background", "#FFFFFF",
                "elements", List.of(box()), "blocks", List.of(), "selection", List.of());
    }

    private McpReportFileTools.ExportTool exportTool() {
        return new McpReportFileTools.ExportTool(writer, uiPolicy, mapper);
    }

    private McpReportFileTools.PlanTool planTool() {
        return new McpReportFileTools.PlanTool(writer, uiPolicy, mapper);
    }

    @Test
    void theDeckComesBackAsAPresentationFileOfTheSlidesSent() {
        JsonNode data = exportTool().call(USER,
                Map.of("deck", Map.of("title", "Monthly", "slides", List.of(slide("One"), slide("Two")))));

        JsonNode file = data.path("file");
        byte[] bytes = Base64.getDecoder().decode(file.path("base64").asText());
        assertThat(file.path("mimeType").asText()).isEqualTo(ReportPptxWriter.CONTENT_TYPE);
        assertThat(file.path("name").asText()).endsWith(".pptx");
        assertThat(file.path("bytes").asInt()).isEqualTo(bytes.length);
        // A presentation is a ZIP package.
        assertThat(bytes).startsWith((byte) 'P', (byte) 'K');
    }

    @Test
    void thePlanAnswersPlacementWithoutAFile() {
        JsonNode plan = planTool().call(USER, Map.of("slide", slide("One")));

        assertThat(plan.has("file")).isFalse();
        assertThat(plan.isObject()).isTrue();
        assertThat(plan.size()).isGreaterThan(0);
    }

    @Test
    void aMissingOrMalformedLayoutIsRefusedAsInvalidInput() {
        assertThatThrownBy(() -> exportTool().call(USER, Map.of()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'deck' is required");
        assertThatThrownBy(() -> planTool().call(USER, Map.of("slide", "not an object")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'slide' is required");
        assertThatThrownBy(() -> exportTool().call(USER, Map.of("deck", Map.of("slides", List.of(Map.of("width", "wide"))))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'deck' is not a layout");
    }

    @Test
    void theToolsStandOnlyWhereTheDeploymentLetsThePersonDownloadAPresentation() {
        ChatUiPolicyService policy = mock(ChatUiPolicyService.class);
        when(uiPolicy.getIfAvailable()).thenReturn(policy);
        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_PPTX.key(), false));
        assertThat(exportTool().openTo(USER)).isFalse();
        assertThat(planTool().openTo(USER)).isFalse();

        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_PPTX.key(), true));
        assertThat(exportTool().openTo(USER)).isTrue();
        assertThat(planTool().openTo(USER)).isTrue();
    }

    @Test
    void theFormatsAnsweredAreThoseTheDeploymentLeftOpenEachOnItsOwn() {
        McpReportFileTools.FormatsTool tool = new McpReportFileTools.FormatsTool(uiPolicy);
        ChatUiPolicyService policy = mock(ChatUiPolicyService.class);
        when(uiPolicy.getIfAvailable()).thenReturn(policy);
        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_PPTX.key(), true,
                ChatSurface.REPORT_PDF.key(), true, ChatSurface.REPORT_HTML.key(), true));
        assertThat(formats(tool)).containsExactly("pptx", "pdf", "html");

        when(policy.policyFor(eq(USER), any())).thenReturn(Map.of(ChatSurface.REPORT_PPTX.key(), false,
                ChatSurface.REPORT_PDF.key(), true, ChatSurface.REPORT_HTML.key(), true));
        assertThat(formats(tool)).containsExactly("pdf", "html");
    }

    private List<String> formats(McpReportFileTools.FormatsTool tool) {
        return mapper.convertValue(tool.call(USER, Map.of()).path("formats"), mapper.getTypeFactory().constructCollectionType(List.class, String.class));
    }
}
