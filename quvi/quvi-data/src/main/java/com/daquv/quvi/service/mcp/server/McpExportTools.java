package com.daquv.quvi.service.mcp.server;

import java.util.Locale;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 결과를 파일로 내주는 화면 도구 — 편집기에서 돌린 SQL·답의 항목. 호출은 파일을 만들지 않고 MCP 의
 * {@code resource_link} 하나를 낸다. client 가 그 주소를 같은 데이터 표면에서 같은 사람의 token 으로 {@code resources/read} 하면
 * {@link McpExportFiles} 가 그때 그 사람으로 quvi 화면의 내려받기와 같은 계산을 돌려 파일을 준다.
 *
 * <p>주소는 내용을 담은 채 그 사람·이 표면·만료에 서명된 handle 이다({@link McpStatelessHandles}) — 서버는 그 사이에 아무것도 들고 있지
 * 않아 어느 instance 가 읽어도 같고, 다른 사람의 token 으로는 열리지 않는다.
 */
public final class McpExportTools {

    public static final String QUERY = "ExportQuery";
    public static final String ANSWER_ITEM = "ExportAnswerItem";

    static final String ARG_SQL = "sql";
    static final String ARG_WORKFLOW_ID = "workflowId";
    static final String ARG_INDEX = "index";
    static final String ARG_FORMAT = "format";

    static final String CSV = "csv";
    static final String XLSX = "xlsx";
    static final String CSV_MIME = "text/csv";
    static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    // handle 안의 이름 — 주소가 짧아야 해서 한 글자다.
    static final String KEY_TOOL = "t";
    static final String KEY_FORMAT = "f";
    static final String KEY_SQL = "q";
    static final String KEY_SOURCE = "b";
    static final String KEY_WORKFLOW_ID = "r";
    static final String KEY_INDEX = "i";
    static final String KEY_PURPOSE = "p";

    /**
     * {@code resources/read} 가 {@code Mcp-Name} 헤더로 이 주소를 그대로 싣는다 — 서버의 헤더 상한(8KB, 다른 헤더와 나눠 쓴다) 안에 들어야
     * 읽힌다. 압축한 뒤에도 이보다 긴 요청(아주 긴 문장·값이 많은 필터)은 주소를 내지 않고 거절한다.
     */
    static final int MAX_URI_CHARS = 4096;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpExportTools() {}

    /** 파일 하나 — {@code body} 는 한 번 부른다(만든 쪽의 임시 파일을 그 안에서 지운다). */
    public record Produced(String fileName, String mimeType, StreamingResponseBody body) {}

    /** 주소를 낸 도구 — 그 주소를 읽을 때 {@link #produce} 가 돈다. 화면 도구만이 아니다(Audit Log 내려받기). */
    public interface FileSource {

        /** 주소에 실린 도구 이름이자 Tool Policy 이름. */
        String name();

        /** 이 사람이 지금 이 파일을 받을 수 있는가 — 요청 thread 에서 부른다. 거짓이면 파일 없이 거절한다. */
        boolean openTo(String userId);

        /**
         * 읽는 사람으로 파일을 만든다 — 계약: {@code userId} 는 주소를 받은 그 사람이고({@link McpExportFiles} 가 판정했다), 권한·존재
         * 검사는 여기서 다시 한다. 거절은 사람이 읽도록 쓴 예외다.
         *
         * @param link 호출이 주소에 실은 것
         */
        Produced produce(String userId, JsonNode link);
    }

    /** 결과가 파일인 화면 도구 — 호출은 주소만 내고, 그 주소를 읽을 때 {@link #produce} 가 돈다. */
    public interface FileTool extends McpScreenTool, FileSource {

        @Override
        default boolean openTo(String userId) {
            return true;
        }
    }

    // ── 인자 ────────────────────────────────────────────────────────────────

