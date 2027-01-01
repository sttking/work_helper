package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.service.eval.spill.Spools;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.stream.Collectors;

/**
 * gold·pred 결과의 컬럼 vector 비교. 행이 채점 범위({@link SpillScope})에 있으면 vector·정렬도 그 범위에 두어 힙
 * 예산을 넘으면 디스크로 간다 — 판정과 사유는 행이 어디 있든 같다.
 */
@Slf4j
public class SqlResultEvaluator {

    /** 컬럼 매칭 실패 시 컬럼당 보여줄 다른 값 쌍 최대 개수. */
    private static final int SAMPLE_LIMIT = 5;

    // 행 순서 무시 비교의 정렬 순서. singleValueMatch 가 다르다고 보는 두 값이 정렬에서 동률이면 안 된다 —
    // 동률은 입력 순서대로 남아 같은 값 모음이 행 순서에 따라 PASS/FAIL 로 갈린다(NULL 을 "" 로 보고
    // 정렬해 NULL 과 '' 이 섞인 컬럼이 그랬다). 숫자는 수 크기로 정렬해야 tolerance 안의 값이 같은 자리에 온다.
    // 동률이 곧 같은 값(Double.equals·String.equals)이라 값 모음의 차이도 이 순서로 줄 세워 센다.
    private static final Comparator<Object> VALUE_ORDER = Comparator.nullsFirst(
            Comparator.<Object>comparingInt(v -> isNumber(v) ? 0 : 1)
                    .thenComparing((a, b) -> isNumber(a) && isNumber(b)
                            ? compareNumbers((Number) a, (Number) b)
                            : a.toString().compareTo(b.toString())));

    // 아래 줄 세우기는 전부 (키, 원래 자리) 다 — 같은 키 안에서 원래 순서를 지켜야 힙에서 하던 짝짓기와 같은 짝이 난다.
    private static final Comparator<Object[]> BY_VALUE_THEN_SEQ = (a, b) -> {
        int c = VALUE_ORDER.compare(a[0], b[0]);
        return c != 0 ? c : Long.compare((Long) a[1], (Long) b[1]);
    };
    private static final Comparator<Object[]> BY_SEQ = Comparator.comparingLong(a -> (Long) a[0]);
    private static final Comparator<Object[]> BY_TEXT_THEN_SEQ = (a, b) -> {
        int c = ((String) a[0]).compareTo((String) b[0]);
        return c != 0 ? c : Long.compare((Long) a[1], (Long) b[1]);
    };
    private static final Comparator<Object> BY_LONG = Comparator.comparingLong(v -> (Long) v);
    private static final Comparator<Object> BY_NUMBER = (a, b) -> compareNumbers((Number) a, (Number) b);

    /**
     * Gold 결과와 Pred 결과를 컬럼 벡터 매칭 방식으로 비교.
     *
     * <p>SQL 결과 캐리어({@link SqlResult})를 <b>positional</b> 로 비교한다 — 컬럼 벡터는
     * 헤더 순서의 인덱스로 뽑는다(첫 행 keySet 재구성 금지). 값 기반 비교이므로(선언 타입 미참조)
     * 헤더 타입 re-type 여부와 무관하다. set/bag/ordered 의미론은 그대로 보존.
     */
    public SqlEvalResult evaluate(
            SqlResult goldResult,
            SqlResult predResult,
            EvalOptions options) {
        return evaluate(goldResult, predResult, options, false);
    }

    /**
     * @param keyedRows 정규화가 만들어 낸 차원 축이 있어 행 대응이 답의 일부인가. 참이면 컬럼이 전부
     *                  맞은 뒤에 행 묶음까지 대조한다 — {@code ignoreRowOrder} 는 "행 순서는 답이
     *                  아니다" 라는 뜻이지 "어느 행의 값인지는 답이 아니다" 라는 뜻이 아니다
     */
    public SqlEvalResult evaluate(
            SqlResult goldResult,
            SqlResult predResult,
            EvalOptions options,
            boolean keyedRows) {
        List<Object[]> goldRows = goldResult == null ? Collections.emptyList() : goldResult.rows();
        List<Object[]> predRows = predResult == null ? Collections.emptyList() : predResult.rows();
        Vectors vectors = new Vectors(goldRows, goldResult == null ? 0 : goldResult.columnCount(),
                predRows, predResult == null ? 0 : predResult.columnCount());
        try {
            return evaluate(goldResult, predResult, options, keyedRows, vectors);
        } finally {
            vectors.discard();
        }
    }

    // 화면의 행 수 줄(Gold 행 · 예측 SQL 행)과 같은 말로 쓴다 — 사유는 Eval Case 결과 칸과 Eval Run 상세에 그대로 나간다.
    static String rowCountMismatch(int goldRows, int predRows) {
        return String.format("행 수 불일치 · Gold %d행 / 예측 %d행", goldRows, predRows);
    }

