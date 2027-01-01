package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.TableAlias;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 조립 SQL 의 표 함수({@code LOGISTIC_FIT}·{@code LINEAR_FIT}·{@code COX_FIT}·{@code KMEANS_FIT})를 실행 전에 펼친다 — 입력 위에서 계산하고, 그 결과를 이 Query Scope 의 새 보관
 * 표로 실은 뒤 호출 자리를 그 표 이름으로 바꾼다. 나머지 문장은 agent 가 쓴 그대로다.
 *
 * <p>함수는 SQL 이 표현하지 못하는 연산 하나만 한다 — 수렴할 때까지 도는 적합, 행렬을 푸는 적합. 분할·점수·순위는 그 표를 읽는
 * SQL 의 몫이다.
 * 인자 열이 일반 사용자에게 가려진 열이면 계산하지 않는다 — 계산 표는 가려진 값으로 돌아갈 계보를 갖지 않는다.
 */
@Slf4j
public class AssemblyFunctions {

    static final String TERM = "term";
    static final String ESTIMATE = "estimate";
    static final String STD_ERROR = "std_error";
    static final String INTERCEPT = "(intercept)";

    static final String CLUSTER = "cluster";
    static final String SIZE = "size";
    static final String CENTER = "center";

    private static final int MAX_K = 50;

    private static final Dialect DIALECT = Dialect.of("duckdb");
    private static final SqlAnalysisService INPUT_JUDGMENT = new SqlAnalysisService(null, "duckdb");
    private static final Pattern IDENTIFIER = Pattern.compile("\"((?:[^\"]|\"\")+)\"|([\\p{L}_][\\p{L}\\p{N}_$]*)");

    private static final Set<String> FIT_ARGS = Set.of("y", "x");
    private static final Set<String> COX_ARGS = Set.of("time", "event", "x");
    private static final Set<String> KMEANS_ARGS = Set.of("x", "k");

    private final FederationSubstrate substrate;
    private final Supplier<SensitiveMasker.Catalog> userCatalog;
    private final List<String> computed = new ArrayList<>();

    /** @param userCatalog 일반 사용자에게 가리는 열의 사전. null 을 주면 가리는 열이 없는 배포다 */
    public AssemblyFunctions(FederationSubstrate substrate, Supplier<SensitiveMasker.Catalog> userCatalog) {
        this.substrate = substrate;
        this.userCatalog = userCatalog;
    }

    /** @throws AssemblyFunctionRefusal 함수 이름 뒤 괄호나 인자가 읽히지 않을 때 */
    public static boolean mentions(String sql) {
        return !AssemblyFunctionCall.find(sql).isEmpty();
    }

