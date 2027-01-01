package com.daquv.quvi.service.mcp.server;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.dto.report.ReportDeckLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.report.ReportPptxWriter;
import com.daquv.quvi.service.report.ReportStandaloneHtml;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 화면에서 읽은 것으로 보고서의 PPT·HTML 파일을 만드는 일반 도구 — 어느 MCP client 든 같은 데이터 표면에서 같은 사람의 권한으로 부른다.
 * 서버는 보고서를 다시 읽지 않고 받은 배치·문서·데이터만 쓴다(CR-C31): 저장 전 화면과 남의 공유 보고서를 내 권한으로 본 화면도 보이는 그대로 나간다.
 *
 * <p>파일은 {@code resource_link} 가 아니라 결과에 싣는다 — 받은 것이 주소(handle)에 들어가기엔 크다. PPT 는 base64, HTML 은 글 그대로다.
 */
public final class McpReportFileTools {

    public static final String EXPORT_PPTX = "ExportReportPptx";
    public static final String PLAN_PPTX = "PlanReportPptx";
    public static final String EXPORT_HTML = "ExportReportHtml";
    public static final String READ_FORMATS = "ReadReportFileFormats";

    static final String ARG_DECK = "deck";
    static final String ARG_SLIDE = "slide";
    static final String ARG_HTML = "html";
    static final String ARG_NOTICES = "notices";
    static final String ARG_DATASETS = "datasets";
    static final String ARG_TITLE = "title";
    static final String ARG_LANGUAGE = "language";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpReportFileTools() {}