    private SqlEvalResult evaluate(
            SqlResult goldResult,
            SqlResult predResult,
            EvalOptions options,
            boolean keyedRows,
            Vectors vectors) {

        List<Object[]> goldRows = goldResult == null ? Collections.emptyList() : goldResult.rows();
        List<Object[]> predRows = predResult == null ? Collections.emptyList() : predResult.rows();

        // 0. 빈 gold 는 행 수 비교보다 먼저 실패다 — 행 수 불일치로 내면 호출자가 범위 자르기·roll-up 으로 넘겨
        // Undecidable 이 날 수 있다.
        if (goldRows.isEmpty()) {
            String reason = predRows.isEmpty()
                    ? "양쪽 결과가 모두 비어있습니다"
                    : String.format("Gold 결과가 비어있습니다 · 예측 %d행", predRows.size());
            return SqlEvalResult.fail(SqlEvalResult.Category.BOTH_EMPTY, reason, 0, predRows.size());
        }

        // 1. 행 수 비교 — gold≷pred 방향에 따라 진단 힌트를 달리한다.
        if (goldRows.size() != predRows.size()) {
            String hint = goldRows.size() > predRows.size()
                    ? "WHERE 과포함 또는 JOIN 종류 또는 GROUP BY 누락 확인"
                    : "WHERE 미포함 또는 JOIN 종류 또는 GROUP BY 과포함 확인";
            return SqlEvalResult.fail(
                    SqlEvalResult.Category.ROW_COUNT,
                    rowCountMismatch(goldRows.size(), predRows.size()) + " — " + hint,
                    goldRows.size(), predRows.size());
        }

        // 2. 컬럼명 — 캐리어 헤더 순서.
        List<String> goldColNames = goldResult.columnNames();
        List<String> predColNames = predResult.columnNames();

        List<Integer> conditionCols = options.getConditionCols();
        boolean ignoreRowOrder = options.isIgnoreRowOrder();
        boolean ignoreColumnOrder = options.isIgnoreColumnOrder();
        boolean allowExtraColumn = options.isAllowExtraColumn();
        double[] tolerances = toleranceByGoldColumn(options, goldColNames);

        // conditionCols 필터링 (null이거나 빈 리스트면 전체)
        List<Integer> targetColIndices;
        if (conditionCols == null || conditionCols.isEmpty()) {
            targetColIndices = new ArrayList<>();
            for (int i = 0; i < goldColNames.size(); i++) {
                targetColIndices.add(i);
            }
        } else {
            targetColIndices = conditionCols.stream()
                    .filter(i -> i >= 0 && i < goldColNames.size())
                    .collect(Collectors.toList());
            // 선언한 열이 gold 폭 밖이면 대조할 열이 0개라 값을 하나도 보지 않고 Pass 가 난다 — 선언 오류로 끝낸다.
            if (targetColIndices.isEmpty()) {
                return SqlEvalResult.fail(
                        SqlEvalResult.Category.COLUMN_MATCH,
                        String.format("condition_cols 가 gold 열을 하나도 가리키지 않음: condition_cols=%s, gold 열 수=%d"
                                + " - gold 열이 바뀌었는지 확인 필요", conditionCols, goldColNames.size()),
                        goldRows.size(), predRows.size());
            }
        }

        // 3. allowExtraColumn 체크 — 판정은 option 이 정한 대로 실패다. 사유에는 gold 열이 맞았는지를 함께 싣는다:
        // 그것이 option 을 켤지 SQL 을 고칠지를 가르는데, 열 수만 적으면 결과표를 열어야 안다.
        if (!allowExtraColumn && predColNames.size() > targetColIndices.size()) {
            SqlEvalResult relaxed = evaluate(goldResult, predResult, allowingExtraColumns(options), keyedRows,
                    vectors);
            String values = relaxed.isPass()
                    ? String.format("gold 열은 전부 맞고 pred 가 %d열 더 실음", predColNames.size() - targetColIndices.size())
                    : "gold 열도 맞지 않음 - " + relaxed.getReason();
            return SqlEvalResult.fail(
                    SqlEvalResult.Category.PRED_COLUMN_EXCESS,
                    String.format("pred 컬럼 수 초과: gold target=%d, pred=%d - %s",
                            targetColIndices.size(), predColNames.size(), values),
                    goldRows.size(), predRows.size(), relaxed.getColumnMatches())
                    .quoting(relaxed.getQuotedCells());
        }

        // 4. gold 컬럼 벡터 ↔ pred 컬럼 매칭
        CodeLabelEquivalence codeLabels = CodeLabelEquivalence.of(options, SqlResultEvaluator::normalizeValue);
        ColumnPairs pairs = new ColumnPairs(targetColIndices, predColNames.size(), tolerances, ignoreRowOrder,
                vectors, codeLabels);
        Set<Integer> usedPredCols = new HashSet<>();
        // gold target 컬럼 자리마다 짝지어진 pred 컬럼 인덱스(못 찾았으면 -1). 뒤 컬럼이 앞 컬럼의 짝을 옮길 수 있어
        // 루프가 끝나야 확정된다 — 한 번 찾은 짝이 없어지지는 않는다.
        List<Integer> matchedPredIdx = new ArrayList<>(Collections.nCopies(targetColIndices.size(), -1));
        // columnMatches 와 같은 자리 — 매칭된 컬럼은 null.
        List<Diagnosis> diagnoses = new ArrayList<>();
        List<SqlEvalResult.QuotedCell> quoted = new ArrayList<>();
        boolean allMatched = true;

        for (int k = 0; k < targetColIndices.size(); k++) {
            int goldIdx = targetColIndices.get(k);
            String goldColName = goldColNames.get(goldIdx);
            List<Object> goldVector = vectors.gold(goldIdx);

            if (!ignoreColumnOrder) {
                // 컬럼 순서 고정: gold의 k번째 타겟 → pred의 k번째 컬럼과 직접 비교
                if (k < predColNames.size() && pairs.how(k, k) != NO_MATCH) matchedPredIdx.set(k, k);
            } else {
                pairs.pair(k, matchedPredIdx, new HashSet<>());
            }

            if (matchedPredIdx.get(k) >= 0) {
                usedPredCols.addAll(matchedPredIdx.subList(0, k + 1));
                diagnoses.add(null);
            } else {
                Diagnosis d = diagnose(goldColName, goldVector, k, goldColNames, predColNames,
                        usedPredCols, ignoreRowOrder, ignoreColumnOrder, tolerances[goldIdx], vectors);
                diagnoses.add(d);
                for (SqlEvalResult.ValueMismatch s : d.samples()) {
                    quote(quoted, s.getGold(), goldIdx, s.getPred(), d.partner());
                }
                allMatched = false;
            }
        }

        if (allMatched) {
            // 컬럼이 각각 맞았다는 것과 같은 행에 같이 놓였다는 것은 다른 얘기다. 펴서 만든 축이 있으면
            // 후자까지 물어야 축을 가로질러 값이 뒤바뀐 결과를 통과시키지 않는다.
            List<String> rowMismatches = keyedRows
                    ? collectRowMismatches(goldRows, predRows, targetColIndices, matchedPredIdx,
                            tolerancesOf(targetColIndices, tolerances),
                            vectors.scope, codeLabels, pairs.dictionaries(matchedPredIdx), quoted)
                    : Collections.emptyList();
            if (!rowMismatches.isEmpty() && ignoreColumnOrder) {
                // 값 모음이 같은 컬럼이 둘이면 엇갈려 짝지었을 수 있다 — 행까지 맞는 다른 짝이 있으면 그것이 답이다.
                List<Integer> aligned = pairs.alignedByRows(goldRows, predRows);
                if (aligned != null) {
                    matchedPredIdx = aligned;
                    rowMismatches = Collections.emptyList();
                }
            }
            List<SqlEvalResult.ColumnMatch> columnMatches =
                    columnMatches(goldColNames, predColNames, pairs, matchedPredIdx, diagnoses);
            if (!rowMismatches.isEmpty()) {
                List<String> tupleColumns = new ArrayList<>();
                for (int idx : targetColIndices) tupleColumns.add(goldColNames.get(idx));
                return SqlEvalResult.fail(
                        SqlEvalResult.Category.ROW_MATCH,
                        "컬럼별 값 집합은 같으나 행 대응이 어긋남 - 펴서 만든 차원 축을 가로질러 값이 "
                                + "뒤바뀌었는지 확인 필요 (" + String.join(", ", tupleColumns) + ") "
                                + String.join(" / ", rowMismatches),
                        goldRows.size(), predRows.size(), columnMatches).quoting(quoted);
            }
            return SqlEvalResult.pass(goldRows.size(), predRows.size(), columnMatches);
        } else {
            List<SqlEvalResult.ColumnMatch> columnMatches =
                    columnMatches(goldColNames, predColNames, pairs, matchedPredIdx, diagnoses);
            String reason = buildColumnMismatchReason(columnMatches, diagnoses, predColNames, ignoreColumnOrder);
            return SqlEvalResult.fail(
                    SqlEvalResult.Category.COLUMN_MATCH,
                    reason,
                    goldRows.size(), predRows.size(), columnMatches).quoting(quoted);
        }
    }

    private static List<SqlEvalResult.ColumnMatch> columnMatches(List<String> goldColNames, List<String> predColNames,
                                                                 ColumnPairs pairs, List<Integer> matchedPredIdx,
                                                                 List<Diagnosis> diagnoses) {
        List<Integer> dictionaries = pairs.dictionaries(matchedPredIdx);
        List<SqlEvalResult.ColumnMatch> out = new ArrayList<>();
        for (int k = 0; k < matchedPredIdx.size(); k++) {
            String goldColName = goldColNames.get(pairs.goldCols.get(k));
            int predIdx = matchedPredIdx.get(k);
            if (predIdx < 0) {
                Diagnosis d = diagnoses.get(k);
                out.add(new SqlEvalResult.ColumnMatch(goldColName, null, false, d.samples(), d.detail()));
                continue;
            }
            SqlEvalResult.ColumnMatch match =
                    new SqlEvalResult.ColumnMatch(goldColName, predColNames.get(predIdx), true);
            if (dictionaries.get(k) >= 0) match.setDetail("코드값과 이름을 같은 값으로 보고 일치");
            out.add(match);
        }
        return out;
    }