    static ObjectNode schema() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.putObject("properties");
        schema.put("additionalProperties", false);
        return schema;
    }

    static ObjectNode properties(ObjectNode schema) {
        return (ObjectNode) schema.get("properties");
    }

    static void formatProperty(ObjectNode schema) {
        properties(schema).putObject(ARG_FORMAT).put("type", "string")
                .put("description", "The file's format: \"csv\" (the default) or \"xlsx\".")
                .putArray("enum").add(CSV).add(XLSX);
    }

    /** @return {@link #CSV} 또는 {@link #XLSX}. 빠지면 csv 다 — quvi 화면의 내려받기와 같다. */
    static String format(Map<String, Object> arguments) {
        Object given = arguments.get(ARG_FORMAT);
        if (given == null) {
            return CSV;
        }
        String format = given instanceof String s ? s.strip().toLowerCase(Locale.ROOT) : "";
        if ("excel".equals(format)) {
            return XLSX;
        }
        if (!CSV.equals(format) && !XLSX.equals(format)) {
            throw invalid("'" + ARG_FORMAT + "' is \"csv\" or \"xlsx\"");
        }
        return format;
    }

    static String mimeOf(String format) {
        return XLSX.equals(format) ? XLSX_MIME : CSV_MIME;
    }

    static String text(Map<String, Object> arguments, String name) {
        String value = Strings.blankToNull(McpToolSupport.stringArg(arguments, name));
        if (value == null) {
            throw invalid("'" + name + "' is required");
        }
        return value;
    }

    static BusinessException invalid(String message) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, message);
    }

    /**
     * 그 사람에게 서명한 주소와 그 이름 — 결과의 {@code data} 이자 {@code resource_link} 의 재료다.
     *
     * @param link 읽을 때 {@link FileTool#produce} 가 받는 것. 도구 이름·형식은 여기서 싣는다
     */
    static ObjectNode link(McpStatelessHandles handles, String userId, String tool, String format, String baseName,
                           ObjectNode link) {
        link.put(KEY_TOOL, tool);
        link.put(KEY_FORMAT, format);
        String uri = McpExportFiles.SCHEME + handles.mint(McpStatelessHandles.KIND_FILE, McpSurface.DATA, userId, link);
        if (uri.length() > MAX_URI_CHARS) {
            throw invalid("This is too long to hand out as a file: the request does not fit in a resource address. "
                    + "Shorten the SQL or pick fewer filter values and export again.");
        }
        ObjectNode data = MAPPER.createObjectNode();
        data.put("uri", uri);
        data.put("name", baseName + "." + format);
        data.put("mimeType", mimeOf(format));
        return data;
    }

    // 파일은 MCP 의 방식으로 건넨다 — 내용은 resource_link 하나이고, 같은 것을 성공 봉투로 structuredContent 에 비춘다(글 블록을 두면
    // 내용을 글로 잇는 client 가 봉투와 주소 표지를 한 글로 받는다).
    static JsonNode linkResult(ObjectNode envelope) {
        JsonNode data = envelope.path("data");
        ObjectNode result = MAPPER.createObjectNode();
        ObjectNode link = result.putArray("content").addObject().put("type", "resource_link");
        link.put("uri", data.path("uri").asText());
        link.put("name", data.path("name").asText());
        link.put("mimeType", data.path("mimeType").asText());
        result.set("structuredContent", envelope);
        result.put("isError", false);
        return result;
    }

    // ── 편집기에서 돌린 SQL ───────────────────────────────────────────────────

    /**
     * 편집기가 돌린 SQL 의 결과 전부 — {@code /db-browse/export-query} 와 같은 {@link DbBrowseService#exportQuery} 다. 소스는 인자가
     * 아니다: ExecuteSql 이 그 문장을 돌린 소스(문장이 읽는 Semantic Table 의 소스, 없으면 그 사람의 기본 소스)를 호출 때 정해 주소에
     * 싣는다.
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class QueryTool implements FileTool {

        private final DbBrowseService dbBrowse;
        private final StatementSourcePlanner sourcePlanner;
        private final SettingService settingService;
        private final McpStatelessHandles handles;

        @Override
        public String name() {
            return QUERY;
        }

        @Override
        public String description() {
            return "For the web screen only. Hands out the rows of a SQL the editor ran as a CSV or XLSX file: the result is "
                    + "a resource_link the person reads with resources/read on this server, with their own token. The SQL "
                    + "runs again when the file is read — as the person, with their own Access Rules and Masking, on the DB "
                    + "Source ExecuteSql ran it on — up to the export's row cap; a file cut at that cap is named with "
                    + "_first<cap> before its extension.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = schema();
            properties(schema).putObject(ARG_SQL).put("type", "string")
                    .put("description", "The SQL as the editor ran it — not one edited since, or the file differs from "
                            + "the result on screen.");
            formatProperty(schema);
            schema.putArray("required").add(ARG_SQL);
            return schema;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            String sql = text(arguments, ARG_SQL);
            String format = format(arguments);
            ObjectNode link = MAPPER.createObjectNode();
            link.put(KEY_SQL, sql);
            Long source = sourcePlanner.deriveBinding(sql, userId, settingService.universeIdOf(userId));
            if (source != null) {
                link.put(KEY_SOURCE, source);
            }
            return McpExportTools.link(handles, userId, QUERY, format, "sql_result", link);
        }

        @Override
        public Produced produce(String userId, JsonNode link) {
            Long source = link.hasNonNull(KEY_SOURCE) ? link.get(KEY_SOURCE).asLong() : null;
            DbBrowseService.Export file = dbBrowse.exportQuery(userId, new SqlExportRequest(source,
                    link.path(KEY_SQL).asText(), link.path(KEY_FORMAT).asText()));
            return new Produced(file.filename(), file.contentType(), file.body());
        }
    }

    // ── 답의 항목 ─────────────────────────────────────────────────────────────

    /**
     * 데이터 에이전트 답의 항목 하나의 행 전부 — 결과 파일 링크가 여는 것과 같은
     * {@link Nl2sqlRowsFileService#fileAsViewer} 다: 물은 사람은 자기 행을, 그 답의 Universe 의 다른 사람은 그 사람의 신원으로 다시 돈
     * 행을 받는다(NR-C18). 조회 목적의 산출물 관문이 그 안에 선다 — 호출이 실은 목적은 주소에 실려 읽을 때 판정된다.
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class AnswerItemTool implements FileTool {

        private final Nl2sqlRowsFileService rowsFiles;
        private final McpStatelessHandles handles;
        private final InquiryPurposeGate inquiryPurposeGate;

        @Override
        public String name() {
            return ANSWER_ITEM;
        }

        @Override
        public String description() {
            return "For the web screen only. Hands out every row of one stored answer item as a CSV or XLSX file — the result is a resource_link the person reads with resources/read on "
                    + "this server, with their own token. The person who asked gets their own rows; anyone else in the "
                    + "answer's Universe gets the statement run again under their own Access Rules and Masking.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = schema();
            ObjectNode properties = properties(schema);
            properties.putObject(ARG_WORKFLOW_ID).put("type", "string")
                    .put("description", "The stored answer's `workflowId`.");
            properties.putObject(ARG_INDEX).put("type", "integer").put("minimum", 0)
                    .put("description", "The item's index in that answer.");
            formatProperty(schema);
            schema.putArray("required").add(ARG_WORKFLOW_ID).add(ARG_INDEX);
            return schema;
        }

        @Override
        public ObjectNode inputSchema(String userId) {
            ObjectNode tool = MAPPER.createObjectNode().put("name", ANSWER_ITEM);
            ObjectNode schema = inputSchema();
            tool.set("inputSchema", schema);
            McpInquiryPurposeArgument.declare(MAPPER, tool, inquiryPurposeGate.policyForUser(userId));
            return schema;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            String workflowId = text(arguments, ARG_WORKFLOW_ID);
            McpToolSupport.IntArg index = McpToolSupport.intArg(arguments, ARG_INDEX);
            if (index.error() != null || index.value() == null || index.value() < 0) {
                throw invalid(index.error() != null ? index.error() : "'" + ARG_INDEX + "' is required");
            }
            String format = format(arguments);
            // 받을 수 없는 항목(다른 Universe·다시 돌릴 수 없는 남의 항목·소스가 앞 행만 준 항목)에는 주소를 내지 않는다.
            if (!rowsFiles.openableAsViewer(workflowId, index.value())) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND, "There is no such answer item to download.");
            }
            ObjectNode link = MAPPER.createObjectNode();
            link.put(KEY_WORKFLOW_ID, workflowId);
            link.put(KEY_INDEX, index.value());
            if (arguments.get(McpInquiryPurposeArgument.ARG) instanceof Map<?, ?> purpose) {
                link.set(KEY_PURPOSE, MAPPER.valueToTree(purpose));
            }
            return McpExportTools.link(handles, userId, ANSWER_ITEM, format, workflowId + "-" + index.value(), link);
        }

        @Override
        public Produced produce(String userId, JsonNode link) {
            RequestAttributes carried = McpInquiryPurposeArgument.carry(inquiryPurposeGate.policyForUser(userId),
                    RequestAttributeContext.current(), ANSWER_ITEM, purposeOf(link));
            // 관문과 Access Rule 판정은 fileAsViewer 안에서 끝난다 — 흘리는 body 는 속성을 읽지 않는다.
            Nl2sqlRowsFileService.RowsFile file = RequestAttributeContext.supplyWith(carried,
                    () -> rowsFiles.fileAsViewer(link.path(KEY_WORKFLOW_ID).asText(),
                            link.path(KEY_INDEX).asInt(), XLSX.equals(link.path(KEY_FORMAT).asText())
                                    ? Nl2sqlRowsFileService.XLSX : Nl2sqlRowsFileService.CSV));
            return new Produced(file.filename(), file.contentType().toString(), file.body());
        }

        private static Map<String, Object> purposeOf(JsonNode link) {
            return link.path(KEY_PURPOSE).isObject()
                    ? Map.of(McpInquiryPurposeArgument.ARG, MAPPER.convertValue(link.get(KEY_PURPOSE), Map.class))
                    : Map.of();
        }
    }
}
