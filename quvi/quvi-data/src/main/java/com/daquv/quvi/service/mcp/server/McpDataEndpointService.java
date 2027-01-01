package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.DataEndpointVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.report.MaskedHeadRunner.Held;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportWatermarkProbe;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.mcp.server.McpToolSupport.IntArg;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Shared;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Tool;
import com.daquv.quvi.util.Hashes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_ENDPOINT_ID;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_PARAMETERS;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_PARAMS;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_TOOL;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.intArg;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;

/**
 * Data Endpoint — SELECT 를 등록하고(CreateDataEndpoint), 부를 때마다 이 사람으로 다시 돌려 최신 행을 준다(CallDataEndpoint).
 * 보고서 밖의 앱(아티팩트·캔버스)이 화면의 iframe 데이터 API 대신 쓰는 데이터 길이다.
 *
 * <p>읽기 전용이 아닌 문장도 든다 — 만들 때 운영자가 그 문장을 승인하기 전에는 부를 수 없고(PENDING), 승인한 뒤에는 부를 수 있는 사람이
 * 부르면 묻지 않고 그 사람으로 바로 돈다. 승인이 문장에 서는 자리는 만들 때 하나뿐이다.
 *
 * <p>계약: 실행 실패는 빈 결과가 아니라 오류다 — 빈 표는 "데이터가 없다" 로 읽히고 그 침묵이 이 도구의 진짜 위험이다
 * (보고서 갱신 쪽이 실패를 기존 스냅샷으로 덮는 것과 다르다). 행은 저작하는 agent 에게 가는 표본과 같이 가장 센 쪽(일반 사용자용)으로
 * 가려 나간다 — 받는 앱을 연 사람이 누구인지 이 도구는 모른다.
 *
 * <p>함정: 결과를 힙에 모으지 않는다 — SELECT 는 사람이 쓰고 데이터는 고객이 바꾸므로 결과 크기는 언제든 커진다. 앞
 * {@code limit} 행(창을 적으면 {@code offset} 뒤의 {@code limit} 행, 남기는 실행은 {@link #MAX_READ_ROWS} 행)만 들고 행 수는
 * 끝까지 센다(전체 행 수를 미리 아는 원천은 그 뒤 page 를 받지 않는다 — 창을 적은 읽기는 모든 행의 서명을 위해 끝까지 읽는다). 등록할
 * 때의 한 번 실행도 같다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpDataEndpointService {

    static final int DEFAULT_ROWS = 200;
    static final int MAX_ROWS = 1000;
    // 한 읽기가 닿는 행의 끝 — 남긴 결과가 드는 행 수이기도 하다. 그 위의 결과는 페이지를 넘겨도 끝까지 읽히지 않고 rowCount 로만 알려진다.
    static final int MAX_READ_ROWS = 10_000;
    static final String ARG_OFFSET = "offset";
    static final String RESULT_ID = "resultId";
    private static final int SAMPLE_ROWS = 5;
    private static final String UNKNOWN_ENDPOINT = "unknown endpointId — list yours with ListDataEndpoints";
    private static final String OWNER_ONLY = "only the person who made this Data Endpoint can change or delete it — "
            + "it was shared with you to call; nothing changed";
    static final String ARG_SHARE = "share";
    static final String ARG_SNAPSHOT = "snapshot";
    private static final String DIGEST_PURPOSE = "quvi-data-endpoint-result-v1";
    static final String SNAPSHOT_READ = "read";
    static final String SNAPSHOT_REFRESH = "refresh";
    static final String SNAPSHOT_SCHEDULED = "scheduled";
    static final String ARG_WATCHED = "watched";
    // 남긴 결과를 읽을 때 돌려주는 칸 — 남긴 때의 문장 지문은 내보내지 않는다.
    private static final String KEPT_FINGERPRINT = "fingerprint";
    private static final String KEPT_PAYLOAD = "payload";
    private static final String READ_REFUSES_WRITE = "this Data Endpoint changes data, and ReadDataEndpoint only reads — "
            + "nothing ran. Make the change with CallDataEndpoint";
    private static final String OPERATOR_ONLY_WRITE = "only a Universe Admin or System Admin can save a Data Endpoint "
            + "that changes data";
    private static final String OWNER_NOT_OPERATOR = "the person who made this Data Endpoint no longer holds the "
            + "Universe Admin or System Admin role, so it no longer runs and nothing ran";
    // 표본으로 차트를 그리면 나머지 행이 소리 없이 빠진다 — 숫자를 MakeDataResponse 로 쓰라는 것과 같은 무게의 약속이다.
    static final String NOTICE = "`sampleRows` are a few rows to code against, not the data. Take the rows of a chart "
            + "or a table from this endpoint — ReadDataEndpoint, or a tool that inserts its rows into a page — never "
            + "from `sampleRows` or the first rows ExecuteSql returned.";
    // 상한은 센 뒤에 더하므로 같은 사람의 등록·고치기·삭제를 줄 세운다 — 따로 세면 둘이 함께 상한을 넘는다. SQL 을 도는 동안에는
    // 쥐지 않는다.
    // instance 가 여럿이어도 서도록 DB 울타리로 세우고, 사람마다 행을 만들지 않게 64칸을 나눠 쓴다.
    private static final int OWNER_FENCES = 64;
    private static final String OWNER_FENCE_PREFIX = "data-endpoint:";
    static final int TOOL_NAME_MAX = 64;
    static final int TOOL_TITLE_MAX = 100;
    // UTF-16 단위로 센다 — UTF-8 로 3000 byte 를 넘지 않아 Saved SQL 행의 tool_description(Oracle 은 byte 로 재는 4000)에 든다.
    static final int TOOL_DESCRIPTION_MAX = 1000;
    // tools/list 를 다시 받아야 보인다 — 서버가 목록이 바뀌었다고 알리지 않으므로(listChanged 없음) 밖의 client 는 다시 붙어야 받는다.
    static final String TOOL_NOTICE = "It appears in your tools/list, and in that of anyone you share it with, as "
            + "`tool.name`: in the web chat from the next "
            + "question, and in an external MCP client after it reconnects — the server does not announce tool list "
            + "changes. The name stays as it is when the title changes.";
    static final String TOOL_REMOVED_NOTICE = "It is no longer a tool of its own: in the web chat from the next "
            + "question, and in an external MCP client after it reconnects. ReadDataEndpoint still runs it.";

    private final McpDataEndpointStore store;
    private final McpDataEndpointSqlSource sqlSource;
    private final DbSourceService dbConnectionService;
    private final MaskedHeadRunner headRunner;
    private final ObjectMapper objectMapper;
    private final SavedSqlBindingService savedSqlBindingService;
    private final FormatFieldResolver formatFieldResolver;
    private final ReportDatasetSource reportDatasetSource;
    private final TransactionTemplate transactionTemplate;
    private final SettingService settingService;
    private final LeaseService leaseService;
    private final long largeResultRows;

    public McpDataEndpointService(McpDataEndpointStore store, McpDataEndpointSqlSource sqlSource,
                                  DbSourceService dbConnectionService, MaskedHeadRunner headRunner,
                                  ObjectMapper objectMapper, SavedSqlBindingService savedSqlBindingService,
                                  FormatFieldResolver formatFieldResolver, ReportDatasetSource reportDatasetSource,
                                  TransactionTemplate transactionTemplate, SettingService settingService,
                                  LeaseService leaseService,
                                  @Value("${" + McpServer.PROPERTY_LARGE_RESULT_ROWS + ":"
                                          + McpServer.DEFAULT_LARGE_RESULT_ROWS + "}") long largeResultRows) {
        this.store = store;
        this.sqlSource = sqlSource;
        this.dbConnectionService = dbConnectionService;
        this.headRunner = headRunner;
        this.objectMapper = objectMapper;
        this.savedSqlBindingService = savedSqlBindingService;
        this.formatFieldResolver = formatFieldResolver;
        this.reportDatasetSource = reportDatasetSource;
        this.transactionTemplate = transactionTemplate;
        this.settingService = settingService;
        this.leaseService = leaseService;
        this.largeResultRows = largeResultRows;
    }

    private UniverseShareGate operatorGate;
    private ObjectProvider<ReportCrudService> reports;
    private DataEndpointScheduledRefresh scheduledRefresh;
    private McpOAuthSigningKey signingKey;
    private volatile byte[] digestKey;

    // 없으면(테스트 조립) 다시 돌려 읽는 쪽 읽기를 받지 않는다 — 쪽마다 같은 결과인지 확인할 수 없다.
    @Autowired(required = false)
    void setSigningKey(McpOAuthSigningKey signingKey) {
        this.signingKey = signingKey;
    }

    // 없으면(테스트 조립) 예약 갱신을 받지 않는다 — 규칙 없이 돌리지 않는다.
    @Autowired(required = false)
    void setScheduledRefresh(DataEndpointScheduledRefresh scheduledRefresh) {
        this.scheduledRefresh = scheduledRefresh;
    }

    private DataEndpointReportRows reportRows;

    // 없으면(테스트 조립) 옮긴 보고서의 행을 첫 결과로 올리지 않는다 — 처음 읽을 때 돈다.
    @Autowired(required = false)
    void setReportRows(DataEndpointReportRows reportRows) {
        this.reportRows = reportRows;
    }

    // 보고서 삭제가 이 class 를 늦게 받으므로(ObjectProvider) 이쪽도 늦게 받는다 — 생성자로 받으면 두 bean 이 서로를 기다린다.
    // 없으면(테스트 조립) 운영자 판정이 늘 거짓이다: Universe 공유·지정 공유·쓰기 저장을 받지 않는다.
    @Autowired(required = false)
    void setSharing(UniverseShareGate operatorGate, ObjectProvider<ReportCrudService> reports) {
        this.operatorGate = operatorGate;
        this.reports = reports;
    }

    private boolean operator(String userId) {
        return operatorGate != null && userId != null && operatorGate.isSharer(userId);
    }

    // 이 사람이 부를 수 있는 endpoint — 제 것, 또는 공유받았고 그 Universe 에 지금 선 것.
    private Optional<Endpoint> callable(String endpointId, String userId) {
        return store.loadCallable(endpointId, userId, userId == null ? null : settingService.universeIdOf(userId));
    }

    /** 이 사람이 만든 endpoint 인지 — 공유받은 것은 아니다. */
    public boolean owns(String userId, String endpointId) {
        return store.load(endpointId, userId).isPresent();
    }

    /** 이 사람이 부를 수 있는 남의 endpoint 면 그 소유자 — 제 것이거나 부를 수 없으면 null. trace 와 Audit Log 가 함께 적는다. */
    String sharedOwnerOf(String userId, String endpointId) {
        return callable(endpointId, userId).map(Endpoint::owner).filter(owner -> !owner.equals(userId)).orElse(null);
    }

    // 소유자가 아니면 그 응답 — 공유받은 사람에게는 소유자만 바꾼다고, 그 밖에는 없는 endpointId 와 같은 답.
    private JsonNode notOwned(String endpointId, String userId) {
        return toolError(callable(endpointId, userId).isPresent() ? OWNER_ONLY : UNKNOWN_ENDPOINT);
    }

    JsonNode save(String userId, Map<String, Object> args, String workflowId) {
        String question = stringArg(args, "question");
        if (question == null || question.isBlank()) {
            return toolError("'question' is required");
        }
        Definition definition;
        ToolAsked asked;
        try {
            definition = definitionOf(userId, args);
            asked = toolAskedOf(args);
            requireToolArguments(asked.wanted(), definition.parameters());
        } catch (IllegalArgumentException e) {
            log.info("[data-endpoint] 만들기 거부 (userId={}): {}", userId, e.getMessage());
            return toolError(e.getMessage());
        }
        // 쓰기는 돌려 볼 수 없다 — 표본 없이 사람에게 묻고, 승인 전에는 부를 수 없게 둔다.
        Optional<AgentWriteService.Write> write = recognizeWrite(definition, userId);
        if (write.isPresent()) {
            return saveWrite(userId, null, question, definition, asked, write.get());
        }
        // 표본 실행은 몇 분 걸릴 수 있다 — 울타리는 64칸을 여러 사람이 나눠 쓰므로 그동안 쥐면 같은 칸의 다른 사람이 선다.
        Held held;
        try {
            held = execute(definition.defaultSql(), definition.universeSourceId(), userId, workflowId, SAMPLE_ROWS);
        } catch (AccessRefusalException e) {
            return accessRefused(e, "nothing was saved: ", "만들기", null, userId);
        } catch (RuntimeException e) {
            JsonNode blocked = gateBlocked(e, "nothing was saved: ", "만들기", null, userId);
            return blocked != null ? blocked
                    : toolError("the SQL did not run, so nothing was saved: " + failureText(e, "만들기", null, userId));
        }
        return refusingTakenName("nothing was saved", () -> inOwnerFence(userId, () -> {
            dropExpiredPending(userId);
            // Saved SQL 과 endpoint 표시는 한 트랜잭션이다 — 표시가 실패하면 어느 목록에도 안 뜨는 Saved SQL 만 남는다.
            Tool[] tool = new Tool[1];
            Endpoint endpoint = transactionTemplate.execute(status -> {
                Long bookmarkId = savedSqlBindingService.saveEndpointSql(userId, definition.universeSourceId(), question,
                        definition.sqlTemplate(), definition.parameters().formatFieldsJson(objectMapper));
                Endpoint made = store.create(userId, question, bookmarkId);
                if (asked.wanted()) {
                    tool[0] = new Tool(uniqueToolName(userId, asked.title(), made.endpointId()), asked.title(),
                            asked.description());
                    store.setTool(made.endpointId(), tool[0]);
                }
                return made;
            });
            ObjectNode out = registered(endpoint, definition, held);
            describeTool(out, tool[0], asked.wanted(), false);
            return toolOk(serialize(out));
        }));
    }

    /**
     * {@code tool} 인자 — 없으면 그대로 두라는 것, null 이면 도구에서 내리라는 것, 객체면 도구로 세우라는 것이다.
     *
     * @throws IllegalArgumentException 객체 모양이 틀렸을 때. 문구는 호출자에게 간다
     */
    private static ToolAsked toolAskedOf(Map<String, Object> args) {
        if (!args.containsKey(ARG_TOOL)) {
            return new ToolAsked(false, null, null);
        }
        Object raw = args.get(ARG_TOOL);
        if (raw == null) {
            return new ToolAsked(true, null, null);
        }
        if (!(raw instanceof Map<?, ?> tool)) {
            throw new IllegalArgumentException("'tool' must be an object with `title` and `description`, or null");
        }
        String title = tool.get("title") instanceof String t ? t.strip() : null;
        String description = tool.get("description") instanceof String d ? d.strip() : null;
        if (title == null || title.isEmpty() || title.length() > TOOL_TITLE_MAX) {
            throw new IllegalArgumentException("'tool.title' must be 1 to " + TOOL_TITLE_MAX + " characters");
        }
        if (description == null || description.isEmpty() || description.length() > TOOL_DESCRIPTION_MAX) {
            throw new IllegalArgumentException("'tool.description' must be 1 to " + TOOL_DESCRIPTION_MAX
                    + " characters");
        }
        return new ToolAsked(true, title, description);
    }

    /** @param given 인자가 있었다 · title 이 null 이면 내리라는 것 */
    private record ToolAsked(boolean given, String title, String description) {
        boolean wanted() {
            return given && title != null;
        }
    }

    // 도구의 인자는 파라미터와 limit 이 한 객체에 나란히 선다 — limit 이라는 파라미터는 행 수와 구분되지 않는다.
    private void requireToolArguments(boolean tool, SavedSqlParameters parameters) {
        if (tool && parameters.schema(objectMapper).path("properties").has(TOOL_ARG_LIMIT)) {
            throw new IllegalArgumentException("a Data Endpoint that is a tool cannot have a parameter named '"
                    + TOOL_ARG_LIMIT + "' — the tool takes `limit` as its row count; rename the parameter");
        }
    }

    private static final String TOOL_ARG_LIMIT = "limit";

    // 소유자의 울타리 안에서 부른다 — 이름의 겹침은 그 사람의 endpoint 사이에서만 본다.
    private String uniqueToolName(String owner, String title, String self) {
        String base = McpDataEndpointCatalog.TOOL_NAME_PREFIX + McpCustomContext.slug(title, "endpoint",
                TOOL_NAME_MAX - McpDataEndpointCatalog.TOOL_NAME_PREFIX.length());
        Set<String> taken = new HashSet<>();
        for (Endpoint e : store.list(owner)) {
            if (e.tool() != null && !e.endpointId().equals(self)) {
                taken.add(e.tool().name());
            }
        }
        return freeToolName(base, taken);
    }

    /** {@code base} 가 {@code taken} 에 있으면 {@code -2}, {@code -3}, … 을 붙여 {@link #TOOL_NAME_MAX} 안에서 비어 있는 이름. */
    public static String freeToolName(String base, Set<String> taken) {
        String name = base;
        for (int n = 2; taken.contains(name); n++) {
            String suffix = "-" + n;
            String head = base.length() + suffix.length() > TOOL_NAME_MAX
                    ? base.substring(0, TOOL_NAME_MAX - suffix.length()).replaceAll("-+$", "") : base;
            name = head + suffix;
        }
        return name;
    }

    /**
     * @param changed 이 호출이 도구를 세우거나 고쳤다 — 그때만 언제 보이는지를 알린다
     * @param removed 이 호출이 도구에서 내렸다
     */
    private void describeTool(ObjectNode out, Tool tool, boolean changed, boolean removed) {
        if (tool != null) {
            out.set(ARG_TOOL, toolNode(tool));
        }
        if (tool != null && changed) {
            out.put("toolNotice", TOOL_NOTICE);
        } else if (removed) {
            out.put("toolNotice", TOOL_REMOVED_NOTICE);
        }
    }

    private ObjectNode toolNode(Tool tool) {
        return objectMapper.createObjectNode().put("name", tool.name()).put("title", tool.title())
                .put("description", tool.description());
    }

    /**
     * 이 사람의 도구로 선 endpoint — tools/list 에 그 이름으로 낸다. 설명은 그 사람이 쓴 설명에 무엇을 돌려주는지를 붙이고, 입력은
     * endpoint 의 파라미터와 {@code limit} 이다. 저장 SQL 을 잃은 endpoint 는 내지 않는다.
     */
    List<ObjectNode> toolsOf(String userId) {
        List<ObjectNode> tools = new ArrayList<>();
        for (Endpoint endpoint : listedTools(userId)) {
            String whose = endpoint.owner().equals(userId) ? "your Data Endpoint"
                    : "the Data Endpoint " + endpoint.owner() + " shared with you,";
            ObjectNode schema;
            try {
                schema = storedOf(endpoint).parameters.schema(objectMapper);
            } catch (MissingSql e) {
                log.warn("[data-endpoint] 도구로 선 endpoint 의 저장 SQL 이 없다 (endpointId={}, userId={})",
                        endpoint.endpointId(), userId);
                continue;
            }
            Tool tool = endpoint.tool();
            ObjectNode node = objectMapper.createObjectNode();
            node.put("name", tool.name());
            node.put("title", tool.title());
            if (endpoint.writes()) {
                // 주인이 쓴 설명(1000자까지)보다 앞에 둔다 — 에이전트가 그 설명부터 읽고 행을 읽는 도구로 여겨 부르면 그대로 데이터가 바뀐다.
                node.put("description", "Changes data: each call runs it at once, as you, and asks no one — call it "
                        + "only to make the change it describes, never to read rows. " + described(tool)
                        + "Runs " + whose + " \"" + tool.title() + "\" — a statement that is not read-only, "
                        + "approved when it was saved — the same as CallDataEndpoint with endpointId "
                        + endpoint.endpointId() + ": returns `applied`, `message` and `statements` (`rowsChanged` per "
                        + "statement); if the rows changed pass the DB Source's result row cap, the whole run rolls "
                        + "back. A value that does not fit a parameter is refused and nothing runs.");
            } else {
                ObjectNode limit = ((ObjectNode) schema.path("properties")).putObject(TOOL_ARG_LIMIT);
                limit.put("type", "integer");
                limit.put("minimum", 1);
                limit.put("maximum", MAX_ROWS);
                limit.put("default", DEFAULT_ROWS);
                limit.put("description", "Most rows to return. `truncated` in the response says whether more existed.");
                node.put("description", described(tool) + "Runs " + whose + " \"" + tool.title()
                        + "\" again now, as you, and returns its current rows — the same as CallDataEndpoint with "
                        + "endpointId " + endpoint.endpointId() + ": `columns`, `rows` (at most `limit`), `rowCount` "
                        + "(all rows), `truncated` and `executedAt`. Masked columns come back masked as for an ordinary "
                        + "user. A value that does not fit a parameter is refused and nothing runs.");
            }
            node.set("inputSchema", schema);
            tools.add(node);
        }
        return tools;
    }

    // 설명 없이 옮겨진 옛 도구도 있다 — 없으면 무엇을 돌려주는지만 낸다.
    private static String described(Tool tool) {
        String description = tool.description();
        return description == null || description.isBlank() ? "" : description + "\n\n";
    }

    /** 이 사람의 tools/list 에 선 이름이 가리키는 endpoint. 그 목록에 없는 이름이면 null. */
    String endpointOfTool(String userId, String toolName) {
        if (userId == null || toolName == null) {
            return null;
        }
        for (Endpoint endpoint : listedTools(userId)) {
            if (endpoint.tool().name().equals(toolName)) {
                return endpoint.endpointId();
            }
        }
        return null;
    }

    /**
     * 도구로 받은 인자 — {@code limit} 과 Orchestrator 가 싣는 turn 표시 밖의 것은 모두 파라미터의 값이다. CallDataEndpoint 의
     * 인자로 바꾼다.
     */
    static Map<String, Object> callArgumentsOf(String endpointId, Map<String, Object> toolArguments) {
        Map<String, Object> params = new LinkedHashMap<>(toolArguments);
        Map<String, Object> call = new LinkedHashMap<>();
        call.put(ARG_ENDPOINT_ID, endpointId);
        // turn 표시는 CallDataEndpoint 의 인자 자리에 그대로 둔다 — params 로 섞이면 값 검증이 거절하고, 행위자·묻는 길이 사람의 turn 으로 읽힌다.
        for (String own : List.of(TOOL_ARG_LIMIT, McpDataPlaneService.ARG_STARTER_CHECK)) {
            Object value = params.remove(own);
            if (value != null) {
                call.put(own, value);
            }
        }
        call.put(ARG_PARAMS, params);
        return call;
    }

    /** 정의를 통째로 바꾼다 — id 는 그대로라 그것을 부르는 앱은 다음 호출부터 새 정의를 받는다. 돌지 않으면 아무것도 바뀌지 않는다. */
    JsonNode update(String userId, Map<String, Object> args, String workflowId) {
        String endpointId = stringArg(args, ARG_ENDPOINT_ID);
        if (store.load(endpointId, userId).isEmpty()) {
            return notOwned(endpointId, userId);
        }
        if (args.containsKey(ARG_SHARE)) {
            return share(userId, endpointId, args);
        }
        Definition definition;
        ToolAsked toolAsked;
        try {
            definition = definitionOf(userId, args);
            toolAsked = toolAskedOf(args);
            boolean toolAfter = toolAsked.given() ? toolAsked.wanted()
                    : store.load(endpointId, userId).map(Endpoint::tool).isPresent();
            requireToolArguments(toolAfter, definition.parameters());
        } catch (IllegalArgumentException e) {
            log.info("[data-endpoint] 고치기 거부 (endpointId={}, userId={}): {}", endpointId, userId, e.getMessage());
            return toolError(e.getMessage() + " — the endpoint is unchanged");
        }
        // 고친 쓰기는 다시 승인 전으로 돌아가 묻는다 — 앞의 승인은 앞의 문장의 것이다.
        Optional<AgentWriteService.Write> write = recognizeWrite(definition, userId);
        if (write.isPresent()) {
            return saveWrite(userId, endpointId, stringArg(args, "question"), definition, toolAsked, write.get());
        }
        Held held;
        try {
            held = execute(definition.defaultSql(), definition.universeSourceId(), userId, workflowId, SAMPLE_ROWS);
        } catch (AccessRefusalException e) {
            return accessRefused(e, "the endpoint is unchanged: ", "고치기", endpointId, userId);
        } catch (RuntimeException e) {
            JsonNode blocked = gateBlocked(e, "the endpoint is unchanged: ", "고치기", endpointId, userId);
            return blocked != null ? blocked : toolError("the SQL did not run, so the endpoint is unchanged: "
                    + failureText(e, "고치기", endpointId, userId));
        }
        String fields = definition.parameters().formatFieldsJson(objectMapper);
        return refusingTakenName("the endpoint is unchanged", () -> inOwnerFence(userId, () -> {
            // 실행하는 동안 지워졌을 수 있다 — 울타리 안에서 다시 읽어, 지운 endpoint 를 되살리지 않는다.
            Endpoint endpoint = store.load(endpointId, userId).orElse(null);
            if (endpoint == null) {
                return toolError(UNKNOWN_ENDPOINT);
            }
            String asked = stringArg(args, "question");
            String question = asked == null || asked.isBlank() ? endpoint.question() : asked;
            Tool[] tool = new Tool[] {endpoint.tool()};
            // 한 트랜잭션이다 — Saved SQL 만 바뀌고 질문 쓰기가 실패하면, 실패를 받은 앱이 다음 호출부터 새 정의를 받는다.
            transactionTemplate.executeWithoutResult(status -> {
                savedSqlBindingService.updateEndpointSql(endpoint.bookmarkId(), userId, definition.universeSourceId(),
                        question, definition.sqlTemplate(), fields);
                store.update(endpoint.endpointId(), question);
                // 고친 문장은 보고서가 보여 주던 행의 것이 아니다.
                if (reportRows != null && reportRows.isMark(store.snapshot(endpoint.endpointId()))) {
                    store.clearSnapshot(endpoint.endpointId());
                }
                if (endpoint.writes()) {
                    store.clearWrite(endpoint.endpointId());
                }
                if (toolAsked.given() && !toolAsked.wanted()) {
                    store.clearTool(endpoint.endpointId());
                    tool[0] = null;
                } else if (toolAsked.wanted()) {
                    // 처음 붙인 이름은 그대로다 — 제목을 고쳐도 그 이름으로 부르던 client 가 이어 부른다.
                    String name = endpoint.tool() != null ? endpoint.tool().name()
                            : uniqueToolName(userId, toolAsked.title(), endpoint.endpointId());
                    tool[0] = new Tool(name, toolAsked.title(), toolAsked.description());
                    store.setTool(endpoint.endpointId(), tool[0]);
                }
            });
            ObjectNode out = registered(endpoint, definition, held);
            describeTool(out, tool[0], toolAsked.wanted(),
                    toolAsked.given() && !toolAsked.wanted() && endpoint.tool() != null);
            return toolOk(serialize(out));
        }));
    }

    JsonNode run(String userId, Map<String, Object> args, String workflowId) {
        return run(userId, args, workflowId, false);
    }

    /** ReadDataEndpoint — {@link #run} 과 같되 쓰는 endpoint 는 돌리지 않고 거절한다. */
    JsonNode read(String userId, Map<String, Object> args, String workflowId) {
        return run(userId, args, workflowId, true);
    }

    // readsOnly 의 거절은 쓰기를 돌리기로 가르는 바로 그 자리에서 한다 — 읽는 도구가 쓰는 길로 새는 곳이 없다.
    private JsonNode run(String userId, Map<String, Object> args, String workflowId, boolean readsOnly) {
        Endpoint endpoint = callable(stringArg(args, ARG_ENDPOINT_ID), userId).orElse(null);
        if (endpoint == null) {
            return toolError("unknown endpointId — save one with CreateDataEndpoint or list yours with ListDataEndpoints");
        }
        if (endpoint.writes()) {
            if (readsOnly) {
                return toolError(READ_REFUSES_WRITE);
            }
            return runWriteCall(endpoint.endpointId(), userId, args.get(ARG_PARAMS));
        }
        IntArg requested = intArg(args, "limit");
        if (requested.error() != null) {
            return toolError(requested.error());
        }
        IntArg requestedOffset = intArg(args, ARG_OFFSET);
        if (requestedOffset.error() != null) {
            return toolError(requestedOffset.error() + "; nothing ran");
        }
        Window window = windowOf(requested.value(), requestedOffset.value());
        if (window.error() != null) {
            return toolError(window.error());
        }
        Stored stored;
        String sql;
        try {
            stored = storedOf(endpoint);
            sql = stored.bound(SavedSqlParameters.overrides(objectMapper, args.get(ARG_PARAMS)));
        } catch (IllegalArgumentException | BusinessException e) {
            return toolError("'params' was refused, so nothing ran: " + e.getMessage());
        } catch (MissingSql e) {
            return toolError(e.getMessage());
        }
        String asked = args.get(ARG_SNAPSHOT) == null ? null : String.valueOf(args.get(ARG_SNAPSHOT));
        if (asked != null && !SNAPSHOT_READ.equals(asked) && !SNAPSHOT_REFRESH.equals(asked)
                && !SNAPSHOT_SCHEDULED.equals(asked)) {
            return toolError("'snapshot' is \"read\", \"refresh\" or \"scheduled\", or left out");
        }
        if (SNAPSHOT_SCHEDULED.equals(asked)) {
            if (window.paged()) {
                return toolError("'" + ARG_OFFSET + "' reads a window of a result, and \"scheduled\" refreshes the kept "
                        + "result without reading it; nothing ran");
            }
            return scheduled(endpoint, stored, sql, userId, args, window.limit(), workflowId);
        }
        // 주인의 결과는 주인에게만, 값을 넣지 않은 부름에만 — 받은 사람은 늘 제 권한으로 다시 돈다(CR-I20), 값을 넣은 부름은
        // 그 값의 행이라 남긴 결과를 바꾸지 않는다(CR-I9).
        boolean kept = asked != null && endpoint.owner().equals(userId) && noValues(args.get(ARG_PARAMS));
        if (!kept && window.paged() && digestKey() == null) {
            return toolError("this server cannot read a result in windows, so nothing ran — leave out '" + ARG_OFFSET
                    + "'");
        }
        try {
            if (!kept) {
                ObjectNode out = snapshot(endpoint, stored, sql, userId, window, workflowId);
                if (asked != null) {
                    out.put("fromSnapshot", false);
                }
                return toolOk(serialize(out));
            }
            String fingerprint = fingerprintOf(sql, stored);
            if (SNAPSHOT_READ.equals(asked)) {
                // 남긴 결과는 실행을 거치지 않으므로 실행의 Universe gate 를 여기서 건다.
                requireStandsIn(stored, userId);
                ObjectNode held = keptOf(endpoint.endpointId(), fingerprint);
                if (held == null) {
                    held = fromReport(endpoint, stored, fingerprint);
                }
                if (held != null && holds(held, window)) {
                    return toolOk(serialize(cut(held, window)));
                }
            }
            // 남기는 것은 읽기가 닿는 끝까지다 — 창 하나가 아니라, 다음 창을 같은 결과에서 자르도록.
            ObjectNode out = snapshot(endpoint, stored, sql, userId, Window.whole(), workflowId);
            keep(endpoint.endpointId(), fingerprint, out);
            ObjectNode answer = cut(out, window);
            answer.put("fromSnapshot", false);
            return toolOk(serialize(answer));
        } catch (AccessRefusalException e) {
            return accessRefused(e, "", "부르기", endpoint.endpointId(), userId);
        } catch (RuntimeException e) {
            JsonNode blocked = gateBlocked(e, "", "부르기", endpoint.endpointId(), userId);
            return blocked != null ? blocked
                    : toolError("the endpoint failed to run: " + failureText(e, "부르기", endpoint.endpointId(), userId));
        }
    }

    /**
     * 한 부름이 돌려줄 행의 창 — {@code offset} 부터 {@code limit} 행. {@code paged} 는 호출자가 {@code offset} 을 적었다는 뜻이고,
     * 그때만 응답이 {@code offset} 과 {@code resultId} 를 싣는다.
     */
    private record Window(int offset, int limit, boolean paged, String error) {

        static Window whole() {
            return new Window(0, MAX_READ_ROWS, false, null);
        }
    }

    private static Window windowOf(Integer requestedLimit, Integer requestedOffset) {
        int limit = requestedLimit == null ? DEFAULT_ROWS : Math.max(1, Math.min(requestedLimit, MAX_ROWS));
        if (requestedOffset == null) {
            return new Window(0, limit, false, null);
        }
        if (requestedOffset < 0 || requestedOffset >= MAX_READ_ROWS) {
            return new Window(0, limit, true, "'" + ARG_OFFSET + "' is 0 to " + (MAX_READ_ROWS - 1) + " — a call reaches "
                    + "only the first " + MAX_READ_ROWS + " rows of a result; narrow the SELECT to read further. "
                    + "Nothing ran");
        }
        return new Window(requestedOffset, Math.min(limit, MAX_READ_ROWS - requestedOffset), true, null);
    }

    // 남긴 결과가 이 창의 행을 다 들고 있는가 — 읽기가 닿는 끝보다 적게 남은 결과(이 끝이 생기기 전의 것)는 창을 채우지 못한다.
    private static boolean holds(ObjectNode kept, Window window) {
        long end = Math.min(kept.path("rowCount").asLong(), (long) window.offset() + window.limit());
        return kept.path("rows").size() >= end;
    }

    private byte[] digestKey() {
        byte[] key = digestKey;
        if (key == null && signingKey != null) {
            key = signingKey.derive(DIGEST_PURPOSE);
            digestKey = key;
        }
        return key;
    }

    /**
     * 주인의 배경 갱신 — 사람이 기다리지 않는 갱신이라 보고서의 자동 갱신 규칙을 지킨다: 창 밖이면, 그 실행 좌표의 배경 갱신이 상한만큼
     * 돌고 있으면, 감시 대상의 watermark 가 남긴 결과의 것과 같으면 돌지 않고 그 까닭을 낸다. 돌지 않은 것은 실패가 아니다.
     */
    private JsonNode scheduled(Endpoint endpoint, Stored stored, String sql, String userId, Map<String, Object> args,
                               int limit, String workflowId) {
        if (!endpoint.owner().equals(userId) || !noValues(args.get(ARG_PARAMS))) {
            return toolError("'snapshot' \"scheduled\" refreshes the kept result in the background, so only the "
                    + "endpoint's owner calls it, without 'params'; nothing ran");
        }
        List<String> watched = watchedArg(args.get(ARG_WATCHED));
        if (watched == null) {
            return toolError("'" + ARG_WATCHED + "' is a list of table names; nothing ran");
        }
        if (scheduledRefresh == null) {
            return toolError("this server does not run scheduled refreshes; nothing ran");
        }
        String outside = scheduledRefresh.outsideWindow();
        if (outside != null) {
            return skipped(endpoint, outside);
        }
        try {
            DbSource connection = connectionFor(stored, userId);
            Optional<DataEndpointScheduledRefresh.Slot> slot = scheduledRefresh.reserve(connection);
            if (slot.isEmpty()) {
                return skipped(endpoint, scheduledRefresh.busy());
            }
            try (DataEndpointScheduledRefresh.Slot held = slot.get()) {
                String fingerprint = fingerprintOf(sql, stored);
                String watermark;
                try {
                    watermark = watched.isEmpty() ? null : scheduledRefresh.watermark(stored.universeId, sql,
                            connection, watched, workflowId, userId);
                } catch (IllegalArgumentException | ReportWatermarkProbe.Failure e) {
                    log.warn("[data-endpoint] 감시 대상을 재지 못함 (endpointId={}): {}", endpoint.endpointId(),
                            e.toString());
                    return toolError("the watched tables could not be checked, so nothing ran: " + e.getMessage());
                }
                if (watermark != null && watermark.equals(keptWatermarkOf(endpoint.endpointId(), fingerprint))) {
                    return skipped(endpoint, "the tables it watches have not changed since its kept result");
                }
                ObjectNode out = snapshot(endpoint, stored, sql, userId, Window.whole(), workflowId);
                keep(endpoint.endpointId(), fingerprint, out, watermark);
                ObjectNode answer = cut(out, new Window(0, limit, false, null));
                answer.put("fromSnapshot", false);
                return toolOk(serialize(answer));
            }
        } catch (AccessRefusalException e) {
            return accessRefused(e, "", "부르기", endpoint.endpointId(), userId);
        } catch (RuntimeException e) {
            JsonNode blocked = gateBlocked(e, "", "부르기", endpoint.endpointId(), userId);
            return blocked != null ? blocked
                    : toolError("the endpoint failed to run: " + failureText(e, "부르기", endpoint.endpointId(), userId));
        }
    }

    private JsonNode skipped(Endpoint endpoint, String why) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put(ARG_ENDPOINT_ID, endpoint.endpointId());
        out.put("skipped", "not refreshed: " + why + " — the kept result stays and the next scheduled run tries "
                + "again");
        return toolOk(serialize(out));
    }

    // 없으면 빈 목록, 목록이 아니면 null.
    private static List<String> watchedArg(Object value) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> items)) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof String name)) {
                return null;
            }
            if (!name.isBlank()) {
                out.add(name.strip());
            }
        }
        return out;
    }

    private static boolean noValues(Object params) {
        return params == null || (params instanceof Map<?, ?> m && m.isEmpty());
    }

    // 정의가 바뀌면 남긴 결과는 다른 문장의 것이다 — 같은 문장·같은 실행 소스일 때만 읽는다.
    private static String fingerprintOf(String sql, Stored stored) {
        return Hashes.sha256Hex(sql + "\n" + stored.universeSourceId);
    }

    // 실패한 부름은 남긴 결과를 건드리지 않는다 — 이 메서드는 실행이 끝난 뒤에만 불린다. 남기지 못해도 방금 받은 행은 낸다.
    private void keep(String endpointId, String fingerprint, ObjectNode out) {
        keep(endpointId, fingerprint, out, null);
    }

    private void keep(String endpointId, String fingerprint, ObjectNode out, String watermark) {
        ObjectNode held = objectMapper.createObjectNode();
        held.put(KEPT_FINGERPRINT, fingerprint);
        held.set(KEPT_PAYLOAD, out);
        try {
            store.keepSnapshot(endpointId, serialize(held), fitWatermark(endpointId, watermark));
        } catch (RuntimeException e) {
            log.warn("[data-endpoint] 결과를 남기지 못함 (endpointId={}): {}", endpointId, e.toString());
        }
    }

    // 같은 문장으로 남긴 결과의 watermark — 없거나 다른 문장의 것이면 null.
    private String keptWatermarkOf(String endpointId, String fingerprint) {
        String text = store.snapshot(endpointId);
        if (text == null) {
            return null;
        }
        try {
            JsonNode held = objectMapper.readTree(text);
            return fingerprint.equals(held.path(KEPT_FINGERPRINT).asText(null)) ? store.keptWatermark(endpointId)
                    : null;
        } catch (IOException e) {
            return null;
        }
    }

    // 지문은 비교에만 쓰는 값이라 잘라 둘 수 없다 — 칸을 넘으면 기준을 남기지 않고, 다음 예약 갱신이 돈다.
    private static String fitWatermark(String endpointId, String watermark) {
        if (watermark == null || watermark.length() <= SavedSql.MAX_ENDPOINT_WATERMARK) {
            return watermark;
        }
        log.warn("[data-endpoint] watermark 기준값이 저장 칸을 넘어 남기지 않음 (endpointId={}, length={})", endpointId,
                watermark.length());
        return null;
    }

    /**
     * 옮긴 보고서가 마지막으로 보여 주던 행으로 첫 결과를 채운다 — 남긴 결과 칸이 그 보고서를 가리키는 표시일 때만, 소유자의 첫 읽기에서. 읽지
     * 못하면 없는 것과 같다: 부른 쪽이 돌려서 남긴다. 보고서 행은 SQL 을 돌리지 않고 읽으므로 앞 {@link #MAX_READ_ROWS} 행만 든다 — 그 위는 돌린
     * 결과와 같이 {@code truncated} 와 전체 {@code rowCount} 로 말한다.
     */
    private ObjectNode fromReport(Endpoint endpoint, Stored stored, String fingerprint) {
        if (reportRows == null) {
            return null;
        }
        try {
            Optional<DataEndpointReportRows.Source> source = reportRows.sourceOf(store.snapshot(endpoint.endpointId()));
            if (source.isEmpty()) {
                return null;
            }
            Optional<DataEndpointReportRows.Rows> read = reportRows.read(source.get(), endpoint.owner(), MAX_READ_ROWS);
            if (read.isEmpty()) {
                return null;
            }
            DataEndpointReportRows.Rows held = read.get();
            ObjectNode out = objectMapper.createObjectNode();
            out.put(ARG_ENDPOINT_ID, endpoint.endpointId());
            if (!stored.parameters.isEmpty()) {
                out.set(ARG_PARAMETERS, stored.parameters.schema(objectMapper));
            }
            out.set("columns", columnsOf(held.rows()));
            out.put("rowCount", held.total());
            markLarge(out, held.total());
            out.put("truncated", held.total() > held.rows().rowCount());
            // executedAt 은 쪽을 읽는 사이 결과가 바뀌었는지 가리는 resultId 의 근거다(cut) — 모르면 지금을 남겨 이 결과 동안 그대로다.
            out.put("executedAt", (held.writtenAt() != null ? held.writtenAt() : Instant.now()).toString());
            // 보고서가 저장해 둔 것이 이미 사용자용 사본이다 — 돌린 결과의 disclose 와 같은 칸이다.
            if (held.accessRules() != null && !held.accessRules().isEmpty()) {
                out.set("accessRules", objectMapper.valueToTree(held.accessRules()));
            }
            if (!held.notices().isEmpty()) {
                out.putObject("notices").set("access", objectMapper.valueToTree(held.notices()));
            }
            out.set("rows", rowsOf(held.rows(), MAX_READ_ROWS));
            // 남기지 못해도 읽은 행은 낸다 — 표시가 남아 다음 읽기가 다시 채운다.
            keep(endpoint.endpointId(), fingerprint, out);
            ObjectNode answer = out.deepCopy();
            answer.put("fromSnapshot", true);
            return answer;
        } catch (RuntimeException e) {
            log.warn("[data-endpoint] 옮긴 보고서의 행을 첫 결과로 읽지 못함 — 다시 돈다 (endpointId={}): {}",
                    endpoint.endpointId(), e.toString());
            return null;
        }
    }

    private ObjectNode keptOf(String endpointId, String fingerprint) {
        String text = store.snapshot(endpointId);
        if (text == null) {
            return null;
        }
        try {
            JsonNode held = objectMapper.readTree(text);
            if (!fingerprint.equals(held.path(KEPT_FINGERPRINT).asText(null)) || !held.path(KEPT_PAYLOAD).isObject()) {
                return null;
            }
            ObjectNode out = (ObjectNode) held.get(KEPT_PAYLOAD);
            out.put("fromSnapshot", true);
            return out;
        } catch (IOException e) {
            log.warn("[data-endpoint] 남긴 결과를 읽지 못함 — 다시 돈다 (endpointId={}): {}", endpointId, e.toString());
            return null;
        }
    }

    // 남긴 결과는 행을 MAX_READ_ROWS 까지 든다 — 부른 쪽의 창으로 자르고 truncated 를 그에 맞춘다. 창을 적은 부름의 resultId 는 남긴
    // 결과가 언제 것인가(executedAt)다: 쪽을 읽는 사이 남긴 결과가 바뀌면 값이 달라져 읽는 쪽이 처음부터 다시 읽는다.
    private static ObjectNode cut(ObjectNode out, Window window) {
        JsonNode rows = out.path("rows");
        ObjectNode copy = out.deepCopy();
        ArrayNode shown = copy.putArray("rows");
        for (int i = window.offset(); i < rows.size() && i < window.offset() + window.limit(); i++) {
            shown.add(rows.get(i));
        }
        copy.put("truncated", out.path("rowCount").asLong() > (long) window.offset() + window.limit());
        if (window.paged()) {
            copy.put(ARG_OFFSET, window.offset());
            copy.put(RESULT_ID, out.path("executedAt").asText(""));
        }
        return copy;
    }

    // 권한 셰이핑의 거부는 실행 실패가 아니라 정책 응답이다 — 같은 표면의 ExecuteSql 이 같은 거부에 내는 등급 봉투
    // (access_column_denied·access_rejected)로 낸다. "돌지 못했다" 로 읽히면 밖의 agent 는 원인 layer 를 짚지 못하고 같은 SQL 을
    // 고쳐 쓴다. 사유는 막힌 table 이름을 싣지 않는다.
    private JsonNode accessRefused(AccessRefusalException e, String outcome, String action, String endpointId,
                                   String userId) {
        log.info("[data-endpoint] {} 권한 거부 [{}] (endpointId={}, userId={}): {}", action, e.getCode(), endpointId,
                userId, e.getMessage());
        return toolError(ToolResponse.error(e.getCode(), outcome + e.getMessage()));
    }

    // Query Guard 의 BLOCK 도 실행 실패가 아니라 거절이다 — 맨 거절은 같은 SQL 의 재시도를 부르므로, agent SQL·SQL 편집기와 같은
    // 거절(근거와 이 DB Source 에서 통과한 가장 가까운 안전 SQL)로 낸다. BLOCK 이 아니면 null.
    private JsonNode gateBlocked(RuntimeException e, String outcome, String action, String endpointId, String userId) {
        if (!(e instanceof FederationException fe) || fe.getGateDecision() == null) {
            return null;
        }
        log.info("[data-endpoint] {} Query Guard 차단 (endpointId={}, userId={}): {}", action, endpointId, userId,
                fe.getMessage());
        AgentSqlService.Refusal refusal = AgentSqlService.blocked(fe.getGateDecision());
        return toolError(ToolResponse.error(refusal.code(), outcome + refusal.getMessage()));
    }

    // 거절(4xx·인자 오류 — DB 의 문장 거부 포함)은 agent 가 SQL 을 고칠 단서라 그 문장 그대로 낸다. 그 밖(federation 적재·
    // substrate·DB Proxy 전송)의 원문은 내부 주소·경로를 실어 밖의 client 에 내지 않는다 — 일반 문장과 오류 ID 만 내고, 원문은
    // 그 ID 를 단 ERROR 줄에만 남긴다.
    private static String failureText(RuntimeException e, String action, String endpointId, String userId) {
        if (McpToolSupport.isRefusal(e)) {
            log.info("[data-endpoint] {} 거절 — SQL 이 돌지 않음 (endpointId={}, userId={}): {}", action, endpointId,
                    userId, McpToolSupport.loggableRefusal(e));
        } else {
            log.error("[data-endpoint] {} 실패 [오류 ID: {}] (endpointId={}, userId={})", action,
                    AgentExceptions.currentReferenceId(), endpointId, userId, e);
        }
        return McpToolSupport.errorText(e);
    }

    /**
     * MCP 밖(Orchestrator 의 WriteFile)이 쓰는 같은 실행 — CallDataEndpoint 가 기본값으로 내는 payload 그대로다.
     *
     * @throws UnknownEndpoint 없거나 남의 endpoint
     * @throws RuntimeException SQL 이 돌지 않을 때 — 빈 결과로 삼키지 않는다
     */
    public ObjectNode snapshotOf(String userId, String endpointId, Integer limit, String workflowId) {
        Endpoint endpoint = store.load(endpointId, userId).orElseThrow(() -> new UnknownEndpoint(endpointId));
        if (endpoint.writes()) {
            return writePlaceholder(endpoint, userId);
        }
        Stored stored = storedOf(endpoint);
        return snapshot(endpoint, stored, stored.bound(Map.of()), userId, windowOf(limit, null), workflowId);
    }

    /**
     * 이 사람의 endpoint — 남의 것은 없는 것과 같다. {@code sql} 은 파라미터를 기본값으로 채운 문장이다: 받는 쪽(Canvas 초안)은
     * 그것을 그대로 돌린다. 저장 SQL 을 잃은 endpoint 는 SQL 이 없다.
     */
    public Optional<Endpoint> find(String userId, String endpointId) {
        return store.load(endpointId, userId).map(endpoint -> {
            String sql;
            try {
                // 쓰기는 dataset 이 되지 않는다 — dataset 은 읽는 길로 다시 돈다. 쓰기는 보고서가 quvi.write 로 부른다.
                sql = endpoint.writes() ? null : storedOf(endpoint).bound(Map.of());
            } catch (MissingSql e) {
                sql = null;
            }
            return new Endpoint(endpoint.endpointId(), endpoint.owner(), endpoint.question(), sql,
                    endpoint.universeSourceId(), endpoint.bookmarkId(), endpoint.createdAt(), endpoint.updatedAt());
        });
    }

    /** 지운 보고서에 끼워 있던 endpoint 를 주인의 줄 안에서 지운다 — 줄 밖의 고치기가 지우는 중인 endpoint 를 고쳐 쓰지 않게. */
    public List<String> deleteLeftByReport(String owner, Collection<String> endpointIds, Supplier<Set<String>> stillEmbedded) {
        return inOwnerFence(owner, () -> store.deleteLeftByReport(owner, endpointIds, stillEmbedded));
    }

    // 본문은 제 트랜잭션 안에서 돌고 commit 과 함께 울타리가 풀린다 — 호출자의 트랜잭션이 있어도 거기에 끼지 않는다.
    private <T> T inOwnerFence(String owner, Supplier<T> body) {
        TransactionTemplate own = new TransactionTemplate(transactionTemplate.getTransactionManager());
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return own.execute(status -> {
            leaseService.fence(OWNER_FENCE_PREFIX + Math.floorMod(owner.hashCode(), OWNER_FENCES));
            return body.get();
        });
    }

    // 울타리는 행을 만들지 못하면 잠그지 않고 진행한다 — 그때 같은 이름을 고른 두 등록 중 진 쪽은 선점에서 물러나 아무것도 남기지 않는다.
    private <T> T refusingTakenName(String unchanged, Supplier<T> body) {
        try {
            return body.get();
        } catch (McpDataEndpointStore.ToolNameTaken e) {
            log.info("[data-endpoint] 도구 이름 선점에서 짐: {}", e.getMessage());
            @SuppressWarnings("unchecked")
            T refused = (T) toolError(e.getMessage() + ", so " + unchanged + " — call again");
            return refused;
        }
    }

    public static final class UnknownEndpoint extends RuntimeException {
        public UnknownEndpoint(String endpointId) {
            super("unknown endpointId '" + endpointId + "' — save one with CreateDataEndpoint or list yours with ListDataEndpoints");
        }
    }

    /** endpoint 의 저장 SQL 이 없다 — 범위 해체가 저장 SQL 을 거뒀다. 빈 결과가 아니라 오류로 낸다. */
    private static final class MissingSql extends RuntimeException {
        MissingSql(String endpointId) {
            super("the saved SQL of endpoint '" + endpointId + "' no longer exists — delete it and create it again");
        }
    }

    /**
     * 만들거나 고칠 정의 — 받은 SQL·그 파라미터·기본값으로 채운 문장·실행 좌표.
     *
     * @throws IllegalArgumentException SQL 을 해석하지 못했거나 파라미터 선언이 틀렸을 때. 문구는 호출자에게 간다
     */
    private Definition definitionOf(String userId, Map<String, Object> args) {
        McpDataEndpointSqlSource.Resolved source = sqlSource.resolve(userId, args);
        if (source.error() != null) {
            throw new IllegalArgumentException(source.error());
        }
        Object declared = args.get(ARG_PARAMETERS);
        if (declared != null && source.sourceWorkflowId() != null) {
            throw new IllegalArgumentException("'parameters' needs 'sql' — an AskData answer has no {{name}} places to fill");
        }
        McpDataEndpointSqlSource.Saved saved = source.saved();
        SavedSqlParameters parameters = saved != null
                ? SavedSqlParameters.fromFormatFields(objectMapper, saved.formatFieldsJson())
                : SavedSqlParameters.parse(objectMapper, declared, source.sql());
        String parametersJson = parameters.formatFieldsJson(objectMapper);
        String defaultSql = formatFieldResolver.resolve(source.sql(), parametersJson, null);
        // 지금 이 소스에 못 박는다 — 기본 소스가 나중에 바뀌어도 같은 endpoint 가 같은 DB 로 간다. Saved SQL 이면 그것이 저장된
        // 소스, 답 항목이면 그것이 돈 소스, 아니면 문장의 테이블이 가리키는 소스다(보고서 데이터셋과 같은 규칙).
        Long universeSourceId = saved != null && saved.universeSourceId() != null ? saved.universeSourceId()
                : reportDatasetSource.forSave(defaultSql, userId, source.sourceWorkflowId(), source.index(), false);
        // 좌표가 빈 저장 SQL 은 부를 때마다 거절된다(rerun) — 표본을 기본 좌표로 돌려 성공을 내면 첫 소스의 행을 보여 준 뒤
        // 다음 호출부터 막힌다. 보고서 데이터셋 미리보기와 같이 돌리기 전에 거절한다.
        if (universeSourceId == null) {
            throw new IllegalArgumentException("nothing tells which DB Source this SQL runs on — it is not an AskData"
                    + " answer that ran on one, the tables it reads do not tell, and your Universe does not have exactly"
                    + " one DB Source — so every call of it would be refused. Pass an AskData answer that ran on the DB"
                    + " Source you mean, or a SQL that reads the tables of that DB Source");
        }
        return new Definition(source.sql(), parameters, defaultSql, universeSourceId, source.composed(),
                source.sourceWorkflowId() != null);
    }

    /**
     * @param composed   답 항목의 추출·조립을 한 문장으로 다시 썼다
     * @param fromAnswer AskData 답의 항목에서 왔다 — 그것은 읽기다
     */
    private record Definition(String sqlTemplate, SavedSqlParameters parameters, String defaultSql,
                              Long universeSourceId, boolean composed, boolean fromAnswer) {
    }

    /** 부를 때 돌릴 것. */
    // 문장과 실행 좌표는 늘 소유자의 것이다 — 공유받은 사람이 불러도 그 사람의 Saved SQL 로 찾지 않는다. 실행만 부른 사람의 것이다.
    private Stored storedOf(Endpoint endpoint) {
        SavedSqlBindingService.EndpointSql sql = savedSqlBindingService.endpointSql(endpoint.bookmarkId(),
                        endpoint.owner())
                .orElseThrow(() -> new MissingSql(endpoint.endpointId()));
        return new Stored(endpoint.owner(), sql.bookmarkId(), sql.universeId(), sql.sqlTemplate(),
                sql.formatFieldsJson(), sql.universeSourceId(),
                SavedSqlParameters.fromFormatFields(objectMapper, sql.formatFieldsJson()));
    }

    private final class Stored {
        private final String owner;
        private final Long bookmarkId;
        private final Long universeId;
        private final String sqlTemplate;
        private final String formatFieldsJson;
        private final Long universeSourceId;
        private final SavedSqlParameters parameters;

        private Stored(String owner, Long bookmarkId, Long universeId, String sqlTemplate, String formatFieldsJson,
                       Long universeSourceId, SavedSqlParameters parameters) {
            this.owner = owner;
            this.bookmarkId = bookmarkId;
            this.universeId = universeId;
            this.sqlTemplate = sqlTemplate;
            this.formatFieldsJson = formatFieldsJson;
            this.universeSourceId = universeSourceId;
            this.parameters = parameters;
        }

        /** @throws BusinessException 값이 그 파라미터에 맞지 않을 때 — 기본값으로 대신하지 않는다 */
        String bound(Map<String, String> overrides) {
            if (formatFieldsJson == null) {
                if (!overrides.isEmpty()) {
                    throw new IllegalArgumentException("this endpoint takes no parameters");
                }
                return sqlTemplate;
            }
            return formatFieldResolver.resolve(sqlTemplate, formatFieldsJson, overrides);
        }
    }

    private ObjectNode registered(Endpoint endpoint, Definition definition, Held held) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put(ARG_ENDPOINT_ID, endpoint.endpointId());
        out.set(ARG_SHARE, shareNode(endpoint, true));
        SavedSqlParameters parameters = definition.parameters();
        if (!parameters.isEmpty()) {
            out.set(ARG_PARAMETERS, parameters.schema(objectMapper));
        }
        if (definition.composed()) {
            // 답 항목에는 자리를 낼 수 없다 — 바꿔 부를 값이 있으면 이 문장에 {{name}} 을 넣어 UpdateDataEndpoint 로 다시 건다.
            out.put("sql", definition.sqlTemplate());
            out.put("composed", "That answer read tables it loaded, so its extractions were "
                    + "written in front of its final SELECT as CTEs (`sql`). Each CTE runs on its own DB Source on every "
                    + "call. To change a value per call, put {{name}} places inside those CTEs and pass `sql` with "
                    + "`parameters` to UpdateDataEndpoint.");
        }
        breakdown(out, held);
        out.set("columns", columnsOf(held.head()));
        out.put("rowCount", held.totalRows());
        out.set("sampleRows", rowsOf(held.head(), SAMPLE_ROWS));
        disclose(out, held);
        out.put("notice", NOTICE);
        if (held.totalRows() == 0) {
            out.put("warning", "The SQL returned no rows now. ReadDataEndpoint returns whatever it returns when called.");
        } else if (markLarge(out, held.totalRows())) {
            out.put("warning", "The SQL returned " + held.totalRows() + " rows now. Every ReadDataEndpoint runs it "
                    + "again in full before returning at most " + MAX_ROWS + " of them, so each call can take "
                    + "minutes. Narrow the SELECT (filter, aggregate) unless the app really needs every row.");
        }
        return out;
    }

    private ObjectNode snapshot(Endpoint endpoint, Stored stored, String sql, String userId, Window window,
                                String workflowId) {
        // 창을 적은 읽기는 쪽마다 다시 돌므로, 모든 행의 서명을 곁들여 쪽들이 한 결과의 것인지 읽는 쪽이 가린다.
        ResultDigest digest = window.paged() ? new ResultDigest(digestKey(), endpoint.endpointId(), userId) : null;
        Held held = digest == null ? rerun(sql, stored, userId, workflowId, window.limit())
                : execute(sql, connectionFor(stored, userId), userId, workflowId, window.offset(), window.limit(), digest);
        ObjectNode out = objectMapper.createObjectNode();
        out.put(ARG_ENDPOINT_ID, endpoint.endpointId());
        if (!stored.parameters.isEmpty()) {
            out.set(ARG_PARAMETERS, stored.parameters.schema(objectMapper));
        }
        breakdown(out, held);
        out.set("columns", columnsOf(held.head()));
        out.put("rowCount", held.totalRows());
        markLarge(out, held.totalRows());
        out.put("truncated", held.totalRows() > (long) window.offset() + window.limit());
        out.put("executedAt", Instant.now().toString());
        if (digest != null) {
            out.put(ARG_OFFSET, window.offset());
            out.put(RESULT_ID, digest.finish());
        }
        disclose(out, held);
        out.set("rows", rowsOf(held.head(), window.limit()));
        return out;
    }

    // AskData 항목과 같은 칸이다. deep 은 Column Label 이 읽는 기계용 키라 버킷과 partial 의 뜻은 그것 없이도 같고, 읽는 쪽
    // model 의 token 만 쓴다.
    private void breakdown(ObjectNode out, Held held) {
        JsonNode breakdown = held.queryBreakdown();
        if (breakdown == null || !breakdown.isObject() || breakdown.isEmpty()) {
            return;
        }
        ObjectNode shown = breakdown.deepCopy();
        shown.remove("deep");
        out.set("queryBreakdown", shown);
    }

    // AskData 항목과 같은 두 칸이다 — 없으면 Access Rule 로 비거나 좁혀진 결과가 "데이터가 없다" 로 읽힌다.
    private void disclose(ObjectNode out, Held held) {
        List<Map<String, Object>> rules = AccessDisclosure.of(held.accessRules());
        if (rules != null) {
            out.set("accessRules", objectMapper.valueToTree(rules));
        }
        List<String> access = AccessNotices.build(held.accessApplied(), held.distortionContexts());
        if (!access.isEmpty()) {
            out.putObject("notices").set("access", objectMapper.valueToTree(access));
        }
    }

    JsonNode list(String userId) {
        // 울타리는 거둘 것이 있을 때만 쥔다 — 목록 읽기마다 줄을 서지 않게.
        if (store.list(userId).stream().anyMatch(this::expiredPending)) {
            inOwnerFence(userId, () -> {
                dropExpiredPending(userId);
                return null;
            });
        }
        ArrayNode endpoints = objectMapper.createArrayNode();
        Set<String> listedTools = new HashSet<>();
        listedTools(userId).forEach(e -> listedTools.add(e.endpointId()));
        List<Endpoint> all = new ArrayList<>(store.list(userId));
        store.listSharedTo(userId, settingService.universeIdOf(userId)).forEach(one -> all.add(one.endpoint()));
        for (Endpoint q : all) {
            boolean own = q.owner().equals(userId);
            ObjectNode item = endpoints.addObject()
                    .put(ARG_ENDPOINT_ID, q.endpointId())
                    .put("question", q.question());
            if (!own) {
                item.put("owner", q.owner());
            }
            item.set(ARG_SHARE, shareNode(q, own));
            try {
                Stored stored = storedOf(q);
                item.put("sql", stored.sqlTemplate);
                if (!stored.parameters.isEmpty()) {
                    item.set(ARG_PARAMETERS, stored.parameters.schema(objectMapper));
                    // 다른 배포에서 다시 만드는 쪽(앱 내보내기)이 읽는다 — schema 로는 날짜의 자릿수를 잃는다.
                    item.set("declarations", stored.parameters.declarations(objectMapper));
                }
            } catch (MissingSql e) {
                item.putNull("sql");
                item.put("error", e.getMessage());
            }
            if (q.tool() != null) {
                ObjectNode tool = toolNode(q.tool());
                // 겹치는 이름이나 상한으로 빠진 공유 도구 — 이름으로는 못 부르고 ReadDataEndpoint 로 부른다.
                if (!own && !listedTools.contains(q.endpointId())) {
                    tool.put("listed", false);
                }
                item.set(ARG_TOOL, tool);
            }
            if (q.writes()) {
                item.set("write", writeNode(q.write()));
            }
            item.put("createdAt", q.createdAt().toString());
            if (q.updatedAt() != null) {
                item.put("updatedAt", q.updatedAt().toString());
            }
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.set("endpoints", endpoints);
        return toolOk(serialize(out));
    }

    JsonNode delete(String userId, Map<String, Object> args) {
        String endpointId = stringArg(args, ARG_ENDPOINT_ID);
        return inOwnerFence(userId, () -> deleteOwned(endpointId, userId)
                ? toolOk("{\"deleted\":\"" + endpointId + "\"}")
                : notOwned(endpointId, userId));
    }

    // ── 공유 ───────────────────────────────────────────────────────────────

    /**
     * 공유 범위를 통째로 바꾼다 — 정의는 그대로다. Universe 공유는 운영자만, 지정 공유는 그 Universe 에 선 계정에게만. 비운 지정 공유는
     * 개인 것으로 돌린다. 호출자가 소유자를 확인했다.
     */
    private JsonNode share(String userId, String endpointId, Map<String, Object> args) {
        for (String key : args.keySet()) {
            if (!ARG_ENDPOINT_ID.equals(key) && !ARG_SHARE.equals(key) && !isTurnMark(key)) {
                // 정의를 바꾸는 호출과 섞지 않는다 — 한쪽이 거절될 때 다른 쪽이 바뀌었는지를 받는 쪽이 가를 수 없다.
                return toolError("give `share` with `endpointId` only, in a call of its own — '" + key
                        + "' came with it, so nothing changed");
            }
        }
        DataEndpointVisibility visibility;
        List<String> users;
        try {
            Object raw = args.get(ARG_SHARE);
            if (!(raw instanceof Map<?, ?> share)) {
                throw new IllegalArgumentException("`share` must be an object with `visibility`");
            }
            Object v = share.get("visibility");
            try {
                visibility = DataEndpointVisibility.valueOf(String.valueOf(v));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("`share.visibility` must be PERSONAL, USERS or UNIVERSE");
            }
            users = usersOf(share.get("users"), userId);
            if (visibility != DataEndpointVisibility.USERS && !users.isEmpty()) {
                throw new IllegalArgumentException("`share.users` is taken only with visibility USERS");
            }
        } catch (IllegalArgumentException e) {
            return toolError(e.getMessage() + " — nothing changed");
        }
        if (visibility == DataEndpointVisibility.UNIVERSE && !operator(userId)) {
            return toolError("only a Universe Admin or System Admin can share a Data Endpoint with the whole Universe "
                    + "— share it with named people (visibility USERS) instead; nothing changed");
        }
        return inOwnerFence(userId, () -> {
            Endpoint endpoint = store.load(endpointId, userId).orElse(null);
            if (endpoint == null) {
                return toolError(UNKNOWN_ENDPOINT);
            }
            if (visibility == DataEndpointVisibility.USERS && !users.isEmpty()) {
                if (reports == null || reports.getIfAvailable() == null) {
                    return toolError("this deployment cannot check who stands in the Universe, so nothing changed");
                }
                Set<String> members = reports.getObject().memberIds(endpoint.universeId());
                List<String> outside = users.stream().filter(u -> !members.contains(u)).toList();
                if (!outside.isEmpty()) {
                    return toolError("these accounts do not stand in this endpoint's Universe: "
                            + String.join(", ", outside) + " — nothing changed");
                }
            }
            transactionTemplate.executeWithoutResult(status -> store.setShare(endpoint, visibility, users));
            Endpoint after = store.load(endpointId, userId).orElseThrow();
            ObjectNode out = objectMapper.createObjectNode();
            out.put(ARG_ENDPOINT_ID, endpointId);
            out.set(ARG_SHARE, shareNode(after, true));
            out.put("shareNotice", after.share().personal()
                    ? "Only you can call it now. People it was shared with get `unknown endpointId` from their next call."
                    : "The people it is shared with can call it with ReadDataEndpoint and this `endpointId`; each call "
                            + "runs as the person calling, under their own access rules and masking, never yours. "
                            + "Only you can change or delete it."
                            + (after.tool() != null ? " As a tool, it appears in their tools/list in the web chat from "
                            + "the next question, and in an external MCP client after it reconnects." : ""));
            return toolOk(serialize(out));
        });
    }

    private static boolean isTurnMark(String key) {
        return McpDataPlaneService.ARG_STARTER_CHECK.equals(key);
    }

    // 소유자 자신은 뺀다 — 이미 부를 수 있고, 남기면 받는 사람 목록에 소유자가 선다.
    private static List<String> usersOf(Object raw, String owner) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof Collection<?> given)) {
            throw new IllegalArgumentException("`share.users` must be a list of account ids");
        }
        Set<String> users = new LinkedHashSet<>();
        for (Object user : given) {
            if (!(user instanceof String id) || id.isBlank()) {
                throw new IllegalArgumentException("`share.users` must be a list of account ids");
            }
            if (!id.equals(owner)) {
                users.add(id);
            }
        }
        return List.copyOf(users);
    }

    // 받는 사람 목록은 소유자에게만 — 받는 사람끼리는 서로를 모른다.
    private ObjectNode shareNode(Endpoint endpoint, boolean owner) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("visibility", endpoint.share().visibility().name());
        if (owner && endpoint.share().visibility() == DataEndpointVisibility.USERS) {
            node.set("users", objectMapper.valueToTree(store.shareTargets(endpoint)));
        }
        return node;
    }

    /**
     * 이 사람의 tools/list 에 서는 endpoint — 제 도구가 먼저, 그다음 공유받은 순서. 이미 선 이름과 겹치는 공유 도구는
     * 빠진다. 승인 전 쓰기는 서지 않는다.
     */
    private List<Endpoint> listedTools(String userId) {
        List<Endpoint> listed = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Endpoint endpoint : store.list(userId)) {
            if (offeredAsTool(endpoint) && names.add(endpoint.tool().name())) {
                listed.add(endpoint);
            }
        }
        // 이름은 바꾸지 않는다 — 밖의 client 가 그 이름을 들고 있다. 겹치면 나중 것을 빼고, 빠진 것은 endpointId 로 부른다.
        for (Shared one : store.listSharedTo(userId, settingService.universeIdOf(userId))) {
            Endpoint endpoint = one.endpoint();
            if (offeredAsTool(endpoint) && names.add(endpoint.tool().name())) {
                listed.add(endpoint);
            }
        }
        return listed;
    }

    private static boolean offeredAsTool(Endpoint endpoint) {
        return endpoint.tool() != null && !(endpoint.writes() && endpoint.write().pending());
    }

    // 질문 칸과 Saved SQL 행은 한 트랜잭션으로 함께 간다.
    private boolean deleteOwned(String endpointId, String owner) {
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> store.delete(endpointId, owner)));
    }

    // ── 읽기 전용이 아닌 문장을 든 endpoint ─────────────────────────────────────

    /** 쓰기 endpoint 를 저장하는 결과에 싣는 칸 — 사람에게 묻는 자리(MCP·채팅 카드)가 이 값으로 저장의 승인 물음을 알아본다. */
    static final String FIELD_ENDPOINT_WRITE = "endpointWrite";
    static final String WRITE_CREATE = "create";
    static final String FIELD_PENDING_SINCE = "pendingSince";
    // MCP 의 requestState 와 같은 수명이다 — 그보다 오래 남으면 승인할 길이 없는 칸이 사람의 50칸을 차지한다.
    static final long PENDING_TTL_MS = McpPersonDecision.TTL_MS;
    private static final String PENDING_REFUSAL = "this Data Endpoint holds a statement that is not read-only and no "
            + "person has approved it yet, so it cannot be called and nothing ran. It is removed if no one approves it "
            + "within 30 minutes of being made or edited";
    private static final String NOT_A_WRITE_ANY_MORE = "this Data Endpoint was saved as a statement that is not "
            + "read-only, and it no longer reads as one, so nothing ran — save it again with UpdateDataEndpoint";

    private AgentWriteService writes;

    // null 이면 쓰기를 가를 자리가 없는 조립(테스트) — 읽기 전용이 아닌 문장은 읽기 길의 판정이 지금처럼 거절한다.
    @Autowired(required = false)
    void setWrites(AgentWriteService writes) {
        this.writes = writes;
    }

    /**
     * 승인한 쓰기 endpoint 의 실행 결과 — 문장마다 바꾼 행 수.
     *
     * @param committed 거짓이면 rollback 했고 {@code message} 가 그 까닭이다
     */
    public record WriteOutcome(String endpointId, boolean committed, String message, List<Long> rowsChanged) {

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put(ARG_ENDPOINT_ID, endpointId);
            out.put("applied", committed);
            out.put("message", message);
            List<Map<String, Object>> statements = new ArrayList<>();
            for (int i = 0; rowsChanged != null && i < rowsChanged.size(); i++) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("statement", i + 1);
                one.put("rowsChanged", rowsChanged.get(i));
                statements.add(one);
            }
            out.put("statements", statements);
            return out;
        }
    }

    // 읽기 전용이 아닌 문장이면 그 쓰기. 쓰기를 가를 자리가 없거나 소스를 못 풀면 empty — 표본 실행이 지금처럼 거절한다.
    private Optional<AgentWriteService.Write> recognizeWrite(Definition definition, String userId) {
        if (writes == null) {
            return Optional.empty();
        }
        DbSource connection = dbConnectionService.dbSourceForTurn(userId, definition.universeSourceId()).orElse(null);
        return connection == null ? Optional.empty()
                : writes.recognize(connection, userId, null, definition.defaultSql());
    }

    /**
     * 쓰기를 든 정의를 승인 전(PENDING)으로 두고 사람에게 묻는다 — 아무것도 돌지 않는다. 거절 판정(SX-C6)은 저장보다 먼저다.
     *
     * @param endpointId 고치는 endpoint. 새로 만들면 null
     */
    private JsonNode saveWrite(String userId, String endpointId, String askedQuestion, Definition definition,
                               ToolAsked toolAsked, AgentWriteService.Write write) {
        String unchanged = endpointId == null ? "Nothing was saved." : "The endpoint is unchanged.";
        if (definition.fromAnswer()) {
            return toolError("an AskData answer is a read, and this one reads as a statement that is not read-only. "
                    + unchanged);
        }
        // 공유받은 사람들이 부르므로 문장 뒤에 서는 사람을 역할로 가린다 — 누구에게 공유하느냐가 아니라 누가 만드느냐의 문제다.
        if (!operator(userId)) {
            log.info("[data-endpoint] 쓰기 저장 거절 — 운영자가 아님 (endpointId={}, userId={})", endpointId, userId);
            return toolError(OPERATOR_ONLY_WRITE + ". " + unchanged);
        }
        McpPersonReach reach = McpPersonReach.current();
        WriteTrail trail = WriteTrail.via(reach.via());
        AgentWriteService.Response refused = writes.refusal(write, reach.canAsk(), userId,
                trail.withEndpoint(endpointId, null, null));
        if (refused != null) {
            log.info("[data-endpoint] 쓰기 저장 거절 (endpointId={}, userId={}): {}", endpointId, userId,
                    refused.message());
            return toolError(refused.message() + " " + unchanged);
        }
        String fields = definition.parameters().formatFieldsJson(objectMapper);
        Object saved = refusingTakenName(endpointId == null ? "nothing was saved" : "the endpoint is unchanged",
                () -> inOwnerFence(userId, () -> {
            dropExpiredPending(userId);
            Endpoint before = endpointId == null ? null : store.load(endpointId, userId).orElse(null);
            if (endpointId != null && before == null) {
                return toolError(UNKNOWN_ENDPOINT);
            }
            String question = askedQuestion == null || askedQuestion.isBlank()
                    ? (before == null ? null : before.question()) : askedQuestion;
            return transactionTemplate.execute(status -> {
                Endpoint target;
                if (before == null) {
                    Long bookmarkId = savedSqlBindingService.saveEndpointSql(userId, definition.universeSourceId(),
                            question, definition.sqlTemplate(), fields);
                    target = store.create(userId, question, bookmarkId);
                } else {
                    savedSqlBindingService.updateEndpointSql(before.bookmarkId(), userId,
                            definition.universeSourceId(), question, definition.sqlTemplate(), fields);
                    store.update(before.endpointId(), question);
                    target = before;
                }
                store.markPendingWrite(target.endpointId());
                applyTool(userId, target, toolAsked);
                return store.load(target.endpointId(), userId).orElseThrow();
            });
        }));
        if (saved instanceof JsonNode error) {
            return error;
        }
        Endpoint pending = (Endpoint) saved;
        AgentWriteService.Ask ask;
        try {
            ask = writes.askFor(write, userId, trail.withEndpoint(pending.endpointId(), null, null));
        } catch (RuntimeException e) {
            // 묻지 못한 새 칸은 승인할 길이 없다 — 남겨 두면 30분 동안 한 칸을 차지한다.
            if (endpointId == null) {
                inOwnerFence(userId, () -> deleteOwned(pending.endpointId(), userId));
            }
            throw e;
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("message", "Not usable yet — this SQL is not read-only, so the endpoint is kept as pending: it runs "
                + "nothing, cannot be called, and is removed in 30 minutes unless a person approves it. writeBreakdown "
                + "holds what it would do, with effects outside the DB, permission changes and parts that could not "
                + "be read first."
                + (ask.note() != null ? " " + ask.note() : "")
                + " The person is now asked to approve or decline it, and only they can — you cannot. Do not call "
                + "again and do not ask for agreement in words: tell them what it does and that they decide on it "
                + "there. Once approved, every call runs it at once with its values, as whoever calls, and asks no "
                + "one; the rows one run changes are held to `resultRowCap` (null: no cap) — over it, the run rolls "
                + "back.");
        data.put("applied", false);
        data.put("confirmRequired", true);
        data.put(FIELD_ENDPOINT_WRITE, WRITE_CREATE);
        data.put(ARG_ENDPOINT_ID, pending.endpointId());
        data.set(ARG_SHARE, shareNode(pending, true));
        data.put(FIELD_PENDING_SINCE, pending.write().since().toEpochMilli());
        data.put("question", pending.question());
        data.put("sql", definition.sqlTemplate());
        if (!definition.parameters().isEmpty()) {
            data.set(ARG_PARAMETERS, definition.parameters().schema(objectMapper));
        }
        putRowCap(data, write.connection());
        data.set("writeBreakdown", objectMapper.valueToTree(ask.writeBreakdown()));
        if (pending.tool() != null) {
            data.set(ARG_TOOL, toolNode(pending.tool()));
        }
        return toolOk(serialize(success(data)));
    }

    // 도구 인자대로 세우거나 내린다 — 처음 붙인 이름은 그대로 둔다. 울타리와 트랜잭션 안에서 부른다.
    private void applyTool(String userId, Endpoint endpoint, ToolAsked asked) {
        if (asked.given() && !asked.wanted()) {
            store.clearTool(endpoint.endpointId());
        } else if (asked.wanted()) {
            String name = endpoint.tool() != null ? endpoint.tool().name()
                    : uniqueToolName(userId, asked.title(), endpoint.endpointId());
            store.setTool(endpoint.endpointId(), new Tool(name, asked.title(), asked.description()));
        }
    }

    // 부를 때는 아무에게도 묻지 않는다 — 문장은 만들 때 운영자가 승인했다. 쓰기 스위치·울타리·소스 하나·값은 부를 때마다 다시 잰다.
    private JsonNode runWriteCall(String endpointId, String userId, Object rawParams) {
        WriteOutcome outcome;
        try {
            outcome = callWrite(userId, endpointId, SavedSqlParameters.overrides(objectMapper, rawParams));
        } catch (BusinessException | IllegalArgumentException e) {
            log.info("[data-endpoint] 쓰기 부르기 거절 (endpointId={}, userId={}): {}", endpointId, userId,
                    e.getMessage());
            return toolError(e.getMessage());
        } catch (RuntimeException e) {
            return toolError("the endpoint failed to run: " + failureText(e, "부르기", endpointId, userId));
        }
        return McpToolSupport.toolResult(objectMapper, serialize(objectMapper.valueToTree(outcome.toMap())),
                !outcome.committed());
    }

    /**
     * 이 사람이 부를 수 있는 쓰기 endpoint 를 이 값으로 지금 그 사람으로 돌린다 — 승인한 문장이면 묻지 않는다.
     *
     * @throws BusinessException 부를 수 없거나(남의 것·승인 전·주인이 운영자가 아님) 값·문장이 거절되면 — 아무것도 돌지 않았다
     */
    public WriteOutcome callWrite(String userId, String endpointId, Map<String, String> values) {
        Endpoint endpoint = requireCallableWrite(userId, endpointId);
        Bound bound = bind(endpoint, userId, values == null ? Map.of() : values);
        AgentWriteService.Response response = writes.respond(bound.write(), AgentWriteService.Mode.APPROVED, userId,
                trailOf(endpoint, bound.values()));
        if (response.refused()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, response.message());
        }
        return new WriteOutcome(endpointId, response.run().committed(), response.message(),
                response.run().rowsChanged());
    }

    /**
     * 승인 전 쓰기 endpoint 를 승인한다 — 판정을 다시 하고, 지나면 부를 수 있게 둔다. 아무것도 돌지 않는다.
     *
     * @param pendingSince 사람이 본 물음의 승인 전 시각 — 그 사이 고쳐 다시 승인 전이 된 정의를 옛 물음으로 승인하지 못한다
     */
    public Map<String, Object> approveCreate(String userId, String endpointId, long pendingSince, String via) {
        Endpoint endpoint = requirePending(userId, endpointId, pendingSince);
        if (!operator(userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, OPERATOR_ONLY_WRITE
                    + ", so it was not approved");
        }
        Stored stored = storedOf(endpoint);
        AgentWriteService.Write write = writes.recognize(connectionFor(stored, userId), userId, null,
                stored.bound(Map.of())).orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        NOT_A_WRITE_ANY_MORE));
        WriteTrail trail = WriteTrail.via(via).withEndpoint(endpointId, null, null);
        AgentWriteService.Response refused = writes.refusal(write, true, userId, trail);
        if (refused != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, refused.message());
        }
        Instant now = Instant.now();
        boolean approved = Boolean.TRUE.equals(inOwnerFence(userId, () -> {
            Endpoint current = store.load(endpointId, userId).orElse(null);
            if (current == null || !samePending(current, pendingSince)) {
                return false;
            }
            store.approveWrite(endpointId, userId, now);
            return true;
        }));
        if (!approved) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "this Data Endpoint changed while the person "
                    + "decided (declined, removed or edited), so it was not approved — list it with ListDataEndpoints");
        }
        writes.approvedToSave(write, userId, trail.withEndpoint(endpointId, userId, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ARG_ENDPOINT_ID, endpointId);
        out.put("approvedBy", userId);
        out.put("approvedAt", now.toString());
        out.put("result", "Approved. Nothing has run. The endpoint can now be called; each call runs it at once with "
                + "its values, as whoever calls, and asks no one.");
        return out;
    }

    /** 승인 전 쓰기 endpoint 를 사람이 거절했다 — 지운다. 그 사이 다른 정의가 되었으면 아무것도 하지 않는다. */
    public boolean declineCreate(String userId, String endpointId, long pendingSince, String reason, String via) {
        Endpoint endpoint = store.load(endpointId, userId).orElse(null);
        if (endpoint == null || !samePending(endpoint, pendingSince)) {
            return false;
        }
        if (writes != null) {
            try {
                Stored stored = storedOf(endpoint);
                writes.declined(userId, connectionFor(stored, userId), stored.bound(Map.of()), reason,
                        WriteTrail.via(via).withEndpoint(endpointId, null, null));
            } catch (RuntimeException e) {
                log.info("[data-endpoint] 거절한 쓰기 저장의 줄을 남기지 못했다 (endpointId={}, userId={}): {}",
                        endpointId, userId, e.toString());
            }
        }
        return Boolean.TRUE.equals(inOwnerFence(userId, () -> {
            Endpoint current = store.load(endpointId, userId).orElse(null);
            return current != null && samePending(current, pendingSince) && deleteOwned(endpointId, userId);
        }));
    }

    private Endpoint requireCallableWrite(String userId, String endpointId) {
        if (writes == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "this deployment cannot run a statement that is not read-only");
        }
        Endpoint endpoint = callable(endpointId, userId).orElseThrow(() -> new BusinessException(
                ExceptionMessage.NOT_FOUND, "unknown endpointId — only the person who made a Data Endpoint that "
                        + "changes data and the people it is shared with can call it"));
        if (!operator(endpoint.owner())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, OWNER_NOT_OPERATOR);
        }
        if (!endpoint.writes()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "this Data Endpoint only reads — read it "
                    + "with ReadDataEndpoint");
        }
        if (endpoint.write().pending()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, PENDING_REFUSAL);
        }
        return endpoint;
    }

    private Endpoint requirePending(String userId, String endpointId, long pendingSince) {
        if (writes == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "this deployment cannot run a statement that is not read-only");
        }
        Endpoint endpoint = store.load(endpointId, userId).orElseThrow(() -> new BusinessException(
                ExceptionMessage.NOT_FOUND, "unknown endpointId — it was declined, removed after 30 minutes without "
                        + "approval, or is not yours; create it again"));
        if (!samePending(endpoint, pendingSince)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "this Data Endpoint is not waiting for this "
                    + "approval — it was approved already or edited since; list it with ListDataEndpoints");
        }
        if (expiredPending(endpoint)) {
            inOwnerFence(userId, () -> deleteOwned(endpointId, userId));
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "no one approved this Data Endpoint within 30 "
                    + "minutes, so it was removed — create it again");
        }
        return endpoint;
    }

    private static boolean samePending(Endpoint endpoint, long pendingSince) {
        return endpoint.writes() && endpoint.write().pending()
                && endpoint.write().since().toEpochMilli() == pendingSince;
    }

    private boolean expiredPending(Endpoint endpoint) {
        return endpoint.writes() && endpoint.write().pending()
                && endpoint.write().since().toEpochMilli() + PENDING_TTL_MS < System.currentTimeMillis();
    }

    // 승인 없이 수명이 다한 칸을 거둔다 — 소유자의 울타리 안에서 부른다. 따로 도는 일꾼 없이 그 사람이 다음에 닿을 때 거둔다.
    private void dropExpiredPending(String owner) {
        for (Endpoint endpoint : store.list(owner)) {
            if (expiredPending(endpoint) && deleteOwned(endpoint.endpointId(), owner)) {
                log.info("[data-endpoint] 승인 없이 30분이 지난 쓰기 endpoint 를 지웠다 (endpointId={}, owner={})",
                        endpoint.endpointId(), owner);
            }
        }
    }

    /** @param values 부른 값 — 기본값으로 채운 칸은 싣지 않는다 */
    private record Bound(AgentWriteService.Write write, Map<String, String> values) {
    }

    // CR-I4 를 지난 값으로 채운 문장을 다시 판정한다 — 저장한 뒤 방언·소스가 바뀌었을 수 있다.
    private Bound bind(Endpoint endpoint, String userId, Map<String, String> values) {
        Stored stored = storedOf(endpoint);
        String sql;
        try {
            sql = stored.bound(values);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'params' was refused, so nothing ran: " + e.getMessage());
        } catch (BusinessException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'params' was refused, so nothing ran: " + e.getMessage());
        }
        AgentWriteService.Write write = writes.recognize(connectionFor(stored, userId), userId, null, sql)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, NOT_A_WRITE_ANY_MORE));
        return new Bound(write, values);
    }

    private static WriteTrail trailOf(Endpoint endpoint, Map<String, String> values) {
        return WriteTrail.NONE.withEndpoint(endpoint.endpointId(), endpoint.write().approvedBy(), values);
    }

    private static void putRowCap(ObjectNode data, DbSource connection) {
        Long cap = connection.getResultRowCap();
        if (cap == null || cap <= 0) {
            data.putNull("resultRowCap");
        } else {
            data.put("resultRowCap", cap);
        }
    }

    private ObjectNode success(ObjectNode data) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put("success", true);
        out.set("data", data);
        return out;
    }

    private ObjectNode writeNode(McpDataEndpointStore.Write write) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("state", write.pending() ? "PENDING" : "ACTIVE");
        if (write.pending()) {
            node.put("removedAt", write.since().plusMillis(PENDING_TTL_MS).toString());
        } else {
            node.put("approvedBy", write.approvedBy());
            if (write.approvedAt() != null) {
                node.put("approvedAt", write.approvedAt().toString());
            }
        }
        return node;
    }

    // 문서에 끼우는 쓰기 endpoint 의 자리 — 행이 없고 아무것도 돌지 않는다. 보고서는 quvi.write 로 부른다.
    private ObjectNode writePlaceholder(Endpoint endpoint, String userId) {
        if (endpoint.write().pending()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, PENDING_REFUSAL);
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.put(ARG_ENDPOINT_ID, endpoint.endpointId());
        out.put("write", true);
        out.put("question", endpoint.question());
        try {
            Stored stored = storedOf(endpoint);
            if (!stored.parameters.isEmpty()) {
                out.set(ARG_PARAMETERS, stored.parameters.schema(objectMapper));
            }
        } catch (MissingSql e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
        out.set("columns", objectMapper.createArrayNode());
        out.set("rows", objectMapper.createArrayNode());
        out.put("rowCount", 0);
        out.put("truncated", false);
        out.putNull("executedAt");
        return out;
    }

    /** 기준 이상이면 {@code largeResult} 를 적는다 — 기준 아래에서는 적지 않는다(false 를 쓰지 않는다). */
    private boolean markLarge(ObjectNode out, long totalRows) {
        if (!McpServer.isLargeResult(totalRows, largeResultRows)) {
            return false;
        }
        out.put("largeResult", true);
        return true;
    }

    private Held execute(String sql, Long universeSourceId, String userId, String workflowId, int keep) {
        DbSource connection = dbConnectionService.dbSourceForTurn(userId, universeSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "no DB source is available to you"));
        return execute(sql, connection, userId, workflowId, keep);
    }

    // 저장한 문장을 다시 돌리는 자리 — 보고서 데이터셋 실행·수정 미리보기와 같은 해석으로 간다: 기록된 좌표를 저장물 자신의
    // Universe 로 확인하고, 비었으면 그 Universe 의 하나뿐인 DB Source 로 간다. 부르는 사람이 지금 선 Universe 로 유도하면
    // 같은 SQL 이 다른 Universe 의 소스에서 돈다.
    // 해석과 별개로 부르는 사람은 저장물의 Universe 에 지금 서 있어야 한다(Universe gate) — 보고서는 보는 사람이 그 Universe
    // 에 서서 이 gate 를 지나지만, endpoint 는 소유자 자신이 부르므로 여기서 걸지 않으면 옮겨진 사람이 옛 Universe 의 데이터를 읽는다.
    private Held rerun(String sql, Stored stored, String userId, String workflowId, int keep) {
        return execute(sql, connectionFor(stored, userId), userId, workflowId, keep);
    }

    private DbSource connectionFor(Stored stored, String userId) {
        requireStandsIn(stored, userId);
        return savedSqlTarget(stored);
    }

    private void requireStandsIn(Stored stored, String userId) {
        Long standsIn = settingService.universeIdOf(userId);
        if (standsIn == null || !Objects.equals(standsIn, stored.universeId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "this endpoint was saved in a Universe you no longer stand in, so it does not run — create"
                            + " it again with CreateDataEndpoint in the Universe you stand in now");
        }
    }

    private DbSource savedSqlTarget(Stored stored) {
        try {
            return savedSqlBindingService.resolveExecutionTarget(stored.bookmarkId, stored.owner);
        } catch (BusinessException e) {
            // 좌표가 빈 행의 거절만 바꿔 쓴다 — 받는 쪽이 할 일(다시 저장)을 그 도구 이름으로 알려 준다.
            if (stored.universeSourceId != null || e.getExceptionMessage() != ExceptionMessage.INVALID_INPUT) {
                throw e;
            }
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "this endpoint has no recorded DB Source and the Universe it was saved in does not have exactly"
                            + " one, so it cannot tell where to run — save it again with UpdateDataEndpoint,"
                            + " from an AskData answer or a SQL that names the tables of the DB Source you mean");
        }
    }

    private Held execute(String sql, DbSource connection, String userId, String workflowId, int keep) {
        return checked(headRunner.run(sql, connection, userId, workflowId, keep));
    }

    private Held execute(String sql, DbSource connection, String userId, String workflowId, int skip, int keep,
                         ResultDigest digest) {
        return checked(headRunner.run(sql, connection, userId, workflowId, skip, keep, digest));
    }

    private static Held checked(Held held) {
        // rowCount 는 결과의 전체 행 수다 — 소스가 자른 결과의 받은 행 수를 그 자리에 내지 않는다.
        if (held.sourceCut()) {
            throw SqlExecutor.sourceCutRefusal();
        }
        return held;
    }

    private ArrayNode columnsOf(SqlResult rows) {
        ArrayNode columns = objectMapper.createArrayNode();
        for (ColumnHeader c : rows.columns()) {
            columns.addObject().put("name", c.name()).put("type", c.type().name());
        }
        return columns;
    }

    /** 행마다 컬럼 이름을 키로 한 객체 — 같은 이름이 겹치면 뒤의 것에 번호를 붙여 값이 덮이지 않게 한다. */
    private ArrayNode rowsOf(SqlResult rows, int limit) {
        String[] keys = new String[rows.columnCount()];
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < keys.length; i++) {
            String name = rows.columns().get(i).name();
            String key = name;
            for (int n = 2; !seen.add(key); n++) {
                key = name + "_" + n;
            }
            keys[i] = key;
        }
        ArrayNode out = objectMapper.createArrayNode();
        for (int r = 0; r < rows.rowCount() && r < limit; r++) {
            Object[] row = rows.rows().get(r);
            ObjectNode node = out.addObject();
            for (int i = 0; i < keys.length; i++) {
                Object value = row[i];
                if (value == null) {
                    node.putNull(keys[i]);
                } else if (value instanceof Number || value instanceof Boolean || value instanceof String) {
                    node.set(keys[i], objectMapper.valueToTree(value));
                } else {
                    node.put(keys[i], String.valueOf(value));
                }
            }
        }
        return out;
    }

    private JsonNode toolOk(String text) {
        return McpToolSupport.toolResult(objectMapper, text, false);
    }

    private JsonNode toolError(String text) {
        return McpToolSupport.toolResult(objectMapper, text, true);
    }

    private String serialize(JsonNode node) {
        return McpToolSupport.serialize(objectMapper, node);
    }
}