    /**
     * 매칭 실패한 gold 컬럼을 "누락"과 "데이터 불일치"로 가른다.
     *
     * <p><b>이름을 먼저 본다.</b> pred 에 그 이름의 컬럼이 아예 없고 pred 쪽에 gold 에 없는 이름도 없으면,
     * pred 는 그 컬럼을 <b>안 실은 것</b>이지 값을 틀린 것이 아니다. 컬럼 순서를 고정해 비교하는 기본
     * 설정에서는 그 뒤가 한 칸씩 밀려 매칭이 줄줄이 깨지므로, 밀렸다는 사실도 같이 말한다.
     *
     * <p>함정: 값이 다른데 별칭까지 다른 컬럼은 이름으로 가릴 수 없다. 그때는 양쪽에 서로 없는 이름이
     * 같이 나오므로 그것을 신호로 삼아 "데이터 불일치" 쪽으로 둔다 — 없는 컬럼을 있다고 말하는 것보다
     * 값이 다르다고 말하는 쪽이 덜 틀린다(고칠 자리가 SELECT 목록인지 WHERE 인지를 뒤집지 않는다).
     *
     * <p>계약: 누락·밀림으로 분류된 컬럼의 {@code detail}·샘플을 그 분류에 맞게 고쳐 쓴다 — 진단은 분류보다
     * 먼저 엉뚱한 짝과 비교해 만든 것이라 그대로 두면 reason 과 detail 이 서로 다른 말을 한다.
     */
    private String buildColumnMismatchReason(List<SqlEvalResult.ColumnMatch> columnMatches,
                                             List<Diagnosis> diagnoses,
                                             List<String> predColNames, boolean ignoreColumnOrder) {
        Set<String> predNames = new HashSet<>(predColNames);
        Set<String> goldNames = new HashSet<>();
        for (SqlEvalResult.ColumnMatch cm : columnMatches) goldNames.add(cm.getGoldColumn());
        // pred 가 자기만의 이름을 하나도 안 들고 있으면, 못 찾은 gold 이름은 안 실린 것이다.
        boolean predHasOwnNames = predColNames.stream().anyMatch(n -> !goldNames.contains(n));

        List<String> missing = new ArrayList<>();
        int firstMissingAt = -1;
        for (int i = 0; i < columnMatches.size(); i++) {
            SqlEvalResult.ColumnMatch cm = columnMatches.get(i);
            if (cm.isMatched()) continue;
            if (!predNames.contains(cm.getGoldColumn()) && !predHasOwnNames) {
                if (firstMissingAt < 0) firstMissingAt = i;
                missing.add(cm.getGoldColumn());
            }
        }
        // 자리로 짝짓는 설정에서 가운데가 빠지면 그 뒤는 전부 엉뚱한 짝과 비교된 것이라, 거기서 나온
        // 값 차이는 값에 대한 정보가 아니다. 말하지 않는다 — 그것을 말하면 고칠 자리를 잘못 가리킨다.
        boolean shifted = !ignoreColumnOrder && firstMissingAt >= 0
                && firstMissingAt < columnMatches.size() - 1;

        List<String> dataMismatch = new ArrayList<>();
        boolean valuesDiffer = false;
        for (int i = 0; i < columnMatches.size(); i++) {
            SqlEvalResult.ColumnMatch cm = columnMatches.get(i);
            if (cm.isMatched()) continue;
            Diagnosis d = diagnoses.get(i);
            if (missing.contains(cm.getGoldColumn())) {
                cm.setDetail("pred 가 싣지 않음 (같은 이름의 컬럼이 pred 에 없음)");
                cm.setSampleMismatches(List.of());
                continue;
            }
            if (shifted && i > firstMissingAt) {
                // 값이 같은 컬럼을 다른 자리에서 찾았다면 그건 밀림을 확인해 주는 말이라 남긴다.
                if (d.finding() != Finding.COLUMN_ORDER) {
                    cm.setDetail("앞 컬럼 누락으로 한 칸씩 밀려 비교됨 - 값 차이는 판단하지 않음");
                    cm.setSampleMismatches(List.of());
                }
                continue;
            }
            dataMismatch.add(cm.getGoldColumn() + " - " + d.detail());
            valuesDiffer |= d.finding() == Finding.VALUES;
        }

        List<String> parts = new ArrayList<>();
        if (!missing.isEmpty()) {
            String part = "칼럼 누락: " + String.join(", ", missing) + " - pred 가 싣지 않았다";
            if (shifted) part += ". 이후 컬럼은 한 칸씩 밀려 비교되므로 값 차이는 판단하지 않는다";
            parts.add(part);
        }
        if (!dataMismatch.isEmpty()) {
            // 영속되는 건 reason 문자열뿐이라(columnMatches 는 live-only) 진단도 여기에 실어야 이력에 남는다.
            String part = "칼럼 데이터 불일치: " + String.join("; ", dataMismatch);
            // NULL/''·공백·대소문자·순서 차이는 WHERE 가 고칠 자리가 아니다.
            if (valuesDiffer) part += " - WHERE 조건 또는 GROUP BY 조건 확인 필요";
            parts.add(part);
        }
        return String.join(" / ", parts);
    }

    /**
     * 두 결과를 <b>행 묶음</b>으로 대조하고 어긋난 행 쌍을 최대 {@link #SAMPLE_LIMIT} 건 돌려준다(빈 목록이면
     * 맞는다) — 짝지어진 컬럼들의 값을 한 행씩 튜플로 묶어 다중집합으로 본다.
     * 행 순서는 여전히 무시되고(양쪽을 같은 규칙으로 정렬한다) 행 대응만 살아난다.
     *
     * <p>정렬은 값의 크기로 하는데 비교는 {@code tolerance} 로 한다 — 오차 안쪽 두 값 사이에 다른
     * 값이 끼면 짝이 어긋나 맞는 것을 떨어뜨릴 수 있다. 그 방향의 손해는 검토 건이 하나 느는 것이고,
     * 반대 방향(짝을 찾아 주는 것)의 손해는 거짓 통과다.
     */
    private List<String> collectRowMismatches(List<Object[]> goldRows, List<Object[]> predRows,
                                              List<Integer> goldCols, List<Integer> predCols,
                                              double[] tolerances, SpillScope scope,
                                              CodeLabelEquivalence codeLabels, List<Integer> dictionaries,
                                              List<SqlEvalResult.QuotedCell> quoted) {
        List<Object[]> gold = sortedTuples(goldRows, goldCols, scope, codeLabels, dictionaries);
        List<Object[]> pred = sortedTuples(predRows, predCols, scope, codeLabels, dictionaries);
        List<String> out = new ArrayList<>();
        try (Cursor<Object[]> g = Cursor.of(gold); Cursor<Object[]> p = Cursor.of(pred)) {
            while ((g.hasNext() || p.hasNext()) && out.size() < SAMPLE_LIMIT) {
                List<Object> gt = g.hasNext() ? tupleOf(g.next()) : null;
                List<Object> pt = p.hasNext() ? tupleOf(p.next()) : null;
                if (!tuplesMatch(gt, pt, tolerances)) {
                    out.add("gold[" + tupleDisplay(gt) + "] ≠ pred[" + tupleDisplay(pt) + "]");
                    for (int i = 0; i < goldCols.size(); i++) {
                        quote(quoted, gt == null ? null : gt.get(i), goldCols.get(i),
                                pt == null ? null : pt.get(i), predCols.get(i));
                    }
                }
            }
        } finally {
            Spools.discard(gold);
            Spools.discard(pred);
        }
        return out;
    }

    private static void quote(List<SqlEvalResult.QuotedCell> into, Object gold, int goldCol, Object pred, int predCol) {
        if (gold != null) into.add(new SqlEvalResult.QuotedCell(gold, Set.of(goldCol), Set.of()));
        if (pred != null) into.add(new SqlEvalResult.QuotedCell(pred, Set.of(), Set.of(predCol)));
    }

    /** (원래 자리, 튜플 값…) 을 튜플 순으로 — 같은 튜플은 원래 순서를 지킨다. */
    private List<Object[]> sortedTuples(List<Object[]> rows, List<Integer> colIdxs, SpillScope scope,
                                        CodeLabelEquivalence codeLabels, List<Integer> dictionaries) {
        List<Object[]> keyed = Spools.newRows(scope);
        long seq = 0;
        try (Cursor<Object[]> c = Cursor.of(rows)) {
            while (c.hasNext()) {
                Object[] row = c.next();
                Object[] rec = new Object[colIdxs.size() + 1];
                for (int k = 0; k < colIdxs.size(); k++) {
                    int idx = colIdxs.get(k);
                    Object cell = (row != null && idx >= 0 && idx < row.length) ? row[idx] : null;
                    int dictionary = codeLabels == null ? RAW_MATCH : dictionaries.get(k);
                    rec[k + 1] = dictionary >= 0 ? codeLabels.canonical(dictionary, normalizeValue(cell)) : cell;
                }
                rec[0] = seq++;
                keyed.add(rec);
            }
        }
        List<Object[]> sorted = Spools.sortRows(keyed, this::byTupleThenSeq, scope);
        Spools.discard(keyed);
        return sorted;
    }

    private static List<Object> tupleOf(Object[] rec) {
        return Arrays.asList(rec).subList(1, rec.length);
    }

