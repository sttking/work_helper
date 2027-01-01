package com.daquv.quvi.service.mcp.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.answertemplate.AnswerTemplateRenderer;
import com.daquv.quvi.service.answertemplate.TemplateProblem;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;

/**
 * 데이터 표면의 {@code MakeDataResponse} — 부른 쪽이 쓴 답 문장의 구멍을 quvi-data 가 결과의 전 행에서 채운다. 숫자를 옮겨 적는
 * 것도 세는 것도 모델이 하지 않게 하는 자리다. 답의 해석(무엇을 말할지)은 여전히 부른 쪽이 쓴다 — quvi-data 가 쓰는 것은 값뿐이다.
 *
 * <p>행은 그 사람이 다른 도구로 받는 것과 같다 — SQL 은 {@code ExecuteSql} 과 같은 관문으로 읽는다. 가려진 값은 가려진 채
 * 채워지므로 가려진 열은 셀 수 없다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpDataResponseTool {

    public static final String TOOL = "MakeDataResponse";
    /** 결과 card — MCP Apps 확장을 그리는 client 는 이 자원으로 {@code structuredContent} 를 그린다. */
    public static final String UI_URI = "ui://quvi-data/data-response";
    public static final String UI_MIME = "text/html;profile=mcp-app";

    private static final String CARD_PATH = "/mcp/ui/data-response.html";
    private static volatile String card;

    static final String ARG_TEMPLATE = "template";
    static final String ARG_TABLES = "tables";
    static final String ARG_SQL = "sql";

    private static final String NOT_RUN = "this SQL was not run with ExecuteSql in this session, so its rows were "
            + "never read — this server fills numbers only from a SQL whose rows you checked. Run the SQL with ExecuteSql, "
            + "check its rows, and pass exactly that SQL (several SQLs go in as table1, table2, … and one hole can "
            + "read across them).";

    private static final String READS_NO_TABLE = "this SELECT reads no table — the values in it were typed in, not read "
            + "from data, so this server would fill them as if it had computed them. Pass a SELECT over the tables you need.";

    /** 한 번에 받는 표 수 — 행 상한은 표들을 합친 것에 걸리지만, 모델이 목록 길이를 schema 에서 먼저 보게 한다. */
    static final int MAX_TABLES = 10;

    /** 같은 표로 이만큼 연속 못 채우면 응답이 이 tool 을 그만 쓰라고 말한다. */
    static final int GIVE_UP_AFTER = 3;

    private static final String GIVE_UP_ANSWER_FIRST = "This server could not fill this sentence in " + GIVE_UP_AFTER
            + " attempts on the same data. Stop calling " + TOOL + " for it. Answer from the rows you already hold, "
            + "copy every figure exactly as it appears there, and tell the user these figures were not computed by "
            + "this server.";
    private static final String GIVE_UP_ACCURACY_FIRST = "This server could not fill this sentence in " + GIVE_UP_AFTER
            + " attempts on the same data. Stop calling " + TOOL + " for it. Do not state figures from these rows in "
            + "your own words: tell the user that the figures could not be computed for this answer, and point to the "
            + "result table or suggest asking the question another way.";

    /**
     * SQL 표를 받을지 — {@code ExecuteSql} 이 이 사람에게 서는가와 같은 판정이라 데이터 표면이 정해 넘긴다. 이 도구가 SQL 을
     * 받으면서 그 판정을 건너뛰면 {@code ExecuteSql} 을 막은 Tool Policy 를 비껴가는 길이 된다.
     *
     * @param versionId  SQL 이 도는 Semantic Layer version — null 이면 연결의 Universe main
     * @param queryScope 그 session 의 {@code ExecuteSql} 이 보관한 결과가 사는 자리 — 보관본을 읽는 SQL 도 받는다. null 이면 없다
     * @param ranSql     그 session 에서 {@code ExecuteSql} 이 돌린 문장 — SQL 표는 이 가운데 하나여야 한다. null 이면 호출 사이에 기록이 남지 않는 자리(session 없는 revision)라 대조하지 않는다
     */
    public record SqlAccess(boolean allowed, Long versionId, String queryScope, Set<String> ranSql) {

        public SqlAccess(boolean allowed, Long versionId, String queryScope) {
            this(allowed, versionId, queryScope, null);
        }

        public SqlAccess(boolean allowed, Long versionId) {
            this(allowed, versionId, null);
        }

        public static SqlAccess denied() {
            return new SqlAccess(false, null);
        }

        public SqlAccess withRanSql(Set<String> ran) {
            return new SqlAccess(allowed, versionId, queryScope, ran == null ? null : Set.copyOf(ran));
        }
    }

    private final AgentSqlService agentSqlService;
    private final DbSourceService dbConnectionService;
    private final ObjectMapper objectMapper;
    private final int maxRows;
    private AnswerTemplateRenderer renderer = new AnswerTemplateRenderer();
    private final FillFailureCounter failures =
            new FillFailureCounter(Clock.systemUTC(), Duration.ofMinutes(30).toMillis());

    public McpDataResponseTool(AgentSqlService agentSqlService, DbSourceService dbConnectionService,
                               ObjectMapper objectMapper,
                               @Value("${quvi.mcp-server.data-response.max-rows:100000}") int maxRows) {
        this.agentSqlService = agentSqlService;
        this.dbConnectionService = dbConnectionService;
        this.objectMapper = objectMapper;
        this.maxRows = maxRows;
    }

    // 생성자 밖에서 받는다 — Spring 밖 조립에는 없고, 그때 값 목록을 접는 문구는 기본 판(한국어)이다.
    @Autowired(required = false)
    void setPromptLanguage(SeedPromptLanguage promptLanguage) {
        this.renderer = new AnswerTemplateRenderer(promptLanguage.code());
    }

    /** {@link #UI_URI} 의 본문 — 바깥 자원을 하나도 부르지 않는 HTML 한 장이다(host 의 CSP 가 기본으로 막고, 에어갭 배포도 있다). */
    public static String card() {
        String loaded = card;
        if (loaded == null) {
            try (InputStream in = McpDataResponseTool.class.getResourceAsStream(CARD_PATH)) {
                if (in == null) {
                    throw new IllegalStateException(CARD_PATH + " is missing from the build");
                }
                loaded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            card = loaded;
        }
        return loaded;
    }

    // ── tools/list ──────────────────────────────────────────────────────────

    public ObjectNode definition() {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", TOOL);
        tool.put("description",
                "Writes your answer's sentence about data with every number filled in by this server from the rows themselves "
                + "— use it whenever you are about to tell the user a number from ExecuteSql results (a "
                + "value, total, average, count, difference or ratio) instead of copying or computing it yourself; a "
                + "number you type can be mistyped, one this server fills cannot. Read-only. Write `template` as the sentence "
                + "with each number left as a `{…}` hole saying where it comes from; this server evaluates every hole over "
                + "all rows of the `tables` you pass — not the sample you saw — and returns `text`, the sentence with "
                + "the values in. Show `text` to the user as it is and put your interpretation around it, without "
                + "restating its numbers: for another number, call this again. A client that renders MCP Apps also "
                + "shows `text` as a card, so the user sees the exact values even where your own words differ. "
                + "A hole is a Python f-string expression over the tables, named `table1`, `table2`… in the order of "
                + "`tables`: a column is `table1['amount']` or `df['table1.amount']` (with one table, `df['amount']` "
                + "or the bare column name), with `.sum()`, `.mean()`, `.count()` (non-empty cells), `.tolist()` and "
                + "`.iloc[i]` (negative counts from the end); `len(table1)` is the row count; in a table of "
                + "exactly one row a column is that row's value (`table1['total']`); `+ - * / // % **`, "
                + "comparisons, `and`/`or`/`not` and `x if cond else y` work, and so do `round`, `abs`, `min`, `max`, "
                + "`sum`, `len`, `int`, `float`, `str` and `sorted`. After the expression, `:` takes a format: `,` "
                + "for thousands separators and `.N` with `f` for N decimals, with `+` first to show the sign, as in "
                + "`{table1['amount'].sum():,.0f}`; there is no `%` format — write a percentage as "
                + "`{table1['a'].sum() / table1['b'].sum() * 100:.1f}%`, and put a difference in parentheses before you "
                + "divide it: `{(table1['a'].sum() - table1['b'].sum()) / table1['b'].sum() * 100:.1f}%`. Arithmetic "
                + "takes single values, never a column row by row: the sum of a product or a ratio per row is a "
                + "column of the SQL, not `table1['a'].sum() * table1['b'].sum()`. A template that cannot be filled (an "
                + "unknown column, a cell that is not a number, division by zero) fails as a whole and nothing is "
                + "half-filled: the error lists each failing hole with the rule it broke, how to fix it and an "
                + "example — fix those holes and call again. A hole cannot filter, group, sort or slice rows, so get "
                + "exactly the rows you will read first, one row per value (for example one row per month): run the "
                + "SQL that makes just those rows with ExecuteSql to see them, then put exactly that SQL, unchanged, "
                + "in `tables[].sql`. This server runs it again to fill your numbers, so it must be the SQL whose rows you "
                + "checked. `tables[].sql` takes only a SQL that ExecuteSql ran in this session (spacing and a "
                + "trailing `;` aside); any other SQL, such as a SELECT of numbers you typed in, is refused, and so is "
                + "a SELECT that reads no table (no FROM, only `DUAL`, or literal `VALUES`/`UNION ALL`) even if "
                + "ExecuteSql ran it. When you need a measure or table that SQL does not cover, run another SQL with "
                + "ExecuteSql and pass that one. Then read each value by position: "
                + "`.iloc[i]` counts rows of the whole table you passed, so check the table's row count and order "
                + "before you read by position. Masked values "
                + "stay masked, so a masked column cannot be summed. Tables whose rows together exceed what the server "
                + "allows in one call are refused: aggregate in SQL and pass that SQL instead.");
        tool.set("inputSchema", inputSchema());
        // MCP Apps(SEP-1865) — 그리는 client 는 결과를 이 자원의 card 로 사용자에게 보인다. 못 그리는 client 는 무시한다.
        tool.putObject("_meta").putObject("ui").put("resourceUri", UI_URI);
        return tool;
    }

    private ObjectNode inputSchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject(ARG_TEMPLATE).put("type", "string").put("minLength", 1).put("description",
                "The sentence to show the user, in the user's language, with each number written as a `{…}` hole");
        ObjectNode tables = props.putObject(ARG_TABLES);
        tables.put("type", "array");
        tables.put("minItems", 1);
        tables.put("maxItems", MAX_TABLES);
        tables.put("description", "The results the holes read — the first is `table1`, the second `table2`, and so on");
        ObjectNode item = tables.putObject("items");
        item.put("type", "object");
        item.put("description", "A SELECT you ran with ExecuteSql in this session");
        ObjectNode itemProps = item.putObject("properties");
        itemProps.putObject(ARG_SQL).put("type", "string").put("description",
                "The SELECT, written the same way you ran it with ExecuteSql, and it must read a table; it runs "
                + "again as you to read all its rows");
        item.putArray("required").add(ARG_SQL);
        item.put("additionalProperties", false);
        schema.putArray("required").add(ARG_TEMPLATE).add(ARG_TABLES);
        schema.put("additionalProperties", false);
        return schema;
    }

    // ── tools/call ──────────────────────────────────────────────────────────

    public JsonNode call(String userId, Map<String, Object> args, SqlAccess sqlAccess) {
        return call(userId, args, sqlAccess, false);
    }

    /**
     * @param userId      요청 스레드의 신원 — 행 경로의 Masking 과 SQL 관문이 그 스레드에 선 값으로 돈다
     * @param answerFirst 연속으로 못 채워 이 tool 을 접게 할 때, 모델이 행에서 직접 숫자를 옮겨 답해도 되는지. false 면
     *                    숫자를 말하지 않고 못 만들었다고 알리게 한다(SQL_AGENT node 의 {@code dataResponseFallback})
     */
    public JsonNode call(String userId, Map<String, Object> args, SqlAccess sqlAccess, boolean answerFirst) {
        String template = stringArg(args, ARG_TEMPLATE);
        if (template == null || template.isBlank()) {
            return McpToolSupport.toolResult(objectMapper, "'" + ARG_TEMPLATE + "' is required", true);
        }
        if (!(args.get(ARG_TABLES) instanceof List<?> specs) || specs.isEmpty()) {
            return McpToolSupport.toolResult(objectMapper,
                    "'" + ARG_TABLES + "' needs at least one SQL", true);
        }
        if (specs.size() > MAX_TABLES) {
            return McpToolSupport.toolResult(objectMapper, "'" + ARG_TABLES + "' takes at most " + MAX_TABLES
                    + " entries — aggregate in SQL so fewer tables carry the values you need", true);
        }
        Map<String, SqlResult> rows = new LinkedHashMap<>();
        ArrayNode sources = objectMapper.createArrayNode();
        List<String> accessNotices = new ArrayList<>();
        // 행 상한은 표마다가 아니라 한 호출의 전 표에 하나다 — 표가 다 읽힐 때까지 모두 heap 에 함께 있다.
        int budget = maxRows;
        for (int i = 0; i < specs.size(); i++) {
            String name = "table" + (i + 1);
            Loaded loaded;
            try {
                loaded = load(userId, specs.get(i), sqlAccess, budget);
            } catch (Refused e) {
                return McpToolSupport.toolResult(objectMapper, name + ": " + e.getMessage(), true);
            }
            rows.put(name, loaded.rows());
            budget -= loaded.rows().rowCount();
            loaded.accessNotices().stream().filter(n -> !accessNotices.contains(n)).forEach(accessNotices::add);
            ObjectNode source = loaded.source();
            source.put("name", name);
            source.put("rowCount", loaded.rows().rowCount());
            sources.add(source);
        }

        AnswerTemplateRenderer.Filled filled = renderer.fill(template, rows);
        String attempt = attemptKey(userId, specs);
        if (!filled.problems().isEmpty()) {
            return notFilled(filled, rows, attempt, answerFirst);
        }
        failures.succeeded(attempt);
        AnswerTemplateRenderer.Rendered rendered = filled.rendered();

        ObjectNode out = objectMapper.createObjectNode();
        out.put("text", rendered.text());
        out.put("notice", "Show `text` to the user as it is — this server filled every number in it from the rows. "
                + "Do not restate those numbers in your own words; for another number, call " + TOOL + " again.");
        // 모델은 문장만 읽으면 된다 — 조각과 출처는 card 가 값마다 "어느 식이 어느 표에서" 를 보이는 데 쓴다. 모델에게 하는 말
        // (notice)은 card 에 싣지 않고, Access Rule 고지는 사람에게 하는 말이라 둘 다에 싣는다.
        ObjectNode structured = objectMapper.createObjectNode();
        structured.put("text", rendered.text());
        if (!accessNotices.isEmpty()) {
            out.putObject("notices").set("access", objectMapper.valueToTree(accessNotices));
            structured.putObject("notices").set("access", objectMapper.valueToTree(accessNotices));
        }
        ArrayNode parts = structured.putArray("parts");
        for (AnswerTemplateRenderer.Part part : rendered.parts()) {
            ObjectNode p = parts.addObject();
            p.put("text", part.text());
            if (part.expression() != null) {
                p.put("expression", part.expression());
            }
        }
        structured.set("tables", sources);
        ObjectNode result = (ObjectNode) McpToolSupport.toolResult(objectMapper,
                McpToolSupport.serialize(objectMapper, out), false);
        result.set("structuredContent", structured);
        return result;
    }

    /** 같은 사람이 같은 표(SQL)로 부른 시도들의 열쇠 — 템플릿이 달라도 같다. */
    private static String attemptKey(String userId, List<?> specs) {
        StringBuilder key = new StringBuilder(userId);
        for (Object spec : specs) {
            key.append('|');
            if (spec instanceof Map<?, ?> raw) {
                Object sql = raw.get(ARG_SQL);
                key.append(sql != null ? "sql:" + sql.toString().strip() : "");
            }
        }
        return key.toString();
    }

    /**
     * 린터의 보고처럼 못 채운 구멍마다 어느 식이 어떤 규칙을 어겼는지, 어떻게 고치는지, 고친 예를 돌려준다. 같은 표로 {@value
     * #GIVE_UP_AFTER} 번째 못 채우면 이 tool 을 접고 답하라는 출구를 더한다.
     */
    private JsonNode notFilled(AnswerTemplateRenderer.Filled filled, Map<String, SqlResult> rows, String attempt,
                               boolean answerFirst) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put("error", "TEMPLATE_NOT_FILLED");
        out.put("holes", filled.holes());
        ArrayNode problems = out.putArray("problems");
        for (TemplateProblem problem : filled.problems()) {
            ObjectNode p = problems.addObject();
            p.put("hole", problem.hole());
            if (problem.expression() != null) {
                p.put("expression", problem.expression());
            }
            p.put("rule", problem.rule().name());
            p.put("message", problem.message());
            p.put("fix", problem.fix());
            if (problem.example() != null) {
                p.put("example", problem.example());
            }
        }
        ArrayNode tables = out.putArray("tables");
        rows.forEach((name, result) -> {
            ObjectNode t = tables.addObject();
            t.put("name", name);
            t.put("rowCount", result.rowCount());
            ArrayNode columns = t.putArray("columns");
            result.columnNames().forEach(columns::add);
        });
        out.put("next", "Rewrite only the holes in `problems`, keep the rest of the sentence as it is, and call "
                + TOOL + " again.");
        if (failures.failed(attempt) >= GIVE_UP_AFTER) {
            out.put("giveUp", answerFirst ? GIVE_UP_ANSWER_FIRST : GIVE_UP_ACCURACY_FIRST);
        }
        return McpToolSupport.toolResult(objectMapper, McpToolSupport.serialize(objectMapper, out), true);
    }

    /** @param accessNotices 이 표가 SQL 로 읽혀 셰이핑이 걸렸을 때의 고지 문장 */
    private record Loaded(SqlResult rows, ObjectNode source, List<String> accessNotices) {
    }

    /** 표 하나를 읽지 못한 이유 — 부른 쪽에게 그대로 간다. */
    private static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    /** @param budget 이 표가 더 들일 수 있는 행 수 — 넘으면 다 읽기 전에 거절한다 */
    private Loaded load(String userId, Object spec, SqlAccess sqlAccess, int budget) {
        if (!(spec instanceof Map<?, ?> raw)) {
            throw new Refused("each entry of '" + ARG_TABLES + "' is an object");
        }
        Object sql = raw.get(ARG_SQL);
        if (sql != null && !sql.toString().isBlank()) {
            return select(userId, sql.toString(), sqlAccess, budget);
        }
        throw new Refused("give 'sql'");
    }

    // 거절(4xx·인자 오류)은 부른 쪽이 고칠 단서라 그 문장 그대로 낸다. 그 밖(DB driver·저장소·전송)의 원문은 내부 주소·경로를
    // 실어 밖의 client 에 내지 않는다 — 일반 문장과 오류 ID 만 내고, 원문은 그 ID 를 단 ERROR 줄에만 남긴다.
    private static String failureText(RuntimeException e, String what, String where) {
        if (McpToolSupport.isRefusal(e)) {
            log.info("MakeDataResponse: {} ({}): {}", what, where, McpToolSupport.loggableRefusal(e));
        } else {
            log.error("MakeDataResponse: {} [오류 ID: {}] ({})", what, AgentExceptions.currentReferenceId(), where, e);
        }
        return McpToolSupport.errorText(e);
    }

    private Loaded select(String userId, String sql, SqlAccess sqlAccess, int budget) {
        if (!sqlAccess.allowed()) {
            throw new Refused("'sql' runs as ExecuteSql, which is not available to you here");
        }
        if (sqlAccess.ranSql() != null && !ran(sqlAccess.ranSql(), sql)) {
            throw new Refused(NOT_RUN);
        }
        DbSource conn = dbConnectionService.defaultDbSourceForTurn(userId).orElse(null);
        if (conn == null) {
            throw new Refused("there is no DB Source to run 'sql' on");
        }
        if (readsNoTable(sql, conn)) {
            throw new Refused(READS_NO_TABLE);
        }
        SqlQueryResultDto result;
        try {
            AgentSqlService.Statement statement = AgentSqlService.Statement.of(conn, userId, sqlAccess.versionId(), sql);
            // 남은 몫이 0 이어도 한 행은 읽는다 — 빈 표는 받고, 한 행이라도 있으면 아래에서 거절한다.
            result = agentSqlService.read(statement.inScope(sqlAccess.queryScope(), false, statement.readChars()), 0,
                    Math.max(1, budget), true).rows();
        } catch (AgentSqlService.Refusal e) {
            throw new Refused(e.getMessage());
        } catch (BusinessException e) {
            throw new Refused(failureText(e, "SQL 실행 거절", "userId=" + userId));
        } catch (RuntimeException e) {
            throw new Refused("the SQL failed: " + failureText(e, "SQL 실행 실패", "userId=" + userId));
        }
        if (result.truncated() || result.rows().size() > budget) {
            throw new Refused(tooMany(budget));
        }
        List<ColumnHeader> columns = new ArrayList<>();
        for (TablePreviewDto.PreviewColumn c : result.columns()) {
            columns.add(new ColumnHeader(c.name(), ColumnType.OTHER));
        }
        ObjectNode source = objectMapper.createObjectNode();
        source.put(ARG_SQL, sql);
        return new Loaded(new SqlResult(columns, result.rows()), source, result.accessNotices());
    }

    // 표를 하나도 읽지 않는 문장(FROM 없음·DUAL 만·리터럴 VALUES/UNION ALL)의 값은 데이터에서 나온 것이 아니라 모델이 적은 것이다.
    // FROM 에 아무 표나 끼운 문장은 가릴 수 없다 — 여기서 막는 것은 싸게 알 수 있는 모양뿐이다. 어느 방언으로도 읽지 못한 문장은
    // 막지 않는다: 잘못 막는 것이 이 검사가 없던 때보다 나쁘다.
    static boolean readsNoTable(String sql, DbSource conn) {
        List<String> dialects = new ArrayList<>();
        dialects.add("duckdb");
        if (conn.getDbType() != null) {
            dialects.add(0, conn.resolveDialect());
        }
        for (String token : dialects) {
            if (token == null || !Dialect.supports(token)) {
                continue;
            }
            try {
                Dialect readAs = Dialect.of(token);
                return SqlReferences.extract(SqlAst.parseOne(sql, readAs), readAs, null).tables().stream()
                        .allMatch("dual"::equalsIgnoreCase);
            } catch (RuntimeException e) {
                // 다음 방언으로 읽어 본다.
            }
        }
        return false;
    }

    // 공백 폭과 끝 세미콜론만 같게 본다 — 글자 하나라도 다르면 다른 문장이다. 상수 하나 바꾼 문장이 확인한 행으로 보이면 안 된다.
    static boolean ran(Set<String> ranSql, String sql) {
        String key = statementKey(sql);
        return ranSql.stream().anyMatch(r -> statementKey(r).equals(key));
    }

    private static String statementKey(String sql) {
        String s = sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).stripTrailing();
        }
        return s.replaceAll("\\s+", " ");
    }

    private String tooMany(int budget) {
        if (budget == maxRows) {
            return "it has more than " + maxRows + " rows — aggregate in SQL and pass that SQL instead";
        }
        return "with the tables before it, the rows exceed " + maxRows + " in one call — aggregate in SQL and pass "
                + "that SQL instead";
    }
}