    /** 함수가 계산해 실은 표의 이름 꼴인가 — 적재 이름({@link LoadName})과 이름공간이 겹치지 않는다. */
    public static boolean computedName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String function : AssemblyFunctionCall.FUNCTIONS) {
            String base = computedBase(function) + "_";
            if (lower.length() > base.length() && lower.startsWith(base)
                    && lower.substring(base.length()).chars().allMatch(Character::isDigit)) {
                return true;
            }
        }
        return false;
    }

    // "load=true 로 보관하라" 만 읽은 agent 는 보관 표를 읽는 SELECT 에 load=true 를 붙이고, 그 문장은 소스 DB 로 가 '없는 표' 가
    // 된다 — 보관된 결과 위의 행은 괄호 입력으로 넘긴다는 것을 먼저 말한다. 거꾸로 소스 표를 읽는 WITH 정의에 "load=true 없이" 를
    // 말하면 맞는 길을 막는다 — 정의가 무엇을 읽는지 알 때만 그 정의를 짚는다.
    private static AssemblyFunctionRefusal notStored(AssemblyFunctionCall call, OuterDefinitions.Definition definition,
                                                     Map<String, String> loaded) {
        String fn = call.function();
        String stored = loaded.isEmpty() ? "" : "; stored now: " + String.join(", ", loaded.values());
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.NOT_STORED, switch (definition.reach()) {
            case STORED -> fn + ": '" + call.table() + "' is a name this statement's WITH defines, not a stored result "
                    + "— pass it as a parenthesized SELECT: " + fn + "((SELECT * FROM " + call.table() + "), …). "
                    + "A SELECT over stored results runs as it is, never with load=true" + stored;
            case SOURCE -> fn + ": '" + call.table() + "' is a name this statement's WITH defines over '"
                    + definition.source() + "', which is not a stored result — a fit reads only stored results. Store "
                    + "those rows first: run the SELECT over '" + definition.source() + "' on its own with load=true "
                    + "(not this statement), then pass its loadedTable" + stored;
            case NONE -> fn + ": '" + call.table() + "' is not a stored result of this question — pass a loadedTable, "
                    + "or rows derived from one as a parenthesized SELECT: " + fn + "((SELECT … FROM <loadedTable>), …), "
                    + "which runs without load=true. Rows not stored yet are stored first: run their SELECT over the "
                    + "source tables with load=true and pass its loadedTable" + stored;
        });
    }

    private static String computedBase(String function) {
        return function.toLowerCase(Locale.ROOT);
    }

    /**
     * @return 호출을 계산 표 이름으로 바꾼 문장. 호출이 없으면 null
     * @throws AssemblyFunctionRefusal 호출을 읽을 수 없거나, 표가 보관된 것이 아니거나, 계산이 전제를 못 채웠을 때
     */
    public String expand(String workflowId, String sql) {
        computed.clear();
        List<AssemblyFunctionCall> calls = AssemblyFunctionCall.find(sql);
        if (calls.isEmpty()) {
            return null;
        }
        Map<String, String> loaded = new LinkedHashMap<>();
        for (String name : substrate.loadedNames(workflowId)) {
            loaded.put(name.toLowerCase(Locale.ROOT), name);
        }
        if (loaded.isEmpty()) {
            // 이어지는 질문의 agent 는 앞 질문의 loadedTable 을 대화에서 보고 다시 짚는다 — 보관은 그 질문과 함께 끝난다.
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.NOT_STORED, calls.get(0).function()
                    + ": nothing is stored in this question yet — results stored by an earlier question end with it. "
                    + "Run the SELECT that gives its input with load=true and pass its loadedTable");
        }
        List<AssemblyFunctionCall> resolved = OuterDefinitions.carry(sql, calls);
        for (AssemblyFunctionCall call : resolved) {
            requireOneReadOnlyQuery(call);
        }
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        try {
            for (int i = 0; i < resolved.size(); i++) {
                AssemblyFunctionCall call = resolved.get(i);
                String table = null;
                if (call.table() != null) {
                    table = loaded.get(call.table().toLowerCase(Locale.ROOT));
                    if (table == null) {
                        throw notStored(call, OuterDefinitions.definition(sql, calls, i, call.table(),
                                loaded.keySet()), loaded);
                    }
                }
                String name = freshName(workflowId, computedBase(call.function()));
                computed.add(name);
                try {
                    switch (call.function()) {
                        case AssemblyFunctionCall.LOGISTIC_FIT -> logistic(workflowId, table, name, call);
                        case AssemblyFunctionCall.LINEAR_FIT -> linear(workflowId, table, name, call);
                        case AssemblyFunctionCall.COX_FIT -> cox(workflowId, table, name, call);
                        case AssemblyFunctionCall.KMEANS_FIT -> kmeans(workflowId, table, name, call);
                        default -> throw invalid(call, "no such function");
                    }
                    inheritAccess(workflowId, table, name, call);
                } catch (InputDoesNotRun e) {
                    throw notCarried(e, call, OuterDefinitions.unreadable(sql, calls));
                }
                out.append(sql, cursor, call.start()).append(q(name));
                cursor = call.end();
            }
        } catch (RuntimeException e) {
            // 뒤 호출이 거절되면 앞 호출이 실은 표는 어떤 결과에도 짚이지 않은 채 보관명으로 남는다 — 다음 거절의 "stored now"
            // 목록에 섞이고, 고쳐 쓴 문장이 같은 계산을 _2, _3 으로 다시 쌓는다.
            discard(workflowId);
            throw e;
        }
        out.append(sql.substring(cursor));
        return out.toString();
    }

    // 펼친 문장에는 계산 표 이름만 남는다 — 입력을 좁힌 셰이핑을 옮겨 두지 않으면 좁은 행으로 적합한 계수가 고지 없이 나간다.
    private void inheritAccess(String workflowId, String table, String name, AssemblyFunctionCall call) {
        LoadLineageRegistry lineage = substrate.lineage();
        if (lineage != null) {
            lineage.recordAccess(workflowId, name, lineage.accessOf(workflowId,
                    table != null ? Set.of(table) : identifiers(call.query())));
        }
    }

    // 입력은 계산 중에 substrate 에서 먼저 돌고, 펼친 문장에는 계산 표 이름만 남아 조립의 읽기 전용 판정이 입력을 보지 못한다 —
    // 여기서 같은 판정을 걸지 않으면 '(SELECT …); DROP TABLE …; SELECT …' 의 앞 문장들이 이 Query Scope 의 보관본을 바꾼다.
    private static void requireOneReadOnlyQuery(AssemblyFunctionCall call) {
        if (call.query() == null) {
            return;
        }
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(INPUT_JUDGMENT, call.query());
        if (!verdict.passed()) {
            throw invalid(call, "the parenthesized input must be one read-only SELECT over stored results — "
                    + verdict.reason());
        }
    }

    /** 마지막 {@link #expand} 가 실은 계산 표를 걷는다 — 펼친 문장이 거부되거나 실행에 실패해 돌지 않았을 때 부른다. */
    public void discard(String workflowId) {
        for (String name : computed) {
            substrate.dropLoad(workflowId, name);
        }
        computed.clear();
    }

    private void logistic(String workflowId, String table, String name, AssemblyFunctionCall call) {
        checkArgs(call, FIT_ARGS, List.of("y", "x"));
        String input = inputOf(table, call);
        Map<String, String> actual = columnsOf(workflowId, input, call);
        String y = column(call, actual, text(call, "y"));
        List<String> x = columnList(call, actual, "x", List.of(y));
        List<String> roles = concat(List.of(y), x);
        refuseMasked(workflowId, table, call, roles);

        double[][] data = collect(workflowId, input, roles, call).verified(call);
        int n = data.length;
        int[] yv = new int[n];
        double[][] design = new double[n][x.size() + 1];
        int events = 0;
        long notBinary = 0;
        for (int i = 0; i < n; i++) {
            if (data[i][0] != 0 && data[i][0] != 1) {
                notBinary++;
            }
            yv[i] = data[i][0] == 1 ? 1 : 0;
            events += yv[i];
            design[i][0] = 1;
            System.arraycopy(data[i], 1, design[i], 1, x.size());
        }
        if (notBinary > 0) {
            throw declined(call, "NOT_BINARY", notBinary + " rows have a " + y + " that is not 0 or 1 — "
                    + "map it to 0/1 in the input SELECT");
        }
        if (events == 0 || events == n) {
            throw declined(call, "ONE_CLASS", "every row has " + y + " = " + (events == 0 ? 0 : 1)
                    + " — there is nothing to fit");
        }
        if (n <= x.size() + 1) {
            throw declined(call, "TOO_FEW_ROWS", n + " rows for " + (x.size() + 1) + " coefficients");
        }
        LogisticFit.Fit fit = LogisticFit.fit(design, yv);
        storeTerms(workflowId, name, x, true, fit.estimate(), fit.stdError());
    }

    private void linear(String workflowId, String table, String name, AssemblyFunctionCall call) {
        checkArgs(call, FIT_ARGS, List.of("y", "x"));
        String input = inputOf(table, call);
        Map<String, String> actual = columnsOf(workflowId, input, call);
        String y = column(call, actual, text(call, "y"));
        List<String> x = columnList(call, actual, "x", List.of(y));
        refuseMasked(workflowId, table, call, concat(List.of(y), x));

        List<String> roles = concat(List.of(y), x);
        NumericRows rows = collect(workflowId, input, roles, call);
        double[][] data = rows.verified(call);
        int n = data.length;
        if (n <= x.size() + 1) {
            throw declined(call, "TOO_FEW_ROWS", n + " rows for " + (x.size() + 1) + " coefficients");
        }
        double[] yv = new double[n];
        double[][] design = new double[n][x.size() + 1];
        for (int i = 0; i < n; i++) {
            yv[i] = data[i][0];
            design[i][0] = 1;
            System.arraycopy(data[i], 1, design[i], 1, x.size());
        }
        LinearFit.Fit fit = LinearFit.fit(design, yv);
        storeTerms(workflowId, name, x, true, fit.estimate(), fit.stdError());
    }

    private void cox(String workflowId, String table, String name, AssemblyFunctionCall call) {
        checkArgs(call, COX_ARGS, List.of("time", "event", "x"));
        String input = inputOf(table, call);
        Map<String, String> actual = columnsOf(workflowId, input, call);
        String time = column(call, actual, text(call, "time"));
        String event = column(call, actual, text(call, "event"));
        if (time.equalsIgnoreCase(event)) {
            throw invalid(call, "'" + time + "' is given as both time and event");
        }
        List<String> x = columnList(call, actual, "x", List.of(time, event));
        List<String> roles = concat(List.of(time, event), x);
        refuseMasked(workflowId, table, call, roles);

        NumericRows rows = collect(workflowId, input, roles, call);
        double[][] data = rows.verified(call);
        int n = data.length;
        double[] tv = new double[n];
        int[] ev = new int[n];
        double[][] xv = new double[n][x.size()];
        int events = 0;
        long notBinary = 0;
        long negative = 0;
        for (int i = 0; i < n; i++) {
            tv[i] = data[i][0];
            if (data[i][1] != 0 && data[i][1] != 1) {
                notBinary++;
            }
            ev[i] = data[i][1] == 1 ? 1 : 0;
            events += ev[i];
            if (tv[i] < 0) {
                negative++;
            }
            System.arraycopy(data[i], 2, xv[i], 0, x.size());
        }
        if (notBinary > 0) {
            throw declined(call, "NOT_BINARY", notBinary + " rows have an " + event + " that is not 0 or 1 — "
                    + "1 for the event, 0 for censored; map it in the input SELECT");
        }
        if (negative > 0) {
            throw declined(call, "NEGATIVE_TIME", negative + " rows have a negative " + time + " — compute the "
                    + "duration in the input SELECT");
        }
        if (events == 0) {
            throw declined(call, "NO_EVENTS", "no row has " + event + " = 1 — there is nothing to fit");
        }
        if (events <= x.size()) {
            throw declined(call, "TOO_FEW_EVENTS", events + " events for " + x.size() + " coefficients");
        }
        CoxFit.Fit fit = CoxFit.fit(tv, ev, xv);
        storeTerms(workflowId, name, x, false, fit.estimate(), fit.stdError());
    }

    private void kmeans(String workflowId, String table, String name, AssemblyFunctionCall call) {
        checkArgs(call, KMEANS_ARGS, List.of("x", "k"));
        int k;
        try {
            k = Integer.parseInt(text(call, "k"));
        } catch (NumberFormatException e) {
            throw invalid(call, "'k' takes a whole number of clusters, such as k := 3");
        }
        if (k < 2 || k > MAX_K) {
            throw invalid(call, "'k' is between 2 and " + MAX_K + " — " + k);
        }
        String input = inputOf(table, call);
        Map<String, String> actual = columnsOf(workflowId, input, call);
        List<String> x = columnList(call, actual, "x", List.of());
        refuseMasked(workflowId, table, call, x);

        double[][] data = collect(workflowId, input, x, call).verified(call);
        if (data.length < k) {
            throw declined(call, "TOO_FEW_ROWS", data.length + " rows for k = " + k);
        }
        KMeansFit.Fit fit = KMeansFit.fit(data, k);
        List<Object[]> out = new ArrayList<>();
        for (int c = 0; c < k; c++) {
            for (int j = 0; j < x.size(); j++) {
                out.add(new Object[]{c + 1, fit.sizes()[c], x.get(j), fit.centers()[c][j]});
            }
        }
        store(workflowId, name, List.of(
                new ColumnHeader(CLUSTER, ColumnType.INTEGER),
                new ColumnHeader(SIZE, ColumnType.INTEGER),
                new ColumnHeader(TERM, ColumnType.VARCHAR),
                new ColumnHeader(CENTER, ColumnType.DOUBLE)), out);
    }

    private void storeTerms(String workflowId, String name, List<String> x, boolean intercept, double[] estimate,
                            double[] stdError) {
        List<Object[]> rows = new ArrayList<>();
        int offset = intercept ? 1 : 0;
        if (intercept) {
            rows.add(new Object[]{INTERCEPT, estimate[0], stdError[0]});
        }
        for (int j = 0; j < x.size(); j++) {
            rows.add(new Object[]{x.get(j), estimate[j + offset], stdError[j + offset]});
        }
        store(workflowId, name, List.of(
                new ColumnHeader(TERM, ColumnType.VARCHAR),
                new ColumnHeader(ESTIMATE, ColumnType.DOUBLE),
                new ColumnHeader(STD_ERROR, ColumnType.DOUBLE)), rows);
    }

    private static String inputOf(String table, AssemblyFunctionCall call) {
        return table != null ? q(table) : "(" + call.query() + ")";
    }

    /** x 열 목록을 입력의 실제 열로 풀고, 역할 사이 겹침과 같은 열이 두 번 나오는 것을 거절한다. */
    private static List<String> columnList(AssemblyFunctionCall call, Map<String, String> actual, String arg,
                                           List<String> others) {
        List<String> out = new ArrayList<>();
        for (String c : names(call, arg)) {
            String resolved = column(call, actual, c);
            for (String other : others) {
                if (resolved.equalsIgnoreCase(other)) {
                    throw invalid(call, "'" + c + "' is given twice among the arguments");
                }
            }
            if (out.contains(resolved)) {
                throw invalid(call, "'" + c + "' is given twice among the arguments");
            }
            out.add(resolved);
        }
        return out;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private NumericRows collect(String workflowId, String input, List<String> roles, AssemblyFunctionCall call) {
        StringBuilder select = new StringBuilder("SELECT ");
        for (int i = 0; i < roles.size(); i++) {
            select.append(i == 0 ? "" : ", ").append(q(roles.get(i)));
        }
        select.append(" FROM ").append(input).append(" AS quvi_fit_input");
        NumericRows rows = new NumericRows(roles);
        try {
            substrate.queryStreaming(workflowId, select.toString(), rows);
        } catch (RuntimeException e) {
            // 열 이름은 이미 풀렸다 — 바깥 WITH 를 못 실은 실패(InputDoesNotRun)로 읽히면 엉뚱한 까닭이 붙는다.
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.INVALID_CALL,
                    inputFailure(workflowId, input, call, e));
        }
        return rows;
    }

    /** 입력 행을 숫자 행렬로 모은다. 결측과 숫자 아닌 값은 세어 두었다가 한 번에 거절한다. */
    private static final class NumericRows implements SqlExecutor.RowBatchHandler {
        private final List<String> names;
        private final List<double[]> rows = new ArrayList<>();
        private long missing;
        private long overflow;
        private final Set<String> notNumeric = new LinkedHashSet<>();

        NumericRows(List<String> names) {
            this.names = names;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            // 열은 문장을 쓴 쪽이 안다.
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] r : batch) {
                double[] row = new double[names.size()];
                boolean skip = false;
                for (int j = 0; j < row.length; j++) {
                    if (r[j] == null) {
                        missing++;
                        skip = true;
                        break;
                    }
                    Double v = number(r[j]);
                    if (v == null || v.isNaN() || v.isInfinite()) {
                        notNumeric.add(names.get(j));
                        skip = true;
                    } else {
                        row[j] = v;
                    }
                }
                if (!skip) {
                    // 상한을 넘은 행은 담지 않고 센다 — 끝까지 흘려도 힙은 상한에서 멈추고, 끝에서 거절한다.
                    if (rows.size() >= MAX_FIT_ROWS) {
                        overflow++;
                    } else {
                        rows.add(row);
                    }
                }
            }
        }

        double[][] verified(AssemblyFunctionCall call) {
            if (overflow > 0) {
                throw declined(call, "TOO_MANY_ROWS", tooManyRows(rows.size() + overflow));
            }
            if (!notNumeric.isEmpty()) {
                throw declined(call, "NOT_NUMERIC", String.join(", ", notNumeric) + " must be numeric — turn a "
                        + "category into 0/1 columns with CASE WHEN in the input SELECT");
            }
            if (missing > 0) {
                throw declined(call, "MISSING", missing + " rows have an empty value in " + String.join(", ", names)
                        + " — filter or fill them in the input SELECT");
            }
            return rows.toArray(new double[0][]);
        }
    }

    private static Double number(Object v) {
        if (v instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        if (v instanceof BigDecimal bd) {
            return bd.doubleValue();
        }
        if (v instanceof Number num) {
            return num.doubleValue();
        }
        return null;
    }

    /**
     * 가림 판정은 일반 사용자 기준이다 — 이 자리는 답을 읽을 사람의 역할을 모른다. 열 이름도 대조한다: 계보가 없는 열(추출에서
     * 별칭만 붙은 열)은 이름만 남는데, 결과 masker 도 이름으로 가린다.
     */
    private void refuseMasked(String workflowId, String table, AssemblyFunctionCall call, List<String> roles) {
        SensitiveMasker.Catalog catalog = userCatalog == null ? null : userCatalog.get();
        if (catalog == null || catalog.isEmpty()) {
            return;
        }
        Map<String, String> bare = table == null ? bareColumns(call.query()) : Map.of();
        Set<String> named = table == null ? identifiers(call.query()) : Set.of();
        Set<String> stored = table == null ? storedColumns(workflowId, named) : Set.of();
        Set<String> everything = new LinkedHashSet<>(named);
        everything.addAll(stored);
        List<String> masked = new ArrayList<>();
        for (String column : roles) {
            boolean hidden = masked(workflowId, table, column, catalog);
            if (table == null) {
                // 괄호 입력은 열 이름을 새로 붙인다 — SELECT ssn AS v 의 v 는 이름으로도 계보로도 가린 열이 아니다. 맨 열로
                // 되짚히면 그 원본 열을, 식·집합연산·되짚지 못한 열이면 입력이 짚는 이름 전부를 대조한다: 결과 masker 가
                // 되짚지 못한 파생식을 다루는 것과 같은 fail-closed 다. 계산 표는 계보가 없어 뒤에서 가릴 곳이 없다.
                String source = bare == null ? null : bare.get(column.toLowerCase(Locale.ROOT));
                Set<String> reads;
                if (source != null && stored.contains(source.toLowerCase(Locale.ROOT))) {
                    reads = Set.of(source);
                } else if (bare == null || source != null && !source.isEmpty()) {
                    // 새 이름에서 멈췄다 — linear_1 AS t(v, w) 처럼 원본 열을 한 번도 짚지 않고도 이름이 바뀌므로, 입력이 읽는
                    // 적재의 열까지 전부 대조한다.
                    reads = everything;
                } else {
                    reads = named;
                }
                for (String read : reads) {
                    hidden |= masked(workflowId, null, read, catalog);
                }
            }
            if (hidden) {
                masked.add(column);
            }
        }
        if (!masked.isEmpty()) {
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.MASKED_COLUMN, call.function() + ": "
                    + String.join(", ", masked) + " " + (masked.size() == 1 ? "is a column" : "are columns")
                    + " masked from users, so it cannot be computed on — leave it out of the arguments");
        }
    }

    private boolean masked(String workflowId, String table, String column, SensitiveMasker.Catalog catalog) {
        if (catalog.sensitive().containsKey(column.toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String physical : physicalColumns(workflowId, table, column)) {
            if (catalog.sensitive().containsKey(physical.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return maskedInResults(workflowId, table, column, catalog);
    }

    // 계보(Code Mapping 재료)는 함수를 지나 첫 인자로 되짚고 집계·연산은 비워, COALESCE(nick_name, ssn)·AVG(ssn)·ssn * 1 로 실은
    // 열을 평문이나 계보 없는 열로 보인다. 조립 결과를 가리는 판정(toMasking → SensitiveMasker)과 같은 규칙으로도 본다: Masking
    // 되짚기가 민감 컬럼이거나, 되짚지 못한 열인데 그 적재의 추출 문장이 민감 컬럼을 짚었으면 가린 열이다.
    private boolean maskedInResults(String workflowId, String table, String column, SensitiveMasker.Catalog catalog) {
        LoadLineageRegistry lineage = substrate.lineage();
        if (lineage == null) {
            return false;
        }
        String key = column.toLowerCase(Locale.ROOT);
        for (String load : table != null ? Set.of(table) : substrate.loadedNames(workflowId)) {
            LoadLineageRegistry.MaskingTrace trace = lineage.toMasking(workflowId, Map.of(key, column),
                    Map.of(key, load), Set.of(load));
            String origin = trace.aliasTrace().get(key);
            if (origin.isEmpty() ? SensitiveMasker.touchesSensitive(catalog, trace.reach(), null)
                    : catalog.sensitive().containsKey(origin.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    // 결과 열(소문자) → 그 값이 그대로 오는 입력 열, 식을 거친 열은 빈 문자열. 집합연산은 헤더를 첫 갈래가 정하고 값은
    // 모든 갈래에서 와, 첫 갈래로 되짚으면 뒤 갈래의 가린 열이 지난다 — 비운다. 읽지 못한 문장도 비운다(전부 되짚지 못한 열이
    // 된다). 열 목록이 붙인 이름을 본문의 열로 옮길 수 없으면 null 이다.
    private static Map<String, String> bareColumns(String query) {
        if (query == null) {
            return Map.of();
        }
        try {
            Expression root = SqlAst.parseOne(query, DIALECT);
            if (!spellOutNames(root)) {
                return null;
            }
            return AstNodes.hasSetOperation(query) || rewritesStar(root) ? Map.of()
                    : SelectAliasTrace.extractForMasking(root);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    // * REPLACE (x1 AS x2) 는 열 이름을 그대로 두고 값을 바꾼다 — 되짚기는 * 를 원본 열로 읽는다.
    private static boolean rewritesStar(Expression root) {
        return root.findAll(Star.class).stream()
                .anyMatch(star -> !star.list("rename").isEmpty() || !star.list("replace").isEmpty());
    }

    // 되짚기는 열 목록(t(v, w))과 같은 SELECT 의 별칭을 다시 부른 이름을 모른다 — 새 이름을 적재의 열로 읽고, 그 이름이 마침 다른
    // 적재 열과 같으면 그 열로 판정한다. 되짚기 전에 열 목록은 본문의 별칭으로 옮기고, 다시 부른 별칭은 비운다.
    // 옮길 수 없는 이름이 있으면 false.
    private static boolean spellOutNames(Expression root) {
        for (Select select : root.findAll(Select.class)) {
            blankReusedAliases(select);
        }
        for (TableAlias alias : root.findAll(TableAlias.class)) {
            List<Expression> names = alias.list("columns");
            if (names.isEmpty()) {
                continue;
            }
            // 표에 붙은 열 목록은 this 가 질의가 아니라 이름이라 여기서 걸린다.
            if (!(AstNodes.unwrapSubquery(alias.parent().node("this")) instanceof Select body)
                    || body.projections().stream().anyMatch(AssemblyFunctions::isStar)
                    || body.projections().size() < names.size()) {
                return false;
            }
            List<Expression> projections = new ArrayList<>(body.projections());
            for (int i = 0; i < names.size(); i++) {
                projections.set(i, aliased(valueOf(projections.get(i)), names.get(i)));
            }
            body.set("expressions", projections);
        }
        return true;
    }

    // 엔진은 FROM 에 그 이름의 열이 있으면 열로, 없으면 앞선 별칭으로 읽는다. 어느 쪽인지 여기서는 모르므로 비운다.
    private static void blankReusedAliases(Select select) {
        List<Expression> projections = new ArrayList<>(select.projections());
        Set<String> earlier = new LinkedHashSet<>();
        for (int i = 0; i < projections.size(); i++) {
            Expression projection = projections.get(i);
            Column column = AstNodes.columnOf(projection);
            String name = AstNodes.outputName(projection);
            if (name != null && projection.findAll(Column.class).stream().anyMatch(c -> c.qualifier() == null
                    && c.name() != null && earlier.contains(c.name().toLowerCase(Locale.ROOT)))) {
                projections.set(i, aliased(new Null(), projection.node(projection instanceof Alias ? "alias" : "this")));
            }
            // x AS x 는 어느 쪽으로 읽어도 같은 열이다.
            if (projection instanceof Alias && name != null
                    && (column == null || !name.equalsIgnoreCase(column.name()))) {
                earlier.add(name.toLowerCase(Locale.ROOT));
            }
        }
        select.set("expressions", projections);
    }

    private static boolean isStar(Expression projection) {
        return projection instanceof Star || projection instanceof Column column && column.node("this") instanceof Star;
    }

    private static Expression valueOf(Expression projection) {
        return projection instanceof Alias alias ? alias.node("this") : projection;
    }

    private static Alias aliased(Expression value, Expression name) {
        Alias alias = new Alias();
        alias.set("this", value);
        alias.set("alias", name);
        return alias;
    }

    /** 입력이 짚는 적재들의 열 이름(소문자). */
    private Set<String> storedColumns(String workflowId, Set<String> named) {
        Set<String> mentioned = new LinkedHashSet<>();
        for (String name : named) {
            mentioned.add(name.toLowerCase(Locale.ROOT));
        }
        Set<String> out = new LinkedHashSet<>();
        for (String load : substrate.loadedNames(workflowId)) {
            if (mentioned.contains(load.toLowerCase(Locale.ROOT))) {
                out.addAll(headers(workflowId, q(load)).keySet());
            }
        }
        return out;
    }

    // 문장 본문의 식별자 전부 — 넘치게 맞아야 한다(문자열 리터럴·키워드가 걸리는 쪽이 가린 열을 놓치는 쪽보다 낫다).
    private static Set<String> identifiers(String query) {
        Set<String> out = new LinkedHashSet<>();
        if (query == null) {
            return out;
        }
        Matcher m = IDENTIFIER.matcher(query);
        while (m.find()) {
            out.add(m.group(1) != null ? m.group(1).replace("\"\"", "\"") : m.group(2));
        }
        return out;
    }

    // 괄호 입력(SELECT)은 어느 적재를 읽는지 모른다 — 같은 이름의 열을 든 적재마다의 출처를 다 대조한다. 하나를 고르면
    // 가린 열을 다른 이름으로 실은 적재를 holdout SELECT 로 감싸는 것만으로 거절을 지난다.
    private List<String> physicalColumns(String workflowId, String table, String column) {
        LoadLineageRegistry lineage = substrate.lineage();
        if (lineage == null) {
            return List.of();
        }
        List<LoadLineageRegistry.ColumnOrigin> origins = table != null
                ? lineage.originOf(workflowId, table, column).map(List::of).orElse(List.of())
                : lineage.originsOf(workflowId, column);
        List<String> out = new ArrayList<>();
        for (LoadLineageRegistry.ColumnOrigin origin : origins) {
            if (origin.physicalColumn() != null) {
                out.add(origin.physicalColumn());
            }
        }
        return out;
    }

    private Map<String, String> columnsOf(String workflowId, String input, AssemblyFunctionCall call) {
        try {
            return headers(workflowId, input);
        } catch (RuntimeException e) {
            throw new InputDoesNotRun(inputFailure(workflowId, input, call, e));
        }
    }

    private Map<String, String> headers(String workflowId, String input) {
        Map<String, String> out = new LinkedHashMap<>();
        for (ColumnHeader h : substrate.query(workflowId, "SELECT * FROM " + input + " AS quvi_fit_input LIMIT 0")
                .columns()) {
            out.put(h.name().toLowerCase(Locale.ROOT), h.name());
        }
        return out;
    }

    // 인자 열만 보는 refuseMasked 는 WHERE·JOIN 이 짚은 가린 열을 지나보낸다. 보관한 행은 원본이라 그 열의 형변환 오류는 가려야 할
    // 값을 싣는다 — 조립 문장의 실패와 같이 오류의 종류만 돌려준다.
    private String inputFailure(String workflowId, String input, AssemblyFunctionCall call, RuntimeException e) {
        String error = new FederationQueryExecutor.FederationException(
                FederationQueryExecutor.FederationException.Kind.ASSEMBLY_FAILED, e.getMessage())
                .assemblyErrorWithValues();
        if (error == null || !readsMasked(workflowId, input)) {
            return call.function() + ": its input does not run — " + e.getMessage();
        }
        return call.function() + ": its input does not run (" + error + "). It reads a column masked from users, so the "
                + "engine's message is withheld — it can carry a masked value. Check the expressions that fail on a "
                + "value, such as a CAST";
    }

    private boolean readsMasked(String workflowId, String input) {
        SensitiveMasker.Catalog catalog = userCatalog == null ? null : userCatalog.get();
        if (catalog == null || catalog.isEmpty()) {
            return false;
        }
        if (SensitiveMasker.touchesSensitive(catalog, input, null)) {
            return true;
        }
        Set<String> named = identifiers(input);
        LoadLineageRegistry lineage = substrate.lineage();
        if (lineage != null && SensitiveMasker.touchesSensitive(catalog,
                lineage.toMasking(workflowId, Map.of(), Map.of(), named).reach(), null)) {
            return true;
        }
        // 열 목록(t(v, w))과 COLUMNS(…) 는 가린 열을 이름 없이 읽는다 — 읽는 적재의 열까지 대조한다.
        return storedColumns(workflowId, named).stream()
                .anyMatch(column -> masked(workflowId, null, column, catalog));
    }

    private static String column(AssemblyFunctionCall call, Map<String, String> actual, String name) {
        String resolved = actual.get(name.toLowerCase(Locale.ROOT));
        if (resolved == null) {
            throw invalid(call, "no column '" + name + "' in its input — it has " + String.join(", ", actual.values()));
        }
        return resolved;
    }

    private void store(String workflowId, String name, List<ColumnHeader> header, List<Object[]> rows) {
        try (FederationSliceSink sink = substrate.openSliceSink(workflowId, name)) {
            sink.open(header);
            sink.accept(rows);
        } catch (SQLException e) {
            substrate.dropLoad(workflowId, name);
            throw new IllegalStateException("계산 표 적재 실패 (" + name + "): " + e.getMessage(), e);
        }
    }

    private String freshName(String workflowId, String base) {
        Set<String> taken = new LinkedHashSet<>();
        for (String n : substrate.loadedNames(workflowId)) {
            taken.add(n.toLowerCase(Locale.ROOT));
        }
        int i = 1;
        while (taken.contains(base + "_" + i)) {
            i++;
        }
        return base + "_" + i;
    }

    private static void checkArgs(AssemblyFunctionCall call, Set<String> allowed, List<String> required) {
        for (String name : call.args().keySet()) {
            if (!allowed.contains(name)) {
                throw invalid(call, "no argument '" + name + "' — it takes " + String.join(", ", required));
            }
        }
        List<String> missing = new ArrayList<>();
        for (String name : required) {
            if (!call.args().containsKey(name)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            throw invalid(call, "missing " + String.join(", ", missing));
        }
    }

    private static String text(AssemblyFunctionCall call, String name) {
        Object v = call.args().get(name);
        if (!(v instanceof String s) || s.isBlank()) {
            throw invalid(call, "'" + name + "' takes one column name, not a list");
        }
        return s.strip();
    }

    private static List<String> names(AssemblyFunctionCall call, String name) {
        Object v = call.args().get(name);
        List<String> out = new ArrayList<>();
        if (v instanceof String s && !s.isBlank()) {
            out.add(s.strip());
        } else if (v instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    out.add(String.valueOf(item).strip());
                }
            }
        }
        if (out.isEmpty()) {
            throw invalid(call, "'" + name + "' needs at least one column — ['a', 'b']");
        }
        return out;
    }

    static String q(String ident) {
        return '"' + ident.replace("\"", "\"\"") + '"';
    }

    private static AssemblyFunctionRefusal invalid(AssemblyFunctionCall call, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.INVALID_CALL, call.function() + ": " + message);
    }

    // 바깥 WITH 를 못 실은 입력은 "그런 표가 없다" 로만 실패해, agent 는 이름을 고치며 같은 문장을 되풀이한다 — 진짜 이유를 붙인다.
    private static AssemblyFunctionRefusal notCarried(InputDoesNotRun e, AssemblyFunctionCall call, String stopped) {
        if (call.query() == null || stopped == null) {
            return e;
        }
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.INVALID_CALL, e.getMessage()
                + ". The names this statement's WITH defines were not passed into the input, because the statement "
                + "could not be read" + where(stopped)
                + ". Write that part another way, or store the input's rows with load=true first and pass its "
                + "loadedTable");
    }

    /**
     * 함수를 펼친 문장이 조립으로 판정되지 않았을 때 agent 에게 돌려줄 이유. 판정이 문장을 읽지 못해서였으면 그렇다고 말한다 — 안 그러면
     * 보관 이름만 읽는 문장에 "보관 이름만 읽으라" 가 돌아가, agent 는 맞는 이름을 바꿔 가며 같은 거절을 되풀이한다.
     */
    public static String notAssembledReason(String expanded) {
        String stopped = OuterDefinitions.stoppedIn(expanded);
        if (stopped != null) {
            return "This statement could not be read" + where(stopped) + ", so it was not run over the stored results. "
                    + "Write that part another way";
        }
        return "A fit function (LOGISTIC_FIT, LINEAR_FIT, COX_FIT, KMEANS_FIT) runs only in a SELECT that reads stored "
                + "results — read its result in FROM and join only loadedTable names";
    }

    private static String where(String stopped) {
        return stopped.isEmpty() ? "" : " (reading stops in: " + stopped + ")";
    }

    /** 입력 SELECT 자체가 돌지 않았다 — 바깥 WITH 를 못 실어서인지는 부르는 쪽이 문장을 보고 가린다. */
    private static final class InputDoesNotRun extends AssemblyFunctionRefusal {
        InputDoesNotRun(String message) {
            super(INVALID_CALL, message);
        }
    }

    /**
     * 적합 함수가 힙에 모으는 입력 행의 상한. 적재 표는 DuckDB 가 디스크로 넘치게 둘 만큼 커질 수 있지만 적합은 행을 힙으로 꺼내 배열로
     * 복사하므로, 수백만 행이면 JVM 을 다른 사용자의 요청까지 함께 죽일 수 있다. 넘으면 담지 않고 거절해, 입력 SELECT 에서 표본을 뽑거나
     * 집계하게 한다.
     */
    static final int MAX_FIT_ROWS = 1_000_000;

    private static String tooManyRows(long seen) {
        return seen + " input rows are more than the " + MAX_FIT_ROWS + " the fit can hold in memory — sample or "
                + "aggregate in the input SELECT";
    }

    private static AssemblyFunctionRefusal declined(AssemblyFunctionCall call, String reason, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED,
                call.function() + " declined (" + reason + "): " + message);
    }
}