    private boolean tuplesMatch(List<Object> gold, List<Object> pred, double[] tolerances) {
        if (gold == null || pred == null) return false;
        for (int c = 0; c < gold.size(); c++) {
            if (!singleValueMatch(gold.get(c), pred.get(c), tolerances[c])) return false;
        }
        return true;
    }

    /**
     * gold 열마다의 오차. 값을 정했으면 모든 열이 그 값이고, 비었으면 gold 가 저장된 컬럼 그대로 읽는 열은 0, 나머지는
     * 계산된 열의 기본이다 — 짝지은 pred 가 무엇이든 gold 가 기준이라 gold 열 자리로 정한다.
     */
    private static double[] toleranceByGoldColumn(EvalOptions options, List<String> goldColNames) {
        double[] out = new double[goldColNames.size()];
        Double set = options.getTolerance();
        if (set != null) {
            Arrays.fill(out, set);
            return out;
        }
        Set<String> plain = new HashSet<>(options.getPlainColumns());
        for (int i = 0; i < out.length; i++) {
            String name = goldColNames.get(i);
            out[i] = name != null && plain.contains(name.toLowerCase(Locale.ROOT))
                    ? EvalOptions.PLAIN_TOLERANCE : EvalOptions.COMPUTED_TOLERANCE;
        }
        return out;
    }

    private static double[] tolerancesOf(List<Integer> goldCols, double[] byGoldColumn) {
        double[] out = new double[goldCols.size()];
        for (int k = 0; k < out.length; k++) out[k] = byGoldColumn[goldCols.get(k)];
        return out;
    }

    private static String tupleDisplay(List<Object> tuple) {
        if (tuple == null) return "없음";
        StringJoiner joiner = new StringJoiner(", ");
        for (Object v : tuple) joiner.add(v == null ? "NULL" : v.toString());
        return joiner.toString();
    }

    // 컬럼 vector 와 같은 VALUE_ORDER 로 칸마다 견준다. 글자 표기 키로 세우면 NULL 과 '', 숫자 7 과 글자 "7.0" 이
    // 동률이 되어 같은 행 묶음 모음이 행 순서에 따라 PASS/FAIL 로 갈린다. 표시는 원값으로 하므로 정규화는 여기서만 한다.
    private int byTupleThenSeq(Object[] a, Object[] b) {
        for (int i = 1; i < a.length; i++) {
            int c = VALUE_ORDER.compare(normalizeValue(a[i]), normalizeValue(b[i]));
            if (c != 0) return c;
        }
        return Long.compare((Long) a[0], (Long) b[0]);
    }

    /** 한 번의 비교에서 gold target 컬럼 자리(k)와 pred 컬럼의 1:1 짝. 쌍마다 vector 를 한 번만 견준다. */
    private final class ColumnPairs {
        // 행 묶음 대조 한 번이 양쪽 행 전체의 정렬이다. 서로 바꿔 끼울 컬럼이 많으면 짝의 수가 계승으로 늘어 끊는다 —
        // 끊기면 처음 짝의 판정(Fail)이 남는다.
        private static final int ROW_CHECK_LIMIT = 100;

        private final List<Integer> goldCols;
        private final int predWidth;
        private final double[] tolerances;
        private final boolean ignoreRowOrder;
        private final Vectors vectors;
        private final CodeLabelEquivalence codeLabels;
        private final Integer[][] how;
        private int rowChecks;

        ColumnPairs(List<Integer> goldCols, int predWidth, double[] toleranceByGoldColumn, boolean ignoreRowOrder,
                    Vectors vectors, CodeLabelEquivalence codeLabels) {
            this.goldCols = goldCols;
            this.predWidth = predWidth;
            this.tolerances = tolerancesOf(goldCols, toleranceByGoldColumn);
            this.ignoreRowOrder = ignoreRowOrder;
            this.vectors = vectors;
            this.codeLabels = codeLabels;
            this.how = new Integer[goldCols.size()][predWidth];
        }

        /** @return {@link #columnMatch} 의 값 */
        int how(int k, int p) {
            if (how[k][p] == null) {
                how[k][p] = columnMatch(vectors.gold(goldCols.get(k)), vectors.pred(p), ignoreRowOrder,
                        tolerances[k], vectors, codeLabels);
            }
            return how[k][p];
        }

        List<Integer> dictionaries(List<Integer> predOf) {
            List<Integer> out = new ArrayList<>(predOf.size());
            for (int k = 0; k < predOf.size(); k++) {
                out.add(predOf.get(k) < 0 ? RAW_MATCH : how(k, predOf.get(k)));
            }
            return out;
        }

        /**
         * k 의 짝을 {@code predOf} 에 넣는다. 남은 컬럼이 없으면 이미 짝지은 컬럼을 다른 짝으로 옮겨 자리를 낸다 —
         * 오차 안의 이웃 값을 먼저 집은 컬럼이 뒤 컬럼의 유일한 짝을 막지 않는다. 실패하면 {@code predOf} 는 그대로다.
         *
         * @param tried 이번에 이미 옮겨 보려 한 pred 컬럼
         */
        boolean pair(int k, List<Integer> predOf, Set<Integer> tried) {
            for (int p = 0; p < predWidth; p++) {
                if (!predOf.contains(p) && how(k, p) != NO_MATCH) {
                    predOf.set(k, p);
                    return true;
                }
            }
            for (int p = 0; p < predWidth; p++) {
                int holder = predOf.indexOf(p);
                if (holder < 0 || holder == k || how(k, p) == NO_MATCH || !tried.add(p)) continue;
                if (pair(holder, predOf, tried)) {
                    predOf.set(k, p);
                    return true;
                }
            }
            return false;
        }

        /** 컬럼도 맞고 행 묶음도 맞는 짝. 없거나 {@link #ROW_CHECK_LIMIT} 안에 못 찾으면 null. */
        List<Integer> alignedByRows(List<Object[]> goldRows, List<Object[]> predRows) {
            boolean anyChoice = false;
            for (int k = 0; k < goldCols.size() && !anyChoice; k++) {
                int candidates = 0;
                for (int p = 0; p < predWidth; p++) {
                    if (how(k, p) != NO_MATCH) candidates++;
                }
                anyChoice = candidates > 1;
            }
            List<Integer> predOf = new ArrayList<>();
            return anyChoice && extendAligned(predOf, goldRows, predRows) ? predOf : null;
        }

        // 튜플은 앞 컬럼부터 정렬하므로 앞쪽 컬럼만으로 어긋난 짝은 뒤에 무엇을 붙여도 어긋난다 — 거기서 접는다.
        private boolean extendAligned(List<Integer> predOf, List<Object[]> goldRows, List<Object[]> predRows) {
            int k = predOf.size();
            if (k == goldCols.size()) return true;
            List<Integer> failed = new ArrayList<>();
            for (int p = 0; p < predWidth; p++) {
                if (predOf.contains(p) || how(k, p) == NO_MATCH || sameAsAny(failed, p)) continue;
                if (++rowChecks > ROW_CHECK_LIMIT) return false;
                predOf.add(p);
                if (collectRowMismatches(goldRows, predRows, goldCols.subList(0, k + 1), predOf, tolerances,
                        vectors.scope, codeLabels, dictionaries(predOf), new ArrayList<>()).isEmpty()
                        && extendAligned(predOf, goldRows, predRows)) {
                    return true;
                }
                predOf.remove(k);
                failed.add(p);
            }
            return false;
        }

        // 행마다 값이 같은 컬럼은 바꿔 끼워도 결과가 같다.
        private boolean sameAsAny(List<Integer> preds, int p) {
            for (int other : preds) {
                if (valuesMatch(vectors.pred(other), vectors.pred(p), 0)) return true;
            }
            return false;
        }
    }