    // 내려받기 줄과 PPT 줄이 함께 열려야 선다 — 앞의 것은 PPT 줄의 requires 로 이미 곱해져 있다(CR-C30).
    static boolean pptxOpen(ObjectProvider<ChatUiPolicyService> uiPolicy, String userId) {
        return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.REPORT_PPTX);
    }

    // 내려받기 줄과 PDF 줄이 함께 열려야 선다 — 앞의 것은 PDF 줄의 requires 로 이미 곱해져 있다(CR-C30).
    static boolean pdfOpen(ObjectProvider<ChatUiPolicyService> uiPolicy, String userId) {
        return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.REPORT_PDF);
    }

    // 내려받기 줄과 HTML 줄이 함께 열려야 선다 — 앞의 것은 HTML 줄의 requires 로 이미 곱해져 있다(CR-C30).
    static boolean htmlOpen(ObjectProvider<ChatUiPolicyService> uiPolicy, String userId) {
        return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.REPORT_HTML);
    }

    private static <T> T layoutOf(ObjectMapper mapper, Map<String, Object> arguments, String name, Class<T> type) {
        Object value = arguments.get(name);
        if (!(value instanceof Map<?, ?>)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + name + "' is required: the layout object read from the rendered report");
        }
        try {
            return mapper.convertValue(value, type);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + name + "' is not a layout: " + e.getMessage());
        }
    }

    /** 사람이 띄워 담은 화면들을 화면마다 한 장씩 PPT 한 벌로 — 파일을 결과에 싣는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ExportTool implements McpScreenTool {

        private final ReportPptxWriter writer;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        // REST 가 쓰는 Spring 의 mapper — 같은 배치가 REST 와 같은 글자로 읽힌다.
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return EXPORT_PPTX;
        }

        @Override
        public String description() {
            return "Makes the PowerPoint file of a report from the layout a browser read off the rendered report, one slide "
                    + "per captured view, and returns it in `file` (name, mimeType, bytes, base64). Changes nothing and "
                    + "rereads no report: what goes out is exactly the layout given, so an unsaved report or a shared one "
                    + "opened for reading goes out as seen. `" + ARG_DECK + "` is {title, slides:[{title, width, height, "
                    + "background, elements, blocks, selection}]}, coordinates in CSS px from the document's top left; "
                    + "`selection` (rows of block ids) is what the person chose to keep and where, empty to keep the view "
                    + "as read. Charts that carry values become native, editable PowerPoint charts. Offered only where the "
                    + "deployment lets the person download reports as PowerPoint. Use " + PLAN_PPTX + " to preview "
                    + "where parts stand.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            ObjectNode deck = schema.putObject("properties").putObject(ARG_DECK).put("type", "object")
                    .put("description", "The deck: its title (the file name) and its slides, in order.");
            ObjectNode properties = deck.putObject("properties");
            properties.putObject("title").put("type", "string");
            properties.putObject("slides").put("type", "array").putObject("items").put("type", "object");
            deck.putArray("required").add("slides");
            schema.putArray("required").add(ARG_DECK);
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return pptxOpen(uiPolicy, userId);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ReportDeckLayout deck = layoutOf(objectMapper, arguments, ARG_DECK, ReportDeckLayout.class);
            ReportPptxWriter.Deck made = writer.write(deck);
            byte[] bytes = made.content();
            // 자르지 않고 거절한다 — 끝이 잘린 PPT 는 온전한 파일로 믿기 쉬운 깨진 파일이다.
            if (bytes.length > McpExportFiles.MAX_FILE_BYTES) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "This deck is larger than "
                        + (McpExportFiles.MAX_FILE_BYTES / (1024 * 1024)) + " MB, the most one file hands out. Capture fewer views and export again.");
            }
            ObjectNode data = MAPPER.createObjectNode();
            ObjectNode file = data.putObject("file");
            file.put("name", made.filename());
            file.put("mimeType", ReportPptxWriter.CONTENT_TYPE);
            file.put("bytes", bytes.length);
            file.put("base64", Base64.getEncoder().encodeToString(bytes));
            return data;
        }
    }

    /** 같은 배치를 파일 대신 자리로 — 고르는 창의 미리보기가 쓴다. 파일을 만드는 것과 같은 코드가 담는다(CR-C34). */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class PlanTool implements McpScreenTool {

        private final ReportPptxWriter writer;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return PLAN_PPTX;
        }

        @Override
        public String description() {
            return "Answers where each part of one captured view would stand on its PowerPoint slide, with the same "
                    + "placement " + EXPORT_PPTX + " builds the file with, so a preview never promises another slide than "
                    + "the file. Changes nothing and makes no file. `" + ARG_SLIDE + "` is one slide's layout as in "
                    + EXPORT_PPTX + " (coordinates only, no pictures needed). Offered only where the deployment lets the "
                    + "person download reports as PowerPoint.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            schema.putObject("properties").putObject(ARG_SLIDE).put("type", "object")
                    .put("description", "One slide's layout, as read from the rendered report.");
            schema.putArray("required").add(ARG_SLIDE);
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return pptxOpen(uiPolicy, userId);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ReportSlideLayout slide = layoutOf(objectMapper, arguments, ARG_SLIDE, ReportSlideLayout.class);
            return objectMapper.valueToTree(writer.plan(slide));
        }
    }

    /** 이 사람이 보고서를 받을 수 있는 형식 — PDF 는 화면이 스스로 그리므로 만드는 도구가 없고, 열렸는지만 여기서 안다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class FormatsTool implements McpScreenTool {

        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public String name() {
            return READ_FORMATS;
        }

        @Override
        public String description() {
            return "Answers which file formats the deployment lets the person download a report in: `formats`, any of pptx, "
                    + "pdf and html, in the order a screen shows them. " + EXPORT_PPTX + " and " + EXPORT_HTML + " make the "
                    + "first and the last; a PDF is drawn by the browser that shows the report, so no tool here makes one. "
                    + "Changes nothing and reads no report.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            schema.putObject("properties");
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return true;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ObjectNode data = MAPPER.createObjectNode();
            ArrayNode formats = data.putArray("formats");
            if (pptxOpen(uiPolicy, userId)) {
                formats.add("pptx");
            }
            if (pdfOpen(uiPolicy, userId)) {
                formats.add("pdf");
            }
            if (htmlOpen(uiPolicy, userId)) {
                formats.add("html");
            }
            return data;
        }
    }

    /** 화면이 지금 보는 문서와 받아 둔 dataset 응답으로 파일 하나로 도는 HTML 을 만든다 — 파일을 글 그대로 결과에 싣는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ExportHtmlTool implements McpScreenTool {

        private final ReportStandaloneHtml assembler;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public String name() {
            return EXPORT_HTML;
        }

        @Override
        public String description() {
            return "Makes the single-file HTML of a report from the document a browser is showing and the dataset answers it "
                    + "already received, and returns it as text in `file` (name, mimeType, bytes, text). The file opens "
                    + "with no server and no network: Chart.js and the chart kit are inside it, it blocks every outside "
                    + "request, and it always shows the numbers it was made with. Changes nothing and rereads no report: "
                    + "what goes out is exactly what is given, so an unsaved report or a shared one opened for reading goes "
                    + "out as seen. `" + ARG_HTML + "` is the report document, `" + ARG_DATASETS + "` maps a dataset "
                    + "number (as a string) to the response body of `/api/datasets/dataset_N` the screen received "
                    + "(a number not in it answers as not bundled), `" + ARG_NOTICES + "` are the notice sentences the "
                    + "screen shows above the report (masking, sharing, rights), kept as they are, `" + ARG_TITLE + "` "
                    + "names the file, and `" + ARG_LANGUAGE + "` (ko or en, default en) is the language of the chart "
                    + "kit's own words. Offered only where the deployment lets the person download reports as HTML.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            ObjectNode properties = schema.putObject("properties");
            properties.putObject(ARG_HTML).put("type", "string")
                    .put("description", "The report document the screen is showing.");
            ObjectNode notices = properties.putObject(ARG_NOTICES).put("type", "array")
                    .put("description", "The notice sentences shown above the report, as they are.");
            notices.putObject("items").put("type", "string");
            properties.putObject(ARG_DATASETS).put("type", "object")
                    .put("description", "Dataset number (string) to the response body the screen received for it.");
            properties.putObject(ARG_TITLE).put("type", "string")
                    .put("description", "The report's title; becomes the file name.");
            properties.putObject(ARG_LANGUAGE).put("type", "string")
                    .put("description", "Language of the chart kit's words. Default en.")
                    .putArray("enum").add("ko").add("en");
            schema.putArray("required").add(ARG_HTML);
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return htmlOpen(uiPolicy, userId);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            if (!(arguments.get(ARG_HTML) instanceof String html) || html.isBlank()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_HTML + "' is required: the report document the screen is showing");
            }
            Object datasetsArg = arguments.get(ARG_DATASETS);
            if (datasetsArg != null && !(datasetsArg instanceof Map<?, ?>)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_DATASETS + "' must be an object of dataset number to response body");
            }
            Object noticesArg = arguments.get(ARG_NOTICES);
            if (noticesArg != null && !(noticesArg instanceof List<?>)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_NOTICES + "' must be an array of sentences");
            }
            Object languageArg = arguments.get(ARG_LANGUAGE);
            UiLanguage language = languageArg == null ? UiLanguage.EN : UiLanguage.of(String.valueOf(languageArg)).orElseThrow(
                    () -> new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_LANGUAGE + "' must be ko or en"));
            @SuppressWarnings("unchecked")
            Map<String, Object> datasets = datasetsArg == null ? Map.of() : (Map<String, Object>) datasetsArg;
            List<String> notices = noticesArg == null ? List.of()
                    : ((List<?>) noticesArg).stream().filter(String.class::isInstance).map(String.class::cast).toList();
            Object title = arguments.get(ARG_TITLE);

            String text = assembler.assemble(html, notices, datasets, language);
            int bytes = text.getBytes(StandardCharsets.UTF_8).length;
            // 자르지 않고 거절한다 — 끝이 잘린 HTML 은 닫히지 않은 문서라 받은 사람에게 빈 화면이다.
            if (bytes > McpExportFiles.MAX_FILE_BYTES) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "This file is larger than "
                        + (McpExportFiles.MAX_FILE_BYTES / (1024 * 1024)) + " MB, the most one file hands out. Send fewer datasets and export again.");
            }
            ObjectNode data = MAPPER.createObjectNode();
            ObjectNode file = data.putObject("file");
            file.put("name", ReportStandaloneHtml.fileName(title instanceof String t ? t : null, "report"));
            file.put("mimeType", "text/html");
            file.put("bytes", bytes);
            file.put("text", text);
            return data;
        }
    }
}
