package com.daquv.quvi.service.eval.casefile;

import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.service.agent.NodeOverrideChoices;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Eval Case 파일 포맷의 단일 정의 — export(쓰기)와 import(읽기)가 같은 열 이름 집합을 공유한다. 한쪽만 늘어나
 * 내려받은 파일을 다시 못 올리는 비대칭을 구조적으로 막는다.
 *
 * <p><b>읽기 모드 판정은 세 갈래다</b> — {@link #detectColumns} 가 정본이다. 0행이 {@code question}/{@code goldSql}
 * 로 시작하지 않으면 <i>위치 모드</i>(col0=질문, col1=goldSql, col2~ 를 2열씩 후속 턴)이고, 시작하면서 이름 붙은
 * 나머지 열이 있고 전부 아는 이름이면 <i>헤더 모드</i>, 없거나 전부 모르는 이름이면 다시 위치 모드, <b>섞이면 오타로
 * 보고 거부한다</b>.
 *
 * <p><b>값 우선순위</b>는 셀 값 &gt; 업로드 폼 값 &gt; NULL 이다. 어느 단계도 NULL 을 기본값으로 승격하지 않는다 —
 * NULL 은 "미입력" 이 아니라 <b>"전역 설정을 따름"</b> 이라는 값이고, 승격하면 반입한 케이스 전부가 전역 설정에서
 * 영구히 떨어져 나간다. 폼에 칸이 없는 성능 임계값({@code max*})·{@code toolLimits} 는 항상 셀 값 또는 NULL 이다.
 */
public final class EvalCaseSheetFormat {

    private EvalCaseSheetFormat() {}

    /** 업로드 폼의 결과비교 일괄 값 — 해당 셀이 비었을 때만 적용된다. null 은 "전역 따름". */
    public record FormOptions(Boolean ignoreRowOrder, Boolean ignoreColumnOrder, Boolean allowExtraColumn,
                              Double tolerance) {
        public static final FormOptions NONE = new FormOptions(null, null, null, null);
    }

    public static final String QUESTION = "question";
    public static final String GOLD_SQL = "goldSql";
    public static final String IGNORE_ROW_ORDER = "ignoreRowOrder";
    public static final String IGNORE_COLUMN_ORDER = "ignoreColumnOrder";
    public static final String ALLOW_EXTRA_COLUMN = "allowExtraColumn";
    public static final String ALLOW_WIDER_RANGE = "allowWiderRange";
    public static final String CODE_LABEL_EQUIVALENT = "codeLabelEquivalent";
    public static final String TOLERANCE = "tolerance";
    public static final String CONDITION_COLS = "conditionCols";
    public static final String DESCRIPTION = "description";
    /** Eval Profile 이름 — 값은 sheet 로 나가지 않는다. 빈 칸은 가리키지 않음이다. */
    public static final String EVAL_PROFILE = "evalProfile";
    /** Pass 단계 — 네 단계 이름 중 하나. 빈 칸은 Pass 단계 없음이다. */
    public static final String PASS_LEVEL = "passLevel";
    /** Eval 의 쪽 — {@code train}·{@code heldOut}. 빈 칸은 자동이다. */
    public static final String EVAL_SPLIT = "evalSplit";
    public static final String MAX_NL2SQL_TIME_MS = "maxNl2sqlTimeMs";
    public static final String MAX_SQL_EXEC_TIME_MS = "maxSqlExecTimeMs";
    public static final String MAX_TOTAL_TOOL_CALLS = "maxTotalToolCalls";
    public static final String TOOL_LIMITS = "toolLimits";

    // 번호가 붙는 열의 prefix — 쓰기(이름 생성)와 읽기(인식) 양쪽이 이 상수만 본다.
    private static final String OUTCOME_TYPE_PREFIX = "outcomeType";
    private static final String ALT_GOLD_SQL_PREFIX = "altGoldSql";
    private static final String ALT_GOLD_REASON_PREFIX = "altGoldReason";

    /** 후속 턴 n(2 이상)의 열 이름. turn-0 는 접미사 없는 {@link #QUESTION}/{@link #GOLD_SQL}. */
    public static String turnQuestion(int n) { return QUESTION + n; }
    public static String turnGoldSql(int n) { return GOLD_SQL + n; }
    public static String turnOutcomeType(int n) { return OUTCOME_TYPE_PREFIX + n; }
    /** 대체 gold SQL n(1 이상)의 열 이름. */
    public static String altGoldSql(int n) { return ALT_GOLD_SQL_PREFIX + n; }
    /** 대체 gold n 의 이유 열 이름. 읽기는 빈 이유도 받는다 — 이유 의무는 등록 경로가 새 대체 Gold 에만 걸어, 이미 저장된 것과 같은 SQL 이면 이유 없이 올라온다. */
    public static String altGoldReason(int n) { return ALT_GOLD_REASON_PREFIX + n; }

    /** 기대로 선언 가능한 종류 — {@link OutcomeType#ERROR} 는 actual 전용이라 제외. */
    private static final List<OutcomeType> DECLARABLE_OUTCOMES =
            List.of(OutcomeType.PRODUCES_SQL, OutcomeType.ASKS_CLARIFICATION);

    /** 브라우저가 정확히 다루는 가장 큰 정수 — 넘는 시간 한도는 편집 화면이 다른 수로 읽어 되저장한다. */
    private static final long MAX_TIME_MS = 9007199254740991L;

    // ── 헤더 인식 ──

    /** 비교용 정규화 — 대소문자·공백·언더스코어 무시. {@code Gold_SQL} == {@code goldsql}. */
    private static String norm(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
    }

    /**
     * 0행 → (정규화 이름 → 열 인덱스) 맵, 또는 null(=위치 모드).
     *
     * <ol>
     *   <li>앞 두 열이 question/goldSql 이 아니다 → <b>위치 모드</b>. 헤더 없이 데이터로 시작하는 파일.</li>
     *   <li>이름 붙은 나머지 열이 있고 <b>전부</b> 아는 이름 → <b>헤더 모드</b>.</li>
     *   <li>이름 붙은 나머지 열이 <b>없거나 전부</b> 모르는 이름 → <b>위치 모드</b>. 헤더는 있지만 이름이 장식이던
     *       기존 파일({@code question,goldSql,q1,g1} 처럼, 또는 옛 2열 반출 {@code question,goldSql} 뒤에 이름 없이
     *       후속 턴 쌍을 이어 쓴 파일)이 후속 턴을 잃지 않게 하는 분기다.</li>
     * </ol>
     *
     * 아는 이름과 모르는 이름이 섞이면 오타로 본다 — 조용히 한쪽 모드로 떨어져 열 하나가 통째로 무시되는(또는 후속
     * 턴으로 오해되는) 게 제일 나쁜 결과이기 때문.
     *
     * @throws IllegalArgumentException 아는 열과 모르는 열이 섞인 헤더
     */
    public static Map<String, Integer> detectColumns(List<String> headerRow) {
        if (headerRow == null || headerRow.size() < 2) return null;
        if (!norm(QUESTION).equals(norm(headerRow.get(0))) || !norm(GOLD_SQL).equals(norm(headerRow.get(1)))) {
            return null;
        }
        Map<String, Integer> cols = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        int knownExtras = 0;
        Set<String> allKeys = new HashSet<>();
        for (String h : headerRow) {
            String k = formerColumn(norm(h == null ? "" : h.trim()));
            if (!k.isEmpty()) allKeys.add(k);
        }
        for (int c = 0; c < headerRow.size(); c++) {
            String raw = headerRow.get(c) == null ? "" : headerRow.get(c).trim();
            String key = formerColumn(norm(raw));
            if (key.isEmpty()) continue;
            if (isKnownColumn(key, allKeys)) {
                if (c >= 2) knownExtras++;
            } else {
                unknown.add(raw);
            }
            cols.putIfAbsent(key, c);
        }
        // 이름 붙은 열이 question/goldSql 뿐이면 헤더 모드가 읽을 열이 없다 — 이름 없는 col2~ 의 후속 턴 쌍을 조용히
        // 버리게 되니 위치 모드로 읽는다. 이어 쓴 열이 없는 파일은 두 모드의 결과가 같다.
        if (knownExtras == 0) return null;
        if (unknown.isEmpty()) return cols;
        throw new IllegalArgumentException("알 수 없는 열 이름: " + String.join(", ", unknown));
    }

    private static final List<String> FIXED_COLUMNS = List.of(
            QUESTION, GOLD_SQL, IGNORE_ROW_ORDER, IGNORE_COLUMN_ORDER, ALLOW_EXTRA_COLUMN, ALLOW_WIDER_RANGE,
            CODE_LABEL_EQUIVALENT, TOLERANCE, CONDITION_COLS, DESCRIPTION, EVAL_PROFILE, PASS_LEVEL, EVAL_SPLIT, MAX_NL2SQL_TIME_MS,
            MAX_SQL_EXEC_TIME_MS, MAX_TOTAL_TOOL_CALLS, TOOL_LIMITS);

    /**
     * 정규화된 열 이름이 이 포맷이 아는 이름인가 — 고정 열 또는 헤더 모드가 실제로 읽는 (prefix + 번호) 열. 읽지 않는 이름을
     * 안다고 하면 {@code question,goldSql,question1,goldSql1} 같은 파일이 헤더 모드로 가 후속 턴을 에러 없이 잃는다.
     * 후속 턴은 2 번부터이고 그 턴의 goldSql·기대 종류는 같은 번호의 질문 열과 함께일 때만 읽힌다. 대체 gold 의 이유는 같은
     * 번호의 SQL 열과 함께일 때만 읽힌다.
     *
     * @param allKeys 같은 파일(헤더·필드)의 정규화된 이름 전부 — 짝을 보는 데 쓴다
     */
    private static boolean isKnownColumn(String key, Set<String> allKeys) {
        for (String fixed : FIXED_COLUMNS) {
            if (norm(fixed).equals(key)) return true;
        }
        for (String prefix : List.of(QUESTION, GOLD_SQL, OUTCOME_TYPE_PREFIX, ALT_GOLD_SQL_PREFIX, ALT_GOLD_REASON_PREFIX)) {
            String p = norm(prefix);
            if (!key.startsWith(p) || key.length() == p.length()) continue;
            String digits = key.substring(p.length());
            if (digits.length() > 6 || !digits.chars().allMatch(Character::isDigit)) continue;
            int n = Integer.parseInt(digits);
            if (prefix.equals(QUESTION)) return n >= 2;
            if (prefix.equals(GOLD_SQL) || prefix.equals(OUTCOME_TYPE_PREFIX)) {
                return n >= 2 && allKeys.contains(norm(QUESTION) + digits);
            }
            if (prefix.equals(ALT_GOLD_SQL_PREFIX)) return n >= 1;
            return n >= 1 && allKeys.contains(norm(ALT_GOLD_SQL_PREFIX) + digits);
        }
        return false;
    }

    /** 행 오류에 실을 질문 — 검증 실패 행도 어떤 케이스였는지 알려주기 위한 best-effort. */
    public static String readQuestion(Map<String, Integer> cols, List<String> cells) {
        return cell(cols, cells, QUESTION);
    }

    private static String cell(Map<String, Integer> cols, List<String> cells, String name) {
        Integer idx = cols.get(norm(name));
        if (idx == null || idx >= cells.size()) return "";
        String v = cells.get(idx);
        return v == null ? "" : v.trim();
    }

    // ── 읽기 (import) ──

    /**
     * 헤더 모드 한 행 → 케이스. 폼 일괄 값은 해당 셀이 비었을 때만 적용된다. 행 전체가 비면 null(스킵).
     *
     * @throws IllegalArgumentException 검증 실패 — 호출자가 행 오류로 수집한다
     */
    public static EvalCaseRequest readRow(Map<String, Integer> cols, List<String> cells, FormOptions form) {
        String question = cell(cols, cells, QUESTION);
        String goldSql = cell(cols, cells, GOLD_SQL);
        if (question.isBlank() && goldSql.isBlank()) return null;
        if (question.isBlank() || goldSql.isBlank()) {
            throw new IllegalArgumentException("question 또는 goldSql이 비어있습니다.");
        }

        EvalCaseRequest tc = new EvalCaseRequest();
        tc.setInputQuestion(question);
        tc.setGoldSql(goldSql);

        Boolean ignoreRowOrder = parseBool(cell(cols, cells, IGNORE_ROW_ORDER), IGNORE_ROW_ORDER);
        Boolean ignoreColumnOrder = parseBool(cell(cols, cells, IGNORE_COLUMN_ORDER), IGNORE_COLUMN_ORDER);
        Boolean allowExtraColumn = parseBool(cell(cols, cells, ALLOW_EXTRA_COLUMN), ALLOW_EXTRA_COLUMN);
        Double tolerance = parseDouble(cell(cols, cells, TOLERANCE), TOLERANCE);
        tc.setIgnoreRowOrder(ignoreRowOrder != null ? ignoreRowOrder : form.ignoreRowOrder());
        tc.setIgnoreColumnOrder(ignoreColumnOrder != null ? ignoreColumnOrder : form.ignoreColumnOrder());
        tc.setAllowExtraColumn(allowExtraColumn != null ? allowExtraColumn : form.allowExtraColumn());
        tc.setTolerance(tolerance != null ? tolerance : form.tolerance());
        // 업로드 폼에 이 칸이 없다 — 빈 칸은 NULL(전역 따름, 전역도 비면 Range)로 간다.
        tc.setAllowWiderRange(parseBool(cell(cols, cells, ALLOW_WIDER_RANGE), ALLOW_WIDER_RANGE));
        tc.setCodeLabelEquivalent(parseBool(cell(cols, cells, CODE_LABEL_EQUIVALENT), CODE_LABEL_EQUIVALENT));

        tc.setConditionCols(parseConditionCols(cell(cols, cells, CONDITION_COLS)));
        String description = cell(cols, cells, DESCRIPTION);
        if (!description.isBlank()) tc.setDescription(description);
        String evalProfile = cell(cols, cells, EVAL_PROFILE);
        if (!evalProfile.isBlank()) tc.setEvalProfile(evalProfile);
        tc.setPassLevel(parsePassLevel(cell(cols, cells, PASS_LEVEL)));
        tc.setEvalSplit(parseEvalSplit(cell(cols, cells, EVAL_SPLIT)));

        // max*/toolLimits 는 빈 칸 = NULL = 글로벌 fallback (의도된 동작) — 폼 폴백 없음.
        tc.setMaxNl2sqlTimeMs(parseLong(cell(cols, cells, MAX_NL2SQL_TIME_MS), MAX_NL2SQL_TIME_MS,
                "최대 NL2SQL 시간은", MAX_TIME_MS));
        tc.setMaxSqlExecTimeMs(parseLong(cell(cols, cells, MAX_SQL_EXEC_TIME_MS), MAX_SQL_EXEC_TIME_MS,
                "최대 SQL 실행 시간은", MAX_TIME_MS));
        Long maxCalls = parseLong(cell(cols, cells, MAX_TOTAL_TOOL_CALLS), MAX_TOTAL_TOOL_CALLS,
                "최대 Tool 호출 수는", Integer.MAX_VALUE);
        tc.setMaxTotalToolCalls(maxCalls == null ? null : maxCalls.intValue());
        tc.setToolLimits(parseToolLimits(cell(cols, cells, TOOL_LIMITS)));

        List<AltGoldSql> alts = new ArrayList<>();
        for (int n : suffixes(cols, ALT_GOLD_SQL_PREFIX)) {
            String alt = cell(cols, cells, altGoldSql(n));
            String reason = cell(cols, cells, altGoldReason(n));
            if (!alt.isBlank()) alts.add(new AltGoldSql(alt, reason.isBlank() ? null : reason));
        }
        if (!alts.isEmpty()) tc.setAltGoldSqls(alts);

        List<FollowUpTurn> turns = new ArrayList<>();
        for (int n : suffixes(cols, QUESTION)) {
            if (n < 2) continue;
            String q = cell(cols, cells, turnQuestion(n));
            String g = cell(cols, cells, turnGoldSql(n));
            String outcome = cell(cols, cells, turnOutcomeType(n));
            if (q.isBlank() && g.isBlank() && outcome.isBlank()) continue;
            turns.add(buildFollowUpTurn(n, q, g, outcome));
        }
        if (!turns.isEmpty()) tc.setFollowUpTurns(turns);

        return tc;
    }

    /**
     * 위치 모드 한 행 → 케이스. cells[0]=질문(turn0), cells[1]=goldSql(turn0), 이후는 후속 턴을 (질문,goldSql)
     * 2열씩 짝으로 담는다. 짝의 양쪽이 비면 무시하고 한쪽만 채워졌으면 오류다. 기대 종류·케이스별 옵션은 이 모드가
     * 못 나른다 — 폼 값만 얹힌다.
     *
     * @return 두 칸이 모두 비면 null(스킵)
     * @throws IllegalArgumentException 검증 실패
     */
    public static EvalCaseRequest readPositionalRow(List<String> cells, FormOptions form) {
        String question = cells.size() > 0 ? cells.get(0) : "";
        String goldSql = cells.size() > 1 ? cells.get(1) : "";
        if (question.isBlank() && goldSql.isBlank()) return null;
        if (question.isBlank() || goldSql.isBlank()) {
            throw new IllegalArgumentException("question 또는 goldSql이 비어있습니다.");
        }

        List<FollowUpTurn> followUps = new ArrayList<>();
        for (int c = 2; c < cells.size(); c += 2) {
            String fq = cells.get(c);
            String fg = (c + 1 < cells.size()) ? cells.get(c + 1) : "";
            if (fq.isBlank() && fg.isBlank()) continue;
            if (fq.isBlank() || fg.isBlank()) {
                throw new IllegalArgumentException("후속 턴의 질문 또는 goldSql이 비어있습니다.");
            }
            followUps.add(new FollowUpTurn(fq, fg));
        }

        EvalCaseRequest tc = new EvalCaseRequest();
        tc.setInputQuestion(question);
        tc.setGoldSql(goldSql);
        tc.setIgnoreRowOrder(form.ignoreRowOrder());
        tc.setIgnoreColumnOrder(form.ignoreColumnOrder());
        tc.setAllowExtraColumn(form.allowExtraColumn());
        tc.setTolerance(form.tolerance());
        if (!followUps.isEmpty()) tc.setFollowUpTurns(followUps);
        return tc;
    }

    /**
     * JSON 케이스 한 건 → 케이스. 필드 이름은 시트 열 이름과 같은 집합이고(그래서 반출을 포맷만 바꿔 되올릴 수
     * 있다), 반출이 쓰는 {@code inputQuestion}·{@code sql} 도 같은 뜻으로 받는다.
     *
     * <p>계약: 값은 셀과 같은 문자열 표기다({@code "true"}, {@code "0.05"}, {@code "1,3"}). 알 수 없는 이름은 시트와
     * 마찬가지로 오타로 보고 거부한다 — 조용히 무시하면 옵션 하나가 통째로 빠진 채 저장된 케이스를 사람은 넣었다고
     * 믿는다. 행 전체가 비면 null(스킵).
     *
     * @throws IllegalArgumentException 알 수 없는 필드 이름 또는 {@link #readRow} 의 검증 실패
     */
    public static EvalCaseRequest readJsonCase(Map<String, String> fields, FormOptions form) {
        // question/goldSql 자리를 먼저 잡는다 — JSON 은 필드 순서가 자유로워 위치를 값이 정할 수 없다.
        Map<String, Integer> cols = new LinkedHashMap<>();
        List<String> cells = new ArrayList<>();
        cols.put(norm(QUESTION), 0);
        cols.put(norm(GOLD_SQL), 1);
        cells.add("");
        cells.add("");

        Set<String> allKeys = new HashSet<>();
        for (String name : fields.keySet()) allKeys.add(canonicalName(norm(name)));
        List<String> unknown = new ArrayList<>();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            String key = canonicalName(norm(field.getKey()));
            String value = field.getValue() == null ? "" : field.getValue();
            Integer fixed = cols.get(key);
            if (fixed != null && fixed < 2) {
                cells.set(fixed, value);
                continue;
            }
            if (!isKnownColumn(key, allKeys)) {
                unknown.add(field.getKey());
                continue;
            }
            if (cols.containsKey(key)) continue;   // 정규화가 같아지는 두 이름(goldSql/gold_sql) — 앞의 것이 이긴다
            cols.put(key, cells.size());
            cells.add(value);
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("알 수 없는 필드 이름: " + String.join(", ", unknown));
        }
        return readRow(cols, cells, form);
    }

    /** 반출 필드명·CSV 헤더명을 시트 열 이름으로 — {@code inputQuestion}→question, {@code sql}→goldSql. */
    private static String canonicalName(String normalizedKey) {
        if (norm("inputQuestion").equals(normalizedKey)) return norm(QUESTION);
        if (norm("sql").equals(normalizedKey)) return norm(GOLD_SQL);
        return formerColumn(normalizedKey);
    }

    /** Agent Test 시절에 반출한 파일의 열 이름 — 고객이 쥔 파일이라 계속 읽는다(반출은 새 이름만 쓴다). */
    private static String formerColumn(String normalizedKey) {
        return norm("testProfile").equals(normalizedKey) ? norm(EVAL_PROFILE) : normalizedKey;
    }

    private static FollowUpTurn buildFollowUpTurn(int n, String question, String goldSql, String outcome) {
        if (question.isBlank()) {
            throw new IllegalArgumentException("후속 턴 " + n + " 의 질문이 비어있습니다.");
        }
        OutcomeType declared = null;
        if (!outcome.isBlank()) {
            declared = OutcomeType.parse(outcome.trim().toUpperCase(Locale.ROOT).replace("-", "_"));
            if (declared == null || !DECLARABLE_OUTCOMES.contains(declared)) {
                throw new IllegalArgumentException("후속 턴 " + n + " 의 outcomeType 값이 올바르지 않습니다: "
                        + outcome + " (PRODUCES_SQL/ASKS_CLARIFICATION)");
            }
        }
        // ASKS_CLARIFICATION 기대 턴은 goldSql 이 없는 게 정상. PRODUCES_SQL 만 goldSql 필수.
        boolean expectsSql = declared == null || declared == OutcomeType.PRODUCES_SQL;
        if (expectsSql && goldSql.isBlank()) {
            throw new IllegalArgumentException("후속 턴 " + n + " 의 goldSql이 비어있습니다.");
        }
        return new FollowUpTurn(question, goldSql.isBlank() ? null : goldSql, declared);
    }

    /** {@code question2}, {@code altGoldSql1} 처럼 prefix + 숫자인 열들의 숫자를 오름차순으로. */
    private static List<Integer> suffixes(Map<String, Integer> cols, String prefix) {
        String p = norm(prefix);
        TreeSet<Integer> nums = new TreeSet<>();
        for (String key : cols.keySet()) {
            if (!key.startsWith(p) || key.length() == p.length()) continue;
            String rest = key.substring(p.length());
            if (rest.chars().allMatch(Character::isDigit)) {
                nums.add(Integer.parseInt(rest));
            }
        }
        return new ArrayList<>(nums);
    }

    // ── 쓰기 (export) ──

    /** 내보낼 열 목록 — 값이 하나라도 있는 열만 낸다(필수 2개는 항상). 열 폭이 데이터에 맞게 좁아진다. */
    public static List<String> buildHeader(List<EvalCaseItem> items) {
        List<String> header = new ArrayList<>(List.of(QUESTION, GOLD_SQL));

        int maxAlts = 0;
        int maxTurns = 0;
        TreeSet<Integer> turnsWithOutcome = new TreeSet<>();
        boolean anyConditionCols = false, anyDescription = false, anyToolLimits = false;
        boolean anyMaxNl2sql = false, anyMaxSqlExec = false, anyMaxTotalCalls = false;
        boolean anyAllowWiderRange = false, anyCodeLabelEquivalent = false, anyEvalProfile = false;
        boolean anyPassLevel = false, anyEvalSplit = false;

        for (EvalCaseItem i : items) {
            if (i.getAltGoldSqls() != null) maxAlts = Math.max(maxAlts, i.getAltGoldSqls().size());
            List<FollowUpTurn> turns = i.getFollowUpTurns();
            if (turns != null) {
                maxTurns = Math.max(maxTurns, turns.size());
                for (int t = 0; t < turns.size(); t++) {
                    if (exportedOutcome(turns.get(t)) != null) turnsWithOutcome.add(t + 2);
                }
            }
            anyConditionCols |= i.getConditionCols() != null && !i.getConditionCols().isEmpty();
            anyDescription |= i.getDescription() != null && !i.getDescription().isBlank();
            anyEvalProfile |= i.getEvalProfile() != null && !i.getEvalProfile().isBlank();
            anyPassLevel |= i.getPassLevel() != null && !i.getPassLevel().isBlank();
            anyEvalSplit |= i.getEvalSplit() != null;
            anyToolLimits |= i.getToolLimits() != null && !i.getToolLimits().isEmpty();
            anyMaxNl2sql |= i.getMaxNl2sqlTimeMs() != null;
            anyAllowWiderRange |= i.getAllowWiderRange() != null;
            anyCodeLabelEquivalent |= i.getCodeLabelEquivalent() != null;
            anyMaxSqlExec |= i.getMaxSqlExecTimeMs() != null;
            anyMaxTotalCalls |= i.getMaxTotalToolCalls() != null;
        }

        for (int n = 1; n <= maxAlts; n++) {
            header.add(altGoldSql(n));
            header.add(altGoldReason(n));
        }
        for (int n = 2; n <= maxTurns + 1; n++) {
            header.add(turnQuestion(n));
            header.add(turnGoldSql(n));
            // outcomeType 열은 선언된 턴에만 — 전부 SQL 기대인 멀티턴은 기존 위치 규약과 같은 폭으로 남는다.
            if (turnsWithOutcome.contains(n)) header.add(turnOutcomeType(n));
        }

        header.add(IGNORE_ROW_ORDER);
        header.add(IGNORE_COLUMN_ORDER);
        header.add(ALLOW_EXTRA_COLUMN);
        // 값이 있을 때만 — 이 열 이전에 받은 시트와 같은 폭을 지킨다.
        if (anyAllowWiderRange) header.add(ALLOW_WIDER_RANGE);
        if (anyCodeLabelEquivalent) header.add(CODE_LABEL_EQUIVALENT);
        header.add(TOLERANCE);
        if (anyConditionCols) header.add(CONDITION_COLS);
        if (anyDescription) header.add(DESCRIPTION);
        if (anyEvalProfile) header.add(EVAL_PROFILE);
        if (anyPassLevel) header.add(PASS_LEVEL);
        if (anyEvalSplit) header.add(EVAL_SPLIT);
        if (anyMaxNl2sql) header.add(MAX_NL2SQL_TIME_MS);
        if (anyMaxSqlExec) header.add(MAX_SQL_EXEC_TIME_MS);
        if (anyMaxTotalCalls) header.add(MAX_TOTAL_TOOL_CALLS);
        if (anyToolLimits) header.add(TOOL_LIMITS);
        return header;
    }

    /** header 순서대로 한 케이스의 셀 값. {@link #readRow} 와 같은 이름 집합을 쓴다. */
    public static List<String> buildRow(List<String> header, EvalCaseItem item) {
        List<String> row = new ArrayList<>(header.size());
        for (String name : header) row.add(value(item, name));
        return row;
    }

    private static String value(EvalCaseItem i, String name) {
        switch (name) {
            case QUESTION: return nullToEmpty(i.getInputQuestion());
            case GOLD_SQL: return nullToEmpty(i.getGoldSql());
            case IGNORE_ROW_ORDER: return str(i.getIgnoreRowOrder());
            case IGNORE_COLUMN_ORDER: return str(i.getIgnoreColumnOrder());
            case ALLOW_EXTRA_COLUMN: return str(i.getAllowExtraColumn());
            case ALLOW_WIDER_RANGE: return str(i.getAllowWiderRange());
            case CODE_LABEL_EQUIVALENT: return str(i.getCodeLabelEquivalent());
            case TOLERANCE: return str(i.getTolerance());
            case CONDITION_COLS: return joinInts(i.getConditionCols());
            case DESCRIPTION: return nullToEmpty(i.getDescription());
            case EVAL_PROFILE: return nullToEmpty(i.getEvalProfile());
            case PASS_LEVEL: return nullToEmpty(i.getPassLevel());
            // 사람이 정한 값만 — 자동 값을 적으면 다시 들일 때 정한 값으로 굳는다.
            case EVAL_SPLIT: return nullToEmpty(i.getEvalSplit());
            case MAX_NL2SQL_TIME_MS: return str(i.getMaxNl2sqlTimeMs());
            case MAX_SQL_EXEC_TIME_MS: return str(i.getMaxSqlExecTimeMs());
            case MAX_TOTAL_TOOL_CALLS: return str(i.getMaxTotalToolCalls());
            case TOOL_LIMITS: return formatToolLimits(i.getToolLimits());
            default: return indexedValue(i, name);
        }
    }

    private static String indexedValue(EvalCaseItem i, String name) {
        String key = norm(name);
        if (key.startsWith(norm(ALT_GOLD_SQL_PREFIX)) || key.startsWith(norm(ALT_GOLD_REASON_PREFIX))) {
            boolean reason = key.startsWith(norm(ALT_GOLD_REASON_PREFIX));
            int n = suffixNum(key, norm(reason ? ALT_GOLD_REASON_PREFIX : ALT_GOLD_SQL_PREFIX));
            List<AltGoldSql> alts = i.getAltGoldSqls();
            if (alts == null || n < 1 || n > alts.size() || alts.get(n - 1) == null) return "";
            return nullToEmpty(reason ? alts.get(n - 1).getReason() : alts.get(n - 1).getSql());
        }
        List<FollowUpTurn> turns = i.getFollowUpTurns();
        for (String prefix : List.of(QUESTION, GOLD_SQL, OUTCOME_TYPE_PREFIX)) {
            String p = norm(prefix);
            if (!key.startsWith(p)) continue;
            int n = suffixNum(key, p);
            if (n < 2 || turns == null || n - 1 > turns.size()) return "";
            FollowUpTurn t = turns.get(n - 2);
            if (QUESTION.equals(prefix)) return nullToEmpty(t.getQuestion());
            if (GOLD_SQL.equals(prefix)) return nullToEmpty(t.getGoldSql());
            OutcomeType outcome = exportedOutcome(t);
            return outcome == null ? "" : outcome.name();
        }
        return "";
    }

    // 화면 저작은 후속 턴마다 PRODUCES_SQL 을 적어 저장한다 — 미선언과 같은 뜻이니 열도 값도 내지 않는다.
    // 그대로 내면 전부 SQL 기대인 멀티턴이 outcomeTypeN 열을 달고 나가 위치 규약 폭을 잃는다.
    private static OutcomeType exportedOutcome(FollowUpTurn t) {
        return t.getOutcomeType() == OutcomeType.PRODUCES_SQL ? null : t.getOutcomeType();
    }

    private static int suffixNum(String key, String prefix) {
        String rest = key.substring(prefix.length());
        return rest.chars().allMatch(Character::isDigit) && !rest.isEmpty() ? Integer.parseInt(rest) : -1;
    }

    // ── 값 변환 ──

    private static String nullToEmpty(String s) { return s == null ? "" : s; }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    private static String joinInts(List<Integer> values) {
        if (values == null || values.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Integer v : values) {
            if (sb.length() > 0) sb.append(',');
            sb.append(v);
        }
        return sb.toString();
    }

    private static String formatToolLimits(List<EvalCaseRequest.ToolLimit> limits) {
        if (limits == null || limits.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (EvalCaseRequest.ToolLimit l : limits) {
            if (l == null || l.getToolName() == null || l.getToolName().isBlank()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(l.getToolName().trim()).append(':').append(str(l.getMaxCount()));
        }
        return sb.toString();
    }

    /** {@code true/false}, {@code Y/N}, {@code 1/0}, {@code O/X}, {@code ON/OFF} 관용 수용. 빈 칸 → null. */
    private static Boolean parseBool(String raw, String column) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if (List.of("true", "y", "yes", "1", "o", "on").contains(v)) return Boolean.TRUE;
        if (List.of("false", "n", "no", "0", "x", "off").contains(v)) return Boolean.FALSE;
        throw new IllegalArgumentException(column + " 값이 올바르지 않습니다: " + raw + " (true/false)");
    }

    private static Double parseDouble(String raw, String column) {
        if (raw == null || raw.isBlank()) return null;
        try {
            Double value = Double.valueOf(raw.trim());
            // NaN·Infinity 도 글자로 읽힌다 — 저장되면 어떤 값과 견줘도 틀리거나 맞는 허용 오차가 된다.
            if (Double.isFinite(value)) return value;
        } catch (NumberFormatException e) {
            // 아래에서 같은 문장으로 거절한다.
        }
        throw new IllegalArgumentException(column + " 값이 숫자가 아닙니다: " + raw);
    }

    private static Long parseLong(String raw, String column, String subject, long max) {
        if (raw == null || raw.isBlank()) return null;
        try {
            // 0 이하는 등록이 거절한다 — 여기서는 int 로 줄일 때 큰 음수가 양수로 뒤집히지 않게만 한다.
            return withinMax(raw, subject, max).max(BigInteger.valueOf(Integer.MIN_VALUE)).longValue();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(column + " 값이 정수가 아닙니다: " + raw);
        }
    }

    /** @throws NumberFormatException 정수가 아니면 */
    private static BigInteger withinMax(String raw, String subject, long max) {
        BigInteger value = new BigInteger(raw.trim());
        if (value.compareTo(BigInteger.valueOf(max)) > 0) {
            throw new IllegalArgumentException(subject + " " + max + " 이하로 입력해주세요.");
        }
        return value;
    }

    /** 빈 칸 → null. 네 단계 이름이 아니면 그 행만 오류다 — 등록에서 거절되면 파일 전체가 올라가지 않는다. */
    private static String parsePassLevel(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String level = raw.strip().toLowerCase(Locale.ROOT);
        if (!NodeOverrideChoices.EFFORT_PRESETS.contains(level)) {
            throw new IllegalArgumentException(PASS_LEVEL + " 값이 올바르지 않습니다: " + raw + " ("
                    + String.join("/", NodeOverrideChoices.EFFORT_PRESETS) + ")");
        }
        return level;
    }

    /** 빈 칸 → null(자동). 두 쪽이 아니면 그 행만 오류다. */
    private static String parseEvalSplit(String raw) {
        if (raw == null || raw.isBlank()) return null;
        EvalSplit split = EvalSplit.parse(raw);
        if (split == null) {
            throw new IllegalArgumentException(EVAL_SPLIT + " 값이 올바르지 않습니다: " + raw + " (train/heldOut)");
        }
        return split.wire();
    }

    /** {@code "1,2,3"} — 수정 모달 입력과 같은 형식. 빈 칸 → null. */
    private static List<Integer> parseConditionCols(String raw) {
        if (raw == null || raw.isBlank()) return null;
        List<Integer> cols = new ArrayList<>();
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            try {
                // 등록이 음수 열 번호를 거르지 않는다 — int 를 벗어난 음수는 다른 수로 줄이지 않고 여기서 거절한다.
                cols.add(withinMax(t, "정답 기준 열의 번호는", Integer.MAX_VALUE).intValueExact());
            } catch (NumberFormatException | ArithmeticException e) {
                throw new IllegalArgumentException(CONDITION_COLS + " 값이 정수 목록이 아닙니다: " + raw);
            }
        }
        return cols.isEmpty() ? null : cols;
    }

    /** {@code "tool_a:3, tool_b:5"}. 빈 칸 → null. */
    private static List<EvalCaseRequest.ToolLimit> parseToolLimits(String raw) {
        if (raw == null || raw.isBlank()) return null;
        List<EvalCaseRequest.ToolLimit> limits = new ArrayList<>();
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            int sep = t.lastIndexOf(':');
            if (sep <= 0 || sep == t.length() - 1) {
                throw new IllegalArgumentException(TOOL_LIMITS + " 형식이 올바르지 않습니다: " + t + " (도구명:횟수)");
            }
            String toolName = t.substring(0, sep).trim();
            Integer maxCount;
            try {
                maxCount = withinMax(t.substring(sep + 1), "Tool 호출 한도의 최대 횟수는", Integer.MAX_VALUE).intValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                throw new IllegalArgumentException(TOOL_LIMITS + " 횟수가 정수가 아닙니다: " + t);
            }
            limits.add(new EvalCaseRequest.ToolLimit(toolName, maxCount));
        }
        return limits.isEmpty() ? null : limits;
    }
}