    /**
     * 한 번의 비교가 쓰는 컬럼 vector 와 그 정렬본. 한쪽 컬럼을 한 번에 뽑아 두고 정렬본도 한 번만 만든다 —
     * 컬럼 순서 무시 비교는 gold·pred 컬럼 쌍마다 vector 를 견주므로 쌍마다 뽑고 정렬하면 컬럼 수의 제곱만큼
     * 행을 다시 읽고 정렬한다. 범위가 있으면 뽑은 vector 도 같은 범위에 든다.
     */
    private final class Vectors {
        private final List<Object[]> goldRows;
        private final List<Object[]> predRows;
        private final int goldWidth;
        private final int predWidth;
        final SpillScope scope;
        private List<List<Object>> gold;
        private List<List<Object>> pred;
        private final Map<List<Object>, List<Object>> sorted = new IdentityHashMap<>();

        Vectors(List<Object[]> goldRows, int goldWidth, List<Object[]> predRows, int predWidth) {
            this.goldRows = goldRows;
            this.predRows = predRows;
            this.goldWidth = goldWidth;
            this.predWidth = predWidth;
            this.scope = Spools.scopeOf(goldRows, predRows);
        }

        List<Object> gold(int idx) {
            if (gold == null) gold = extractAll(goldRows, goldWidth);
            return gold.get(idx);
        }

        List<Object> pred(int idx) {
            if (pred == null) pred = extractAll(predRows, predWidth);
            return pred.get(idx);
        }

        List<Object> sorted(List<Object> vector) {
            // 힙에서는 컬럼 vector 의 정렬본만 둔다 — 코드값·이름 사전마다 새로 만드는 vector 의 정렬본까지 두면
            // 쌍 × 사전 수만큼 힙에 쌓인다. 범위가 있으면 그 예산이 막아 준다.
            if (scope == null && !isColumn(vector)) return Spools.sortValues(vector, VALUE_ORDER, null);
            return sorted.computeIfAbsent(vector, v -> Spools.sortValues(v, VALUE_ORDER, scope));
        }

        private boolean isColumn(List<Object> vector) {
            return containsSame(gold, vector) || containsSame(pred, vector);
        }

        private static boolean containsSame(List<List<Object>> vectors, List<Object> vector) {
            if (vectors == null) return false;
            for (List<Object> v : vectors) {
                if (v == vector) return true;
            }
            return false;
        }

        /** 헤더 폭만큼 — 행 길이는 헤더 폭으로 고정이지만(캐리어 계약) 짧은 행의 빈 자리는 NULL 로 둔다. */
        private List<List<Object>> extractAll(List<Object[]> rows, int width) {
            List<List<Object>> out = new ArrayList<>(width);
            for (int i = 0; i < width; i++) out.add(Spools.newValues(scope));
            try (Cursor<Object[]> c = Cursor.of(rows)) {
                while (c.hasNext()) {
                    Object[] row = c.next();
                    for (int i = 0; i < width; i++) {
                        Object v = (row != null && i < row.length) ? row[i] : null;
                        out.get(i).add(normalizeValue(v));
                    }
                }
            }
            return out;
        }

        void discard() {
            if (gold != null) gold.forEach(Spools::discard);
            if (pred != null) pred.forEach(Spools::discard);
            sorted.values().forEach(Spools::discard);
        }
    }

    // ── 매칭 실패 진단 ──
    // 판정(PASS/FAIL)은 위 벡터 매칭이 정본이다. 아래는 실패한 gold 컬럼이 "왜" 안 맞았는지 사람이
    // 읽을 한 줄과 값 예시를 만드는 보조 계산일 뿐 판정에 관여하지 않는다.

    private enum Finding {
        COLUMN_ORDER,
        NO_COUNTERPART,
        ROW_ORDER,
        /** 표기만 다름 — NULL/''·공백·대소문자. */
        VALUE_FORM,
        VALUES
    }

    /** @param partner 값을 견준 pred 컬럼의 자리. 견주지 않았으면 -1 이고 {@code samples} 는 비었다 */
    private record Diagnosis(Finding finding, String detail, List<SqlEvalResult.ValueMismatch> samples, int partner) {
    }

    /** 값 차이 유형 — 선언 순서가 짝짓기 우선순위이자 표시 순서다. */
    private enum DiffKind {
        EMPTY("빈 값 표현 차이(NULL/'')"),
        WHITESPACE("공백 차이"),
        LETTER_CASE("대소문자 차이"),
        NUMBER("숫자가 다른 칸"),
        OTHER("값 자체가 다름");

        final String label;

        DiffKind(String label) {
            this.label = label;
        }
    }

    private static final List<DiffKind> FORM_KINDS = List.of(DiffKind.EMPTY, DiffKind.WHITESPACE, DiffKind.LETTER_CASE);

    private record DiffPair(Object gold, Object pred, DiffKind kind) {
    }

    private Diagnosis diagnose(String goldColName, List<Object> goldVector, int k, List<String> goldColNames,
                               List<String> predColNames, Set<Integer> usedPredCols,
                               boolean ignoreRowOrder, boolean ignoreColumnOrder, double tolerance,
                               Vectors vectors) {
        // 1) 컬럼 순서 고정인데 값이 같은 pred 컬럼이 다른 자리에 있다
        if (!ignoreColumnOrder) {
            for (int p = 0; p < predColNames.size(); p++) {
                if (p != k && vectorsMatch(goldVector, vectors.pred(p), ignoreRowOrder, tolerance, vectors)) {
                    return new Diagnosis(Finding.COLUMN_ORDER, "컬럼 순서 다름: 값이 같은 컬럼이 pred " + (p + 1)
                            + "번째(" + predColNames.get(p) + ")에 있음", List.of(), -1);
                }
            }
        }

        int partner = partnerColumn(goldColName, goldVector, k, goldColNames, predColNames,
                usedPredCols, ignoreColumnOrder, vectors);
        if (partner < 0) {
            String detail = ignoreColumnOrder
                    ? "pred 에 대응하는 컬럼 없음"
                    : "pred 에 " + (k + 1) + "번째 컬럼이 없음";
            return new Diagnosis(Finding.NO_COUNTERPART, detail, List.of(), -1);
        }
        String partnerName = predColNames.get(partner);
        List<Object> predVector = vectors.pred(partner);

        // 2) 행 순서 고정인데 값 모음은 같고 순서만 다르다
        if (!ignoreRowOrder && vectorsMatch(goldVector, predVector, true, tolerance, vectors)) {
            return new Diagnosis(Finding.ROW_ORDER, "행 순서 다름: pred " + partnerName + " 과 값은 같고 순서만 다름",
                    toSamples(positionalDiff(goldVector, predVector, tolerance).first()), partner);
        }

        // 3) 값이 다르다 — 유형별 건수 + 예시
        DiffSummary diff = ignoreRowOrder
                ? multisetDiff(goldVector, predVector, tolerance, vectors.scope)
                : positionalDiff(goldVector, predVector, tolerance);
        Map<DiffKind, Integer> counts = diff.counts();
        String kinds = counts.entrySet().stream()
                .map(e -> e.getKey().label + " " + e.getValue() + "개")
                .collect(Collectors.joining(", "));
        StringBuilder detail = new StringBuilder("값 다름: pred ").append(partnerName)
                .append(" 과 ").append(goldVector.size()).append("행 중 ").append(diff.total()).append("행");
        if (!kinds.isEmpty()) {
            detail.append(" (").append(kinds).append(")");
        }
        if (!diff.first().isEmpty()) {
            DiffPair first = diff.first().get(0);
            detail.append("; 예: gold=").append(display(first.gold())).append(", pred=").append(display(first.pred()));
        }
        boolean formOnly = !counts.isEmpty() && FORM_KINDS.containsAll(counts.keySet());
        return new Diagnosis(formOnly ? Finding.VALUE_FORM : Finding.VALUES, detail.toString(), toSamples(diff.first()),
                partner);
    }

