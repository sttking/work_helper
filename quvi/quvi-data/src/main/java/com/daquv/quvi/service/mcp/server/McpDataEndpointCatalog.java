package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 데이터 표면이 함께 내는 Data Endpoint 도구(Create·Update·Call·Read·List·DeleteDataEndpoint)의 카탈로그 — 이름·설명·입력 스키마.
 *
 * <p>도구 정의는 seed 가 아니라 여기 산다 — 내부 agent 가 부르지 않는 도구라 {@code quvi_tool} 행이 없다.
 * 설명의 독자는 밖의 LLM 이라 handler 코드를 못 본다: 값의 출처와 거부 조건을 설명에 적는다.
 */
public final class McpDataEndpointCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpDataEndpointCatalog() {}

    static final String TOOL_CREATE_ENDPOINT = "CreateDataEndpoint";
    static final String TOOL_UPDATE_ENDPOINT = "UpdateDataEndpoint";
    static final String TOOL_CALL_ENDPOINT = "CallDataEndpoint";
    static final String TOOL_READ_ENDPOINT = "ReadDataEndpoint";
    static final String TOOL_LIST_ENDPOINTS = "ListDataEndpoints";
    static final String TOOL_DELETE_ENDPOINT = "DeleteDataEndpoint";

    /** 이 도구들의 이름 — 데이터 표면의 catalog 에 합쳐진다. */
    public static List<String> names() {
        return List.of(TOOL_CREATE_ENDPOINT, TOOL_UPDATE_ENDPOINT, TOOL_CALL_ENDPOINT, TOOL_READ_ENDPOINT,
                TOOL_LIST_ENDPOINTS, TOOL_DELETE_ENDPOINT);
    }

    /** 저장된 SQL 을 읽기만 하는 도구인가 — 결과는 부른 대화가 든다. 등록·갱신·삭제는 조작이다. */
    public static boolean isRead(String tool) {
        return TOOL_LIST_ENDPOINTS.equals(tool) || TOOL_CALL_ENDPOINT.equals(tool) || TOOL_READ_ENDPOINT.equals(tool);
    }

    /**
     * 이 도구의 Tool Policy 를 정하는 도구 이름 — endpoint 를 도구로 세운 것과 {@code ReadDataEndpoint} 는 자기 정책 줄이 없고
     * {@code CallDataEndpoint} 의 것을 따른다. 같은 endpoint 를 부르는 같은 능력이라, 줄이 따로 있으면 한쪽을 닫아도 다른 쪽으로 돈다.
     */
    public static String policyToolOf(String tool) {
        return isEndpointToolName(tool) || TOOL_READ_ENDPOINT.equals(tool) ? TOOL_CALL_ENDPOINT : tool;
    }

    static final String ARG_ENDPOINT_ID = "endpointId";
    static final String ARG_PARAMETERS = "parameters";
    static final String ARG_PARAMS = "params";
    static final String ARG_TOOL = "tool";

    /** Data Endpoint 를 도구로 세울 때 그 이름의 머리 — 표면의 다른 도구(대문자로 시작)와 겹치지 않는다. */
    static final String TOOL_NAME_PREFIX = "ep_";

    /** Data Endpoint 를 도구로 세운 이름의 모양인가 — 누구의 것인지는 보지 않는다. */
    static boolean isEndpointToolName(String name) {
        return name != null && name.startsWith(TOOL_NAME_PREFIX);
    }

    /** 읽기 전용이 아닌 문장을 두고 사람에게 묻는 결과를 낼 수 있는 도구 — 저장하는 둘뿐이다. 승인한 쓰기는 부를 때 묻지 않는다. */
    public static boolean mayAskForWrite(String tool) {
        return TOOL_CREATE_ENDPOINT.equals(tool) || TOOL_UPDATE_ENDPOINT.equals(tool);
    }

    // ── tools/list ──────────────────────────────────────────────────────────

    static JsonNode listTools() {
        ArrayNode tools = MAPPER.createArrayNode();

        Map<String, ObjectNode> createProps = definitionProps("What the endpoint answers, in a sentence — shown in "
                + "ListDataEndpoints.");
        tools.add(tool(TOOL_CREATE_ENDPOINT,
                "Turn a SELECT — or, kept pending until the person approves it, a statement that changes data — into "
                + "a Data Endpoint: a handle that ReadDataEndpoint resolves to the current rows "
                + "every time, for a report or app that lives outside this server (an artifact or canvas) and has to show "
                + "live data. It is an MCP tool call, not an HTTP URL. Creates a saved record and runs the SQL once "
                + "now, as you; nothing is saved if it does not run. Use ExecuteSql for a one-off answer, and this when "
                + "an app will ask again later. To let the app change values on each call — a date, a period, a "
                + "code picked from a fixed list, a bounded number or a short text — write {{name}} places in `sql` and declare them in `parameters`. "
                + "A date left as a literal stays fixed, here and in any report saved from this endpoint: nothing turns "
                + "it into a place later. For a date that should follow today (\"up to this month\"), write a date "
                + "expression place such as {{this_month}} or {{last_month}}, computed on every run. "
                + "Returns `endpointId`, `parameters` (when declared: the JSON Schema that ReadDataEndpoint's `params` "
                + "follows), `columns`, `rowCount` (all rows of that run, with the defaults), a few masked "
                + "`sampleRows` to code against — a chart's rows come from ReadDataEndpoint, never from these — and a "
                + "`notice`, plus `notices.access` and `accessRules` as in ReadDataEndpoint when an access rule entered "
                + "that run, and `queryBreakdown` as in ReadDataEndpoint when the SQL could be broken down. `largeResult: true` means the SELECT returned at least "
                + "the server's large-result row count: every ReadDataEndpoint will run it again in full and take "
                + "minutes, so narrow the SELECT (filter, aggregate) unless the app really needs every row. "
                + "With `tool`, the endpoint is also listed in your own tools/list under its own name, returned as "
                + "`tool.name`, with `toolNotice` saying when a client sees it. "
                + "A `sql` that is not read-only (INSERT, UPDATE, DELETE, a definition, several statements) is saved "
                + "differently: nothing runs and no sample is taken; the endpoint is kept pending — it cannot be "
                + "called — while the person is asked to approve it after seeing what it does, and it is removed if no "
                + "one approves it within 30 minutes. The response then carries `confirmRequired: true`, "
                + "`writeBreakdown`, `resultRowCap` and `pendingSince` instead of rows; do not call again, tell the "
                + "person they decide on it. Once approved, every CallDataEndpoint runs it at once, asking no one. "
                + "Where no person can be asked, or the DB Source has writes off, it is refused and nothing is saved.",
                schema(withTool(createProps, "Give it only when the person asks to keep this endpoint as a tool of "
                        + "its own; leave it out otherwise. The endpoint then also appears in that person's tools/list "
                        + "(and in the tools/list of anyone it is later shared with), taking the endpoint's parameters and `limit` as arguments. The tool's name "
                        + "is made from `title` once and stays when the title changes."), List.of("question"))));

        Map<String, ObjectNode> updateProps = new LinkedHashMap<>();
        updateProps.put(ARG_ENDPOINT_ID, stringProp("`endpointId` from CreateDataEndpoint or ListDataEndpoints."));
        updateProps.putAll(definitionProps("New sentence for ListDataEndpoints. Leave it out to keep the current one."));
        tools.add(tool(TOOL_UPDATE_ENDPOINT,
                "Replace a Data Endpoint's SQL and parameters while keeping its `endpointId`, so an app that calls it "
                + "gets the new definition on its next call — for example to add a value to a STRING_ENUM list. "
                + "Give the whole new definition as in CreateDataEndpoint: `sql` (or `workflowId` with `index`) and, "
                + "if it has any, `parameters`; parameters left out are gone. It runs once now with the defaults; if "
                + "it does not run or a parameter is wrong, nothing changes. A report already saved from the endpoint "
                + "keeps its own copy and does not change. Returns the same fields as CreateDataEndpoint. A new "
                + "definition that is not read-only runs nothing: the endpoint goes back to pending and the person is "
                + "asked to approve it again, as in CreateDataEndpoint; declined, the endpoint is deleted. "
                + "To share the endpoint instead, give only `endpointId` and `share` (see `share`); the definition then "
                + "stays as it is and nothing runs. Only the person who made an endpoint can update, share or delete "
                + "it.",
                schema(withShare(withTool(updateProps, "Leave it out to keep the endpoint a tool or not, as it is. Give "
                        + "it to make the endpoint a tool of its own when the person asks, or to change the tool's title "
                        + "and description — its name stays. `null` takes it off tools/list; the endpoint stays.")),
                        List.of(ARG_ENDPOINT_ID))));

        tools.add(tool(TOOL_CALL_ENDPOINT,
                "Make the change a Data Endpoint that changes data makes (ListDataEndpoints shows `write`) — use this "
                + "tool only for that. To read rows, use ReadDataEndpoint: it only reads, takes the same arguments and "
                + "answers in the same shape. This tool also still returns the rows of an endpoint that reads, but a "
                + "client that asks the person before a tool that may change data asks about each such call. "
                + "The statement of a Data Endpoint that changes data was approved when it was saved, so the call runs "
                + "it at once with these values, in one transaction, as you, asking no one, and returns `applied`, "
                + "`message` and `statements` (`rowsChanged` per statement) instead of rows; `limit` does not apply. "
                + "If the rows changed pass the DB Source's result row cap, the whole run rolls back and `applied` is "
                + "false. A pending one is refused, and so is one whose maker no longer holds the Universe Admin or "
                + "System Admin role.",
                schema(callProps(), List.of(ARG_ENDPOINT_ID))));

        tools.add(tool(TOOL_READ_ENDPOINT,
                "Get the current rows of a Data Endpoint that reads — the tool to read one. It only reads: a Data "
                + "Endpoint that changes data (ListDataEndpoints shows `write`) is refused and nothing runs; make that "
                + "change with CallDataEndpoint. "
                + "The SQL runs again on every call unless its owner asks for the kept rows with `snapshot`, so call it "
                + "whenever the app needs fresh data. `params` changes the endpoint's parameters for this "
                + "call only. It runs as you, through the same access rules as the chat — also for an endpoint someone "
                + "shared with you: its SQL is theirs, the permissions are yours. Masked columns always come "
                + "back masked as for an ordinary user, whoever calls, because the endpoint does not know who opens "
                + "the app — so a value you can see in the chat may come back masked here; that is not missing data "
                + "or a broken endpoint. Your own endpoints and those shared with you resolve. Returns "
                + "`columns`, `rows` (one object per row, keyed by column name, at most `limit` of them, from `offset`), `rowCount` "
                + "(all rows the SQL returned, counted to the end), `truncated` (rows follow the ones returned) and "
                + "`executedAt`. When an access rule "
                + "entered the SQL, it also has `notices.access` (a sentence for the user that the rows are the "
                + "caller's permitted range) and `accessRules` (table, rule type and description of each rule that "
                + "entered); without them no rule applied, so zero rows then means no data. When the SQL could be "
                + "broken down it also has `queryBreakdown`, the criteria it applied (`metrics`, `filters`, "
                + "`group_by`, `order_by`, `limit`), so a person who does not read SQL can check "
                + "what the endpoint queries; `partial: true` means it does not cover the whole query. The SQL runs in "
                + "full on every call whatever `limit` is: `largeResult: true` marks a result at or above the "
                + "server's large-result row count, and such a call takes minutes — narrow the SELECT rather than "
                + "calling it often. A SQL that no longer runs is an error, never an empty result. To read something new, "
                + "write another SELECT and run it with ExecuteSql.",
                schema(callProps(), List.of(ARG_ENDPOINT_ID))));

        tools.add(tool(TOOL_LIST_ENDPOINTS, "List the Data Endpoints you created, then those others shared with you "
                + "(they carry `owner`): `endpointId`, `question`, `sql` "
                + "(with its {{name}} places), `parameters` (the JSON Schema of ReadDataEndpoint's `params`, when it "
                + "has any) with `declarations` (those parameters as CreateDataEndpoint's `parameters` takes them — "
                + "give these, not the schema, to make the endpoint again), `share` (`visibility` PERSONAL, USERS or UNIVERSE; on your own, `users` when USERS), "
                + "`tool` (`name`, `title`, `description`, when it is also a tool of its own; `listed: false` on a shared "
                + "one left out of your tools/list because its name is already taken there — call it with "
                + "ReadDataEndpoint), `write` (when it "
                + "changes data: `state` PENDING with `removedAt`, or ACTIVE with `approvedBy` and `approvedAt`), "
                + "`createdAt` and `updatedAt`. Call it to find an `endpointId` you no longer have.",
                schema(Map.of(), List.of())));

        Map<String, ObjectNode> deleteProps = new LinkedHashMap<>();
        deleteProps.put(ARG_ENDPOINT_ID, stringProp("`endpointId` from ListDataEndpoints."));
        tools.add(tool(TOOL_DELETE_ENDPOINT, "Delete one Data Endpoint, permanently. An app that still calls "
                + "ReadDataEndpoint or CallDataEndpoint with its `endpointId` gets an error afterwards.",
                schema(deleteProps, List.of(ARG_ENDPOINT_ID))));

        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", tools);
        return result;
    }

    // Call 과 Read 가 같은 인자를 받는다 — 한쪽만 고치면 앱이 두 도구에 다른 값을 보내게 된다. 도구마다 새 노드로 짓는다.
    private static Map<String, ObjectNode> callProps() {
        Map<String, ObjectNode> callProps = new LinkedHashMap<>();
        callProps.put(ARG_ENDPOINT_ID, stringProp("`endpointId` from CreateDataEndpoint or ListDataEndpoints."));
        ObjectNode limit = MAPPER.createObjectNode();
        limit.put("type", "integer");
        limit.put("minimum", 1);
        limit.put("maximum", McpDataEndpointService.MAX_ROWS);
        limit.put("default", McpDataEndpointService.DEFAULT_ROWS);
        limit.put("description", "Most rows to return. `truncated` in the response says whether more rows follow the ones "
                + "returned.");
        callProps.put("limit", limit);
        ObjectNode offset = MAPPER.createObjectNode();
        offset.put("type", "integer");
        offset.put("minimum", 0);
        offset.put("maximum", McpDataEndpointService.MAX_READ_ROWS - 1);
        offset.put("description", "Rows to skip before the `limit` rows returned, to read a result larger than one call "
                + "returns: give 0, then the rows already read, until `truncated` is false. Naming it makes the "
                + "response carry `offset` and `resultId`, and the pages belong to one result only while `resultId` is "
                + "the same on each — when it changes, the data moved between the calls and the pages are not to be "
                + "joined; start again from 0. A call reaches only the first " + McpDataEndpointService.MAX_READ_ROWS
                + " rows of a result (`rowCount` still says how many there are). Each call is a call of its own: the "
                + "owner's kept rows (`snapshot`) are cut without running anything, any other call runs the SQL again "
                + "in full, masked and limited as for the first page. Not for `snapshot: \"scheduled\"`.");
        callProps.put(McpDataEndpointService.ARG_OFFSET, offset);
        ObjectNode params = MAPPER.createObjectNode();
        params.put("type", "object");
        params.putObject("additionalProperties").putArray("type").add("string").add("integer");
        params.put("description", "Values for the endpoint's parameters, keyed as in the `parameters` schema that "
                + "CreateDataEndpoint, UpdateDataEndpoint and ListDataEndpoints return. Dates are yyyy-MM-dd; a "
                + "STRING_ENUM takes one of its values; an INTEGER a whole number within its minimum and maximum; a "
                + "STRING at most its maxLength characters. Leave one out for its default. A value that does not fit "
                + "is refused, never replaced, and nothing runs.");
        callProps.put(ARG_PARAMS, params);
        ObjectNode snapshot = MAPPER.createObjectNode();
        snapshot.put("type", "string");
        snapshot.putArray("enum").add(McpDataEndpointService.SNAPSHOT_READ).add(McpDataEndpointService.SNAPSHOT_REFRESH)
                .add(McpDataEndpointService.SNAPSHOT_SCHEDULED);
        snapshot.put("description", "For the endpoint's owner calling with no `params`: \"read\" returns the rows the owner "
                + "kept last, without running (`fromSnapshot: true`, `executedAt` is when they were kept; up to "
                + McpDataEndpointService.MAX_READ_ROWS + " rows are kept), and runs and keeps "
                + "them when none are kept or the definition changed since; \"refresh\" runs now and keeps the result in "
                + "place of the last one. A failed run keeps the last result. Anyone else, or a call with `params`, runs as "
                + "usual and keeps nothing (`fromSnapshot: false`) — a person the endpoint is shared with never gets the "
                + "owner's kept rows. \"scheduled\" is \"refresh\" for a refresh no person waits for, such as a "
                + "Conversation Trigger's — only the owner, without `params`: it does not run outside the hours this "
                + "deployment allows background refreshes, while the endpoint's DB Source already runs as many "
                + "background refreshes as the deployment allows, or when the `watched` tables have not changed since "
                + "the kept result; then it returns `skipped` with the reason instead of rows, and the kept result "
                + "stays. A person asking for fresh rows uses \"refresh\". Leave it out to run without keeping anything.");
        callProps.put(McpDataEndpointService.ARG_SNAPSHOT, snapshot);
        ObjectNode watched = MAPPER.createObjectNode();
        watched.put("type", "array");
        watched.putObject("items").put("type", "string");
        watched.put("description", "With `snapshot: \"scheduled\"` only: the tables whose change decides whether "
                + "the endpoint runs, as names (`SCHEMA.TABLE` or `TABLE`) — of these, the ones the endpoint's SQL "
                + "reads are checked; an endpoint that reads none of them runs every time. Leave it out to run every "
                + "time.");
        callProps.put(McpDataEndpointService.ARG_WATCHED, watched);
        return callProps;
    }

    // ── schema helpers ──────────────────────────────────────────────────────

    // Create 와 Update 가 같은 정의를 받는다 — 한쪽만 고치면 둘이 다른 SQL 을 받게 된다.
    private static Map<String, ObjectNode> definitionProps(String questionDescription) {
        Map<String, ObjectNode> props = new LinkedHashMap<>();
        props.put("question", stringProp(questionDescription));
        props.put("sql", stringProp("A SELECT you wrote yourself — for example one you ran with "
                + "ExecuteSql — or a statement that changes data, which the person approves first (see the tool "
                + "description). It may hold {{name}} places declared in "
                + "`parameters`. To combine tables of two DB Sources, read each source's tables in its own CTE, in "
                + "that source's SQL dialect, and let the outer SELECT read only those CTE names (DuckDB SQL); each "
                + "CTE then runs on its own source on every call."));
        props.put(ARG_PARAMETERS, parametersProp());
        ObjectNode savedSql = MAPPER.createObjectNode();
        savedSql.put("type", "integer");
        savedSql.put("minimum", 1);
        savedSql.put("description", "Instead of `sql` and `parameters`: the id of a Saved SQL of one of your own "
                + "reports, from ReadMyReport's `savedSqlIds`. Its statement and declared parameters are taken as "
                + "stored, and the endpoint runs on the DB Source that Saved SQL was saved on — the stored record "
                + "decides, not you. Give it alone. Unlike `sql` it does not need ExecuteSql: your report already ran "
                + "it.");
        props.put(McpDataEndpointSqlSource.ARG_SAVED_SQL_ID, savedSql);
        return props;
    }

    private static Map<String, ObjectNode> withTool(Map<String, ObjectNode> props, String description) {
        Map<String, ObjectNode> out = new LinkedHashMap<>(props);
        ObjectNode tool = MAPPER.createObjectNode();
        tool.putArray("type").add("object").add("null");
        tool.put("description", description);
        ObjectNode toolProps = tool.putObject("properties");
        ObjectNode title = toolProps.putObject("title");
        title.put("type", "string");
        title.put("minLength", 1);
        title.put("maxLength", McpDataEndpointService.TOOL_TITLE_MAX);
        title.put("description", "A short name for what the tool returns, in the person's words — the tool's name is "
                + "made from it.");
        ObjectNode text = toolProps.putObject("description");
        text.put("type", "string");
        text.put("minLength", 1);
        text.put("maxLength", McpDataEndpointService.TOOL_DESCRIPTION_MAX);
        text.put("description", "When to call the tool and what its rows are, written for the agent that will read "
                + "tools/list.");
        tool.putArray("required").add("title").add("description");
        tool.put("additionalProperties", false);
        out.put(ARG_TOOL, tool);
        return out;
    }

    private static Map<String, ObjectNode> withShare(Map<String, ObjectNode> props) {
        Map<String, ObjectNode> out = new LinkedHashMap<>(props);
        ObjectNode share = MAPPER.createObjectNode();
        share.put("type", "object");
        share.put("description", "Who else may call this endpoint, replacing what was set before. Give it only when "
                + "the person asks to share or unshare, and with `endpointId` alone. Each person it is shared with "
                + "calls it as themselves — their own access rules and masking, never yours — and sees it in "
                + "ListDataEndpoints and, if it is a tool, in their tools/list. They cannot change or delete it.");
        ObjectNode shareProps = share.putObject("properties");
        ObjectNode visibility = shareProps.putObject("visibility");
        visibility.put("type", "string");
        visibility.putArray("enum").add("PERSONAL").add("USERS").add("UNIVERSE");
        visibility.put("description", "PERSONAL: only you. USERS: you and the accounts in `users`. UNIVERSE: everyone "
                + "in this endpoint's Universe — only a Universe Admin or System Admin can choose it.");
        ObjectNode users = shareProps.putObject("users");
        users.put("type", "array");
        users.put("uniqueItems", true);
        users.putObject("items").put("type", "string").put("minLength", 1);
        users.put("description", "Account ids, with USERS only. Each must stand in this endpoint's Universe. An empty "
                + "list makes it PERSONAL.");
        share.putArray("required").add("visibility");
        share.put("additionalProperties", false);
        out.put(McpDataEndpointService.ARG_SHARE, share);
        return out;
    }

    private static ObjectNode parametersProp() {
        ObjectNode p = MAPPER.createObjectNode();
        p.put("type", "array");
        p.put("maxItems", SavedSqlParameters.MAX_PARAMETERS);
        p.put("description", "Values a call of the endpoint may change, only with `sql`. Each needs its place in `sql`: "
                + "DATE {{name}}, DATE_RANGE {{name_start}} and {{name_end}}, INTEGER {{name}} outside quotes, "
                + "STRING_ENUM and STRING '{{name}}' inside quotes. Prefer STRING_ENUM when the values a call may send "
                + "can be listed; STRING takes any text up to its maxLength. "
                + "`default` fills the place now and whenever a call leaves it out: write a DATE the way the column "
                + "compares it (yyyy-MM-dd, yyyyMMdd, yyyy-MM, yyyyMM or yyyy) — calls always send yyyy-MM-dd and the "
                + "server writes it in that shape; a DATE_RANGE takes [start, end]; a STRING_ENUM takes one of "
                + "`values`; an INTEGER a whole number from `min` to `max`. Other {{…}} in `sql` are date expressions "
                + "evaluated on every run.");
        ObjectNode item = p.putObject("items");
        item.put("type", "object");
        ObjectNode props = item.putObject("properties");
        ObjectNode name = props.putObject("name");
        name.put("type", "string");
        name.put("pattern", "^[A-Za-z][A-Za-z0-9_]{0,39}$");
        ArrayNode types = props.putObject("type").putArray("enum");
        types.add("DATE").add("DATE_RANGE").add("STRING_ENUM").add("INTEGER").add("STRING");
        ObjectNode values = props.putObject("values");
        values.put("type", "array");
        values.put("minItems", 1);
        values.put("maxItems", SavedSqlParameters.MAX_VALUES);
        values.put("uniqueItems", true);
        values.put("description", "STRING_ENUM only: every value a call may send, as the column holds it. No quote, "
                + "backslash or control character.");
        ObjectNode valueItem = values.putObject("items");
        valueItem.put("type", "string");
        valueItem.put("minLength", 1);
        valueItem.put("maxLength", SavedSqlParameters.MAX_VALUE_LENGTH);
        ObjectNode min = props.putObject("min");
        min.put("type", "integer");
        min.put("description", "INTEGER only, required: the smallest value a call may send.");
        ObjectNode max = props.putObject("max");
        max.put("type", "integer");
        max.put("description", "INTEGER only, required: the largest value a call may send.");
        ObjectNode maxLength = props.putObject("maxLength");
        maxLength.put("type", "integer");
        maxLength.put("minimum", 1);
        maxLength.put("maximum", SavedSqlParameters.MAX_VALUE_LENGTH);
        maxLength.put("description", "STRING only, required: the most characters a call may send. No quote, "
                + "backslash or control character is ever taken.");
        ObjectNode def = props.putObject("default");
        def.putArray("type").add("string").add("array").add("integer");
        def.put("description", "A string, [start, end] for DATE_RANGE, or a whole number for INTEGER.");
        item.putArray("required").add("name").add("type").add("default");
        item.put("additionalProperties", false);
        return p;
    }

    private static ObjectNode tool(String name, String description, ObjectNode inputSchema) {
        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", inputSchema);
        return tool;
    }

    private static ObjectNode schema(Map<String, ObjectNode> properties, List<String> required) {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        properties.forEach(props::set);
        ArrayNode req = schema.putArray("required");
        required.forEach(req::add);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static ObjectNode stringProp(String description) {
        ObjectNode p = MAPPER.createObjectNode();
        p.put("type", "string");
        p.put("description", description);
        return p;
    }

    private static ObjectNode intProp(String description) {
        ObjectNode p = MAPPER.createObjectNode();
        p.put("type", "integer");
        p.put("minimum", 0);
        p.put("description", description);
        return p;
    }
}