    /**
     * 진단에서 비교할 pred 컬럼. 컬럼 순서 고정이면 실제로 비교한 k번째. 순서 무시면 아직 안 쓰인 컬럼 중
     * 같은 이름(대소문자 무시) → 값이 가장 많이 겹치는 컬럼 → gold 에 없는 이름의 컬럼 순. 없으면 -1.
     */
    private int partnerColumn(String goldColName, List<Object> goldVector, int k, List<String> goldColNames,
                              List<String> predColNames, Set<Integer> usedPredCols,
                              boolean ignoreColumnOrder, Vectors vectors) {
        if (!ignoreColumnOrder) {
            return k < predColNames.size() ? k : -1;
        }
        for (int p = 0; p < predColNames.size(); p++) {
            if (!usedPredCols.contains(p) && goldColName != null
                    && goldColName.equalsIgnoreCase(predColNames.get(p))) {
                return p;
            }
        }
        int best = -1;
        long bestOverlap = 0;
        for (int p = 0; p < predColNames.size(); p++) {
            if (usedPredCols.contains(p)) continue;
            long overlap = overlap(goldVector, vectors.pred(p), vectors);
            if (overlap > bestOverlap) {
                best = p;
                bestOverlap = overlap;
            }
        }
        if (best >= 0) return best;
        // 겹치는 값이 없어도 별칭만 다른 pred 컬럼은 값 차이의 상대로 둔다 — 누락 여부는 사유 분류가
        // 이름으로 가린다(buildColumnMismatchReason). 다른 gold 컬럼 이름을 가진 것은 그쪽 몫이라 건너뛴다.
        for (int p = 0; p < predColNames.size(); p++) {
            if (!usedPredCols.contains(p) && !goldColNames.contains(predColNames.get(p))) {
                return p;
            }
        }
        return -1;
    }

    /** 두 값 모음에 함께 있는 값의 수(중복 포함, 값이 같아야 겹친다 — 오차는 보지 않는다). */
    private long overlap(List<Object> gold, List<Object> pred, Vectors vectors) {
        long shared = 0;
        try (Cursor<Object> g = Cursor.of(vectors.sorted(gold)); Cursor<Object> p = Cursor.of(vectors.sorted(pred))) {
            boolean gHas = g.hasNext();
            Object gv = gHas ? g.next() : null;
            boolean pHas = p.hasNext();
            Object pv = pHas ? p.next() : null;
            while (gHas && pHas) {
                int c = VALUE_ORDER.compare(gv, pv);
                if (c == 0) {
                    shared++;
                }
                if (c <= 0) {
                    gHas = g.hasNext();
                    gv = gHas ? g.next() : null;
                }
                if (c >= 0) {
                    pHas = p.hasNext();
                    pv = pHas ? p.next() : null;
                }
            }
        }
        return shared;
    }

    /** 차이 쌍의 집계 — 건수·유형별 건수와 앞쪽 {@link #SAMPLE_LIMIT} 쌍(사유에 싣는 순서). */
    private record DiffSummary(int total, Map<DiffKind, Integer> counts, List<DiffPair> first) {
    }

    private DiffSummary positionalDiff(List<Object> gold, List<Object> pred, double tolerance) {
        int total = 0;
        Map<DiffKind, Integer> counts = new EnumMap<>(DiffKind.class);
        List<DiffPair> first = new ArrayList<>();
        try (Cursor<Object> gc = Cursor.of(gold); Cursor<Object> pc = Cursor.of(pred)) {
            while (gc.hasNext() && pc.hasNext()) {
                Object g = gc.next();
                Object p = pc.next();
                if (!singleValueMatch(g, p, tolerance)) {
                    DiffKind kind = kindOf(g, p);
                    total++;
                    counts.merge(kind, 1, Integer::sum);
                    if (first.size() < SAMPLE_LIMIT) first.add(new DiffPair(g, p, kind));
                }
            }
        }
        return new DiffSummary(total, counts, first);
    }

    /**
     * 행 순서 무시 비교의 차이 — 양쪽 값 모음에서 서로 없는 값만 남겨 유형별로 짝짓는다. 정렬 후 자리
     * 비교는 한 값만 달라도 뒤쪽이 전부 밀려 차이 건수가 부풀기 때문에 쓰지 않는다.
     *
     * <p>짝은 이렇게 짓는다 — 바꾸면 사유의 건수와 예시가 달라진다. (1) 같은 값끼리 지운다: gold 쪽은 그 값의
     * 앞쪽 등장(행 순서)부터 지워지고 뒤쪽이 남으며, pred 쪽은 남는 개수만큼 앞쪽 등장이 남는다. (2) 오차가 있으면
     * 남은 숫자를 양쪽 다 오름차순으로 맞대어 오차 안의 쌍을 지우고, 남은 숫자는 숫자 아닌 값 뒤에 오름차순으로
     * 선다. (3) 빈 값·공백·대소문자 순으로, 같은 키를 가진 값끼리 양쪽의 앞에서부터 짝짓는다. (4) 나머지는
     * 순서대로 짝짓는다(pred 가 모자라면 상대 없음). 사유의 쌍은 유형 순, 유형 안에서는 gold 쪽 순서다.
     */
    private DiffSummary multisetDiff(List<Object> gold, List<Object> pred, double tolerance, SpillScope scope) {
        List<Object[]> goldOnly = Spools.newRows(scope);
        List<Object[]> predOnly = Spools.newRows(scope);
        List<Object[]> gs = sortedWithSeq(gold, scope);
        List<Object[]> ps = sortedWithSeq(pred, scope);
        try (Cursor<Object[]> g = Cursor.of(gs); Cursor<Object[]> pc = Cursor.of(ps); Cursor<Object[]> pe = Cursor.of(ps)) {
            Object[] gh = g.hasNext() ? g.next() : null;
            Object[] ph = pc.hasNext() ? pc.next() : null;
            Object[] eh = pe.hasNext() ? pe.next() : null;
            while (gh != null || ph != null) {
                Object value = gh == null ? ph[0]
                        : ph == null ? gh[0]
                        : VALUE_ORDER.compare(gh[0], ph[0]) <= 0 ? gh[0] : ph[0];
                long cp = 0;
                while (ph != null && VALUE_ORDER.compare(ph[0], value) == 0) {
                    cp++;
                    ph = pc.hasNext() ? pc.next() : null;
                }
                long cg = 0;
                while (gh != null && VALUE_ORDER.compare(gh[0], value) == 0) {
                    if (cg >= cp) goldOnly.add(new Object[]{gh[1], gh[0]});
                    cg++;
                    gh = g.hasNext() ? g.next() : null;
                }
                long left = cp - cg;
                long seen = 0;
                while (eh != null && VALUE_ORDER.compare(eh[0], value) == 0) {
                    if (seen < left) predOnly.add(new Object[]{eh[1], eh[0]});
                    seen++;
                    eh = pe.hasNext() ? pe.next() : null;
                }
            }
        } finally {
            Spools.discard(gs);
            Spools.discard(ps);
        }
        List<Object> goldLeft = inRowOrder(goldOnly, scope);
        List<Object> predLeft = inRowOrder(predOnly, scope);
        if (tolerance > 0) {
            List<Object>[] trimmed = removeNumbersWithinTolerance(goldLeft, predLeft, tolerance, scope);
            Spools.discard(goldLeft);
            Spools.discard(predLeft);
            goldLeft = trimmed[0];
            predLeft = trimmed[1];
        }

        Map<DiffKind, Integer> counts = new EnumMap<>(DiffKind.class);
        Map<DiffKind, List<DiffPair>> firstByKind = new EnumMap<>(DiffKind.class);
        List<Object[]> goldUnused = positioned(goldLeft, scope);
        List<Object[]> predUnused = positioned(predLeft, scope);
        Spools.discard(goldLeft);
        Spools.discard(predLeft);
        for (DiffKind kind : FORM_KINDS) {
            List<Object[]>[] rest = pairByKey(goldUnused, predUnused, kind, counts, firstByKind, scope);
            Spools.discard(goldUnused);
            Spools.discard(predUnused);
            goldUnused = rest[0];
            predUnused = rest[1];
        }
        // 남은 것은 순서대로 짝짓는다 — 둘 다 숫자면 숫자 차이, 아니면 값 자체가 다름
        try (Cursor<Object[]> g = Cursor.of(goldUnused); Cursor<Object[]> p = Cursor.of(predUnused)) {
            while (g.hasNext()) {
                Object gv = g.next()[1];
                Object pv = p.hasNext() ? p.next()[1] : null;
                DiffKind kind = (isNumber(gv) && isNumber(pv)) ? DiffKind.NUMBER : DiffKind.OTHER;
                counts.merge(kind, 1, Integer::sum);
                List<DiffPair> first = firstByKind.computeIfAbsent(kind, x -> new ArrayList<>());
                if (first.size() < SAMPLE_LIMIT) first.add(new DiffPair(gv, pv, kind));
            }
        } finally {
            Spools.discard(goldUnused);
            Spools.discard(predUnused);
        }

        int total = 0;
        for (int c : counts.values()) total += c;
        List<DiffPair> first = new ArrayList<>();
        for (DiffKind kind : DiffKind.values()) {
            for (DiffPair dp : firstByKind.getOrDefault(kind, List.of())) {
                if (first.size() < SAMPLE_LIMIT) first.add(dp);
            }
        }
        return new DiffSummary(total, counts, first);
    }

    /** (값, 원래 자리) 를 값 순으로 — 같은 값은 원래 순서. */
    private static List<Object[]> sortedWithSeq(List<Object> values, SpillScope scope) {
        List<Object[]> withSeq = Spools.newRows(scope);
        long seq = 0;
        try (Cursor<Object> c = Cursor.of(values)) {
            while (c.hasNext()) withSeq.add(new Object[]{c.next(), seq++});
        }
        List<Object[]> sorted = Spools.sortRows(withSeq, BY_VALUE_THEN_SEQ, scope);
        Spools.discard(withSeq);
        return sorted;
    }

    /** (원래 자리, 값) → 원래 자리 순의 값. */
    private static List<Object> inRowOrder(List<Object[]> seqAndValue, SpillScope scope) {
        List<Object[]> sorted = Spools.sortRows(seqAndValue, BY_SEQ, scope);
        Spools.discard(seqAndValue);
        List<Object> out = Spools.newValues(scope);
        try (Cursor<Object[]> c = Cursor.of(sorted)) {
            while (c.hasNext()) out.add(c.next()[1]);
        } finally {
            Spools.discard(sorted);
        }
        return out;
    }

    /** 값 → (자리, 값). 자리는 지금 순서다. */
    private static List<Object[]> positioned(List<Object> values, SpillScope scope) {
        List<Object[]> out = Spools.newRows(scope);
        long pos = 0;
        try (Cursor<Object> c = Cursor.of(values)) {
            while (c.hasNext()) out.add(new Object[]{pos++, c.next()});
        }
        return out;
    }

    /**
     * 양쪽 나머지에서 허용 오차 안의 숫자 쌍을 지운다 — 판정에서도 같다고 보는 값이다. 숫자가 아닌 값은 제자리에
     * 두고, 남은 숫자는 그 뒤에 오름차순으로 붙인다.
     */
    @SuppressWarnings("unchecked")
    private static List<Object>[] removeNumbersWithinTolerance(List<Object> goldOnly, List<Object> predOnly,
                                                              double tolerance, SpillScope scope) {
        List<Object> goldOut = Spools.newValues(scope);
        List<Object> predOut = Spools.newValues(scope);
        List<Object> g = splitNumbers(goldOnly, goldOut, scope);
        List<Object> p = splitNumbers(predOnly, predOut, scope);
        List<Object> gs = Spools.sortValues(g, BY_NUMBER, scope);
        List<Object> ps = Spools.sortValues(p, BY_NUMBER, scope);
        Spools.discard(g);
        Spools.discard(p);
        try (Cursor<Object> gc = Cursor.of(gs); Cursor<Object> pc = Cursor.of(ps)) {
            Number a = gc.hasNext() ? (Number) gc.next() : null;
            Number b = pc.hasNext() ? (Number) pc.next() : null;
            while (a != null && b != null) {
                if (numbersMatch(a, b, tolerance)) {
                    a = gc.hasNext() ? (Number) gc.next() : null;
                    b = pc.hasNext() ? (Number) pc.next() : null;
                } else if (compareNumbers(a, b) < 0) {
                    goldOut.add(a);
                    a = gc.hasNext() ? (Number) gc.next() : null;
                } else {
                    predOut.add(b);
                    b = pc.hasNext() ? (Number) pc.next() : null;
                }
            }
            while (a != null) {
                goldOut.add(a);
                a = gc.hasNext() ? (Number) gc.next() : null;
            }
            while (b != null) {
                predOut.add(b);
                b = pc.hasNext() ? (Number) pc.next() : null;
            }
        } finally {
            Spools.discard(gs);
            Spools.discard(ps);
        }
        return new List[]{goldOut, predOut};
    }

    /** 숫자가 아닌 값은 {@code others} 에 순서대로 붙이고, 숫자만 따로 모아 돌려준다. */
    private static List<Object> splitNumbers(List<Object> values, List<Object> others, SpillScope scope) {
        List<Object> numbers = Spools.newValues(scope);
        try (Cursor<Object> c = Cursor.of(values)) {
            while (c.hasNext()) {
                Object v = c.next();
                if (isNumber(v)) {
                    numbers.add(v);
                } else {
                    others.add(v);
                }
            }
        }
        return numbers;
    }

    /**
     * 한 유형의 짝짓기 — 같은 키끼리 양쪽 앞에서부터 짝을 짓고, 짝이 안 난 것을 원래 자리 순으로 돌려준다.
     * 짝은 {@code counts}·{@code firstByKind} 에 쌓는다(유형 안의 예시는 gold 자리 순).
     */
    @SuppressWarnings("unchecked")
    private static List<Object[]>[] pairByKey(List<Object[]> goldUnused, List<Object[]> predUnused, DiffKind kind,
                                              Map<DiffKind, Integer> counts, Map<DiffKind, List<DiffPair>> firstByKind,
                                              SpillScope scope) {
        List<Object[]> gk = keyed(goldUnused, kind, scope);
        List<Object[]> pk = keyed(predUnused, kind, scope);
        List<Object> usedGold = Spools.newValues(scope);
        List<Object> usedPred = Spools.newValues(scope);
        TreeMap<Long, DiffPair> first = new TreeMap<>();
        int paired = 0;
        try (Cursor<Object[]> g = Cursor.of(gk); Cursor<Object[]> p = Cursor.of(pk)) {
            Object[] gh = g.hasNext() ? g.next() : null;
            Object[] ph = p.hasNext() ? p.next() : null;
            while (gh != null && ph != null) {
                int c = ((String) gh[0]).compareTo((String) ph[0]);
                if (c < 0) {
                    gh = g.hasNext() ? g.next() : null;
                } else if (c > 0) {
                    ph = p.hasNext() ? p.next() : null;
                } else {
                    long gpos = (Long) gh[1];
                    usedGold.add(gpos);
                    usedPred.add(ph[1]);
                    paired++;
                    first.put(gpos, new DiffPair(gh[2], ph[2], kind));
                    if (first.size() > SAMPLE_LIMIT) first.pollLastEntry();
                    gh = g.hasNext() ? g.next() : null;
                    ph = p.hasNext() ? p.next() : null;
                }
            }
        } finally {
            Spools.discard(gk);
            Spools.discard(pk);
        }
        if (paired > 0) {
            counts.merge(kind, paired, Integer::sum);
            firstByKind.computeIfAbsent(kind, x -> new ArrayList<>()).addAll(first.values());
        }
        return new List[]{without(goldUnused, usedGold, scope), without(predUnused, usedPred, scope)};
    }

    /** (자리, 값) 중 이 유형의 키가 있는 것만 (키, 자리, 값) 으로 — 키 순, 같은 키는 자리 순. */
    private static List<Object[]> keyed(List<Object[]> positioned, DiffKind kind, SpillScope scope) {
        List<Object[]> out = Spools.newRows(scope);
        try (Cursor<Object[]> c = Cursor.of(positioned)) {
            while (c.hasNext()) {
                Object[] rec = c.next();
                String key = pairKey(rec[1], kind);
                if (key != null) out.add(new Object[]{key, rec[0], rec[1]});
            }
        }
        List<Object[]> sorted = Spools.sortRows(out, BY_TEXT_THEN_SEQ, scope);
        Spools.discard(out);
        return sorted;
    }

    /** 자리 순의 (자리, 값) 에서 {@code used} 자리를 뺀다. */
    private static List<Object[]> without(List<Object[]> positioned, List<Object> used, SpillScope scope) {
        List<Object> sortedUsed = Spools.sortValues(used, BY_LONG, scope);
        Spools.discard(used);
        List<Object[]> out = Spools.newRows(scope);
        try (Cursor<Object[]> c = Cursor.of(positioned); Cursor<Object> u = Cursor.of(sortedUsed)) {
            Long next = u.hasNext() ? (Long) u.next() : null;
            while (c.hasNext()) {
                Object[] rec = c.next();
                long pos = (Long) rec[0];
                if (next != null && next == pos) {
                    next = u.hasNext() ? (Long) u.next() : null;
                    continue;
                }
                out.add(rec);
            }
        } finally {
            Spools.discard(sortedUsed);
        }
        return out;
    }

    private static EvalOptions allowingExtraColumns(EvalOptions o) {
        return o.toBuilder().allowExtraColumn(true).build();
    }

    /** 유형별 짝짓기 키 — 같은 키면 그 유형의 차이로 본다. 해당 유형이 될 수 없는 값이면 null. */
    private static String pairKey(Object v, DiffKind kind) {
        boolean blank = v == null || (v instanceof String s && s.isBlank());
        switch (kind) {
            case EMPTY:
                return blank ? "" : null;
            case WHITESPACE:
                return (v instanceof String s && !blank) ? collapseSpaces(s) : null;
            case LETTER_CASE:
                return (v instanceof String s && !blank) ? collapseSpaces(s).toLowerCase(Locale.ROOT) : null;
            default:
                return null;
        }
    }

    private static DiffKind kindOf(Object g, Object p) {
        for (DiffKind kind : FORM_KINDS) {
            String a = pairKey(g, kind);
            if (a != null && a.equals(pairKey(p, kind))) {
                return kind;
            }
        }
        return (isNumber(g) && isNumber(p)) ? DiffKind.NUMBER : DiffKind.OTHER;
    }

    private static String collapseSpaces(String s) {
        return s.strip().replaceAll("\\s+", " ");
    }

    private List<SqlEvalResult.ValueMismatch> toSamples(List<DiffPair> pairs) {
        List<SqlEvalResult.ValueMismatch> out = new ArrayList<>();
        for (int i = 0; i < pairs.size() && i < SAMPLE_LIMIT; i++) {
            out.add(new SqlEvalResult.ValueMismatch(pairs.get(i).gold(), pairs.get(i).pred()));
        }
        return out;
    }

    /** reason 에 넣을 값 표기 — NULL 과 빈 문자열이 구분되게, 긴 값은 자른다. */
    private static String display(Object v) {
        if (v == null) return "NULL";
        String s = written(v);
        return isNumber(v) ? s : "'" + s + "'";
    }

    private static String written(Object v) {
        if (v instanceof Double d) {
            return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
        }
        String s = v.toString();
        return s.length() > 30 ? s.substring(0, 30) + "…" : s;
    }

    /**
     * reason 이 원본 셀을 적는 글자(따옴표 빼고). 정규화·자르기·숫자 재표기를 거쳐 원본 글자와 다를 수 있다 — 원본
     * 글자로만 치환하는 Masking 이 그 꼴을 놓치지 않게 치환 재료에 함께 넣으라고 낸다. {@code null}: NULL·NaN·무한대.
     */
    public static String writtenInReason(Object cell) {
        Object v = normalizeValue(cell);
        if (v == null || (v instanceof Double d && !Double.isFinite(d))) return null;
        return written(v);
    }

    private static final int NO_MATCH = -2;
    private static final int RAW_MATCH = -1;

    /** @return {@link #NO_MATCH}, {@link #RAW_MATCH}, 또는 코드값·이름을 같게 보고 맞춘 사전의 번호 */
    private int columnMatch(List<Object> gold, List<Object> pred, boolean ignoreRowOrder, double tolerance,
                            Vectors vectors, CodeLabelEquivalence codeLabels) {
        if (vectorsMatch(gold, pred, ignoreRowOrder, tolerance, vectors)) return RAW_MATCH;
        if (codeLabels == null || gold.size() != pred.size()) return NO_MATCH;
        int dictionary = codeLabels.firstMatch(gold, pred,
                (g, p) -> vectorsMatch(g, p, ignoreRowOrder, tolerance, vectors), vectors.scope);
        return dictionary >= 0 ? dictionary : NO_MATCH;
    }

    private boolean vectorsMatch(List<Object> gold, List<Object> pred,
                                  boolean ignoreRowOrder, double tolerance, Vectors vectors) {
        if (gold.size() != pred.size()) return false;

        if (ignoreRowOrder) {
            List<Object> sortedGold = vectors.sorted(gold);
            List<Object> sortedPred = vectors.sorted(pred);
            return valuesMatch(sortedGold, sortedPred, tolerance);
        } else {
            return valuesMatch(gold, pred, tolerance);
        }
    }

    private boolean valuesMatch(List<Object> a, List<Object> b, double tolerance) {
        try (Cursor<Object> ac = Cursor.of(a); Cursor<Object> bc = Cursor.of(b)) {
            while (ac.hasNext()) {
                if (!singleValueMatch(ac.next(), bc.next(), tolerance)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean singleValueMatch(Object a, Object b, double tolerance) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;

        // 문자열끼리는 숫자처럼 보여도 글자 그대로 본다 — 코드값의 앞자리 0 이 뜻을 가른다("007" ≠ "7").
        if (a instanceof String && b instanceof String) return a.equals(b);

        if (a instanceof Number numA && b instanceof Number numB) return numbersMatch(numA, numB, tolerance);
        // 숫자와 문자열은 글자가 같아 보여도 다른 값이다(Double 7.0 의 글자 "7.0" 이 문자열 "7.0" 과 같아지는 우연을 막는다).
        if (a instanceof Number || b instanceof Number) return false;

        return a.toString().equals(b.toString());
    }

    private static Object normalizeValue(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) {
            BigDecimal wide = beyondDouble(n);
            return wide != null ? wide : n.doubleValue();
        }
        return value.toString();
    }

    // 유효 숫자가 double 이 지키는 15 자리를 넘는 정수·소수는 정확한 꼴로 둔다 — double 로 접으면 2^53 을 넘는 ID 나 넓은
    // DECIMAL 의 서로 다른 값이 같아져 tolerance 0 에서도 틀린 값이 통과한다. 15 자리 이하는 double 로도 서로 다른 값이
    // 서로 다른 double 이라 지금처럼 Double 로 읽는다(아래 비교·정렬 경로가 Double 을 전제한다). double 로 온 값은 이미
    // 정밀도를 잃었으니 그대로다.
    private static final int DOUBLE_EXACT_DIGITS = 15;

    private static BigDecimal beyondDouble(Number n) {
        BigDecimal exact;
        if (n instanceof BigDecimal d) exact = d;
        else if (n instanceof BigInteger i) exact = new BigDecimal(i);
        else if (n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) {
            exact = BigDecimal.valueOf(n.longValue());
        } else return null;
        exact = exact.stripTrailingZeros();
        return exact.precision() > DOUBLE_EXACT_DIGITS ? exact : null;
    }

    private static boolean numbersMatch(Number a, Number b, double tolerance) {
        if ((a instanceof BigDecimal || b instanceof BigDecimal) && finite(a) && finite(b)) {
            return exact(a).subtract(exact(b)).abs().compareTo(BigDecimal.valueOf(tolerance)) <= 0;
        }
        return Math.abs(a.doubleValue() - b.doubleValue()) <= tolerance;
    }

    private static boolean isNumber(Object v) {
        return v instanceof Double || v instanceof BigDecimal;
    }

    private static boolean finite(Number n) {
        return n instanceof BigDecimal || Double.isFinite(n.doubleValue());
    }

    private static BigDecimal exact(Number n) {
        return n instanceof BigDecimal d ? d : BigDecimal.valueOf(n.doubleValue());
    }

    private static int compareNumbers(Number a, Number b) {
        if (a instanceof Double x && b instanceof Double y) return Double.compare(x, y);
        if (!finite(a) || !finite(b)) return Double.compare(a.doubleValue(), b.doubleValue());
        return exact(a).compareTo(exact(b));
    }
}
