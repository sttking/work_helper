package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.service.eval.canon.DeclaredNotation;
import com.daquv.quvi.service.eval.canon.FilterShape;
import com.daquv.quvi.service.eval.canon.PlainColumns;
import com.daquv.quvi.service.eval.canon.RangeShape;
import com.daquv.quvi.service.eval.canon.ResultCanonicalizer;
import com.daquv.quvi.service.eval.derive.ResultDerivability;
import com.daquv.quvi.service.eval.spill.SpillException;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.service.eval.spill.Spools;
import com.daquv.quvi.sqlast.dialect.Dialect;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;


/**
 * 결과 비교의 세 층 — 정규화(층 1) → 실행 결과 비교(층 0) → 행 수가 다를 때 범위 자르기·roll-up(층 2).
 *
 * <p>층 0({@link SqlResultEvaluator})의 판정 로직은 건드리지 않는다. 층 1 은 그 입력을 바꾸고, 층 2 는
 * 층 0 이 행 수 불일치를 낸 뒤에만 돈다. pred 를 gold 범위로 잘라 맞으면 Range, roll-up 이 성립하지
 * 않으면 Undecidable, roll-up 해서 맞으면 Grain, roll-up 해도 안 맞으면 실패다 — Undecidable를
 * 실패로, Grain·Range를 통과로 접지 않는다.
 *
 * <p>순수 함수. 같은 입력에 같은 판정이 나온다.
 */
@Slf4j
public final class ResultComparison {

    private static final SqlResultEvaluator EVALUATOR = new SqlResultEvaluator();

    private ResultComparison() {
    }

    /**
     * @param dialectToken gold 가 실행된 소스의 방언. <b>필수다</b> — 없거나 이식되지 않은 토큰이면
     *                     던진다. gold 가 이미 그 소스에서 실행된 뒤라 방언은 알려져 있어야 하고,
     *                     모르는 채로 근사 방언으로 읽으면 판정이 조용히 달라진다
     * @param lookup       가산성 조회. null 이면 모든 SUM 이 미선언으로 떨어진다(=Undecidable)
     * @throws IllegalArgumentException 방언 토큰이 비었거나 이식되지 않았을 때
     * @throws IllegalStateException     roll-up 검사 자체가 예외로 끝났을 때 — 판정을 내지 않는다
     */
    public static SqlEvalResult compare(String goldSql, String predSql, String dialectToken,
                                        SqlResult gold, SqlResult pred, EvalOptions options,
                                        ResultDerivability.AdditivityLookup lookup) {
        return compare(goldSql, predSql, dialectToken, gold, pred, options, lookup, null);
    }

    /** @param notations Notation 조회. null 이면 표기 차이를 같은 값으로 보지 않는다 */
    public static SqlEvalResult compare(String goldSql, String predSql, String dialectToken,
                                        SqlResult gold, SqlResult pred, EvalOptions options,
                                        ResultDerivability.AdditivityLookup lookup,
                                        DeclaredNotation.Lookup notations) {
        return compare(goldSql, predSql, dialectToken, gold, pred, options, lookup, notations, true);
    }

    /**
     * @param readColumnKinds false 면 gold 문장에서 열 종류를 읽지 않아 모든 열이 계산된 열이다 — 조각을 조립한 문장은 집계한
     *                        조각이 저장된 표로 보인다
     */
    public static SqlEvalResult compare(String goldSql, String predSql, String dialectToken,
                                        SqlResult gold, SqlResult pred, EvalOptions options,
                                        ResultDerivability.AdditivityLookup lookup,
                                        DeclaredNotation.Lookup notations, boolean readColumnKinds) {
        if (dialectToken == null || dialectToken.isBlank()) {
            throw new ComparisonDialectException(
                    "결과 비교에 방언이 없다 — gold 가 실행된 소스의 db_type 을 확인할 것");
        }
        if (!Dialect.supports(dialectToken)) {
            throw new ComparisonDialectException(
                    "결과 비교에 이식되지 않은 방언이다: " + dialectToken + " — gold 가 실행된 소스의 db_type 을 확인할 것");
        }
        Dialect dialect = Dialect.of(dialectToken);
        // tolerance 를 정했으면 모든 열이 그 값이라 gold 의 열 종류를 읽지 않는다.
        if (readColumnKinds && options.getTolerance() == null) {
            options = options.toBuilder().plainColumns(PlainColumns.of(goldSql, dialect)).build();
        }
        // 한쪽만 채점 범위에 들었으면 다른 쪽도 그 범위로 감싼다 — 그쪽에서 파생되는 행(편 결과·자른 결과)도 같은
        // 힙 예산을 따르게.
        SpillScope scope = Spools.scopeOf(gold == null ? List.of() : gold.rows(), pred == null ? List.of() : pred.rows());
        gold = Spools.adopt(gold, scope);
        pred = Spools.adopt(pred, scope);

        // 층 1 — 정규화. 실패해도 비교는 성립하므로 원본으로 내려간다.
        ResultCanonicalizer.Canonical canonical;
        try {
            canonical = ResultCanonicalizer.canonicalize(goldSql, predSql, dialect, gold, pred, notations);
        } catch (SpillException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("결과 정규화 실패 — 원본으로 비교한다 (gold SQL 길이: {})", bodyLength(goldSql), e);
            canonical = new ResultCanonicalizer.Canonical(gold, pred, Collections.emptyList());
        }
        List<String> notes = new ArrayList<>(canonical.notes());

        // 층 0. condition_cols 는 저작된 gold 의 열 번호다 — 층 1 이 gold 를 폈으면 편 모양의 열로 옮겨서 건다.
        EvalOptions onCanonical = onShape(conditionColsOnto(options, gold, canonical.gold(), notes),
                gold, canonical.gold());
        SqlEvalResult ev = EVALUATOR.evaluate(canonical.gold(), canonical.pred(), onCanonical, canonical.keyedRows());
        if (ev.getCategory() != SqlEvalResult.Category.ROW_COUNT) {
            return ev.quoting(onAuthored(ev.getQuotedCells(), canonical)).withNormalizations(notes);
        }

        // 층 2 — 행 수가 다르다는 것만으로 끝내지 않는다.
        SqlEvalResult ranged = rangeWider(goldSql, predSql, dialect, gold, pred, options, notations, ev);
        if (ranged != null) return ranged;

        ResultDerivability.Outcome outcome;
        try {
            outcome = ResultDerivability.derive(goldSql, predSql, dialect,
                    canonical.gold(), canonical.pred(), lookup, canonical.unfolded());
        } catch (SpillException e) {
            throw e;
        } catch (RuntimeException e) {
            // 비교기 결함이지 roll-up 이 원리상 성립하지 않는 자리가 아니다 — Undecidable 칸에 넣으면 그 칸이 줄어드는
            // 것을 능력이 자란 것으로 읽을 수 없고, 사람이 할 일이 정해진 종류도 없다. 판정 없이 케이스를 오류로 끝낸다.
            log.warn("roll-up 검사 실패 — 판정하지 않는다 (gold SQL 길이: {})", bodyLength(goldSql), e);
            throw new IllegalStateException("roll-up 검사 중 오류 — 판정하지 않는다: " + e.getMessage(), e);
        }
        int g = ev.getGoldRowCount();
        int p = ev.getPredRowCount();
        switch (outcome.kind()) {
            case NOT_APPLICABLE -> {
                // 한쪽에만 있는 조건이 잡히면 그것이 원인이다 — 층 0 의 일반 힌트(WHERE·JOIN·GROUP BY 나열)를 그 자리에 둔다.
                String filters = filterNote(goldSql, predSql, dialect);
                SqlEvalResult failed = filters.isEmpty() ? ev
                        : SqlEvalResult.fail(SqlEvalResult.Category.ROW_COUNT,
                                SqlResultEvaluator.rowCountMismatch(g, p) + " — " + filters, g, p, ev.getColumnMatches());
                return failed.withNormalizations(notes);
            }
            case UNDECIDABLE -> {
                return SqlEvalResult.undecidable(outcome.reasons(),
                        ev.getReason() + " — roll-up 이 성립하지 않아 판정할 수 없음", g, p)
                        .withNormalizations(notes);
            }
            default -> {
                boolean predFiner = outcome.direction() == Verdict.GrainDirection.PRED_FINER;
                // roll-up 은 층 1 이 만든 축을 없애지 않는다(없애야 하면 Undecidable 이다) — 축이 남았으니 행 묶음으로 대조해야
                // 축을 가로질러 값이 뒤바뀐 답이 Grain 으로 빠지지 않는다.
                // roll-up 한 쪽의 열은 합친 값이라 저장된 컬럼이 아니다 — 어느 쪽을 합쳤든 gold 의 열 종류를 믿지 않는다.
                SqlEvalResult re = predFiner
                        ? EVALUATOR.evaluate(canonical.gold(), outcome.regrouped(), withoutPlainColumns(onCanonical),
                                canonical.keyedRows())
                        // gold 를 pred 모양으로 roll-up 했으므로 gold 인덱스 기준인 conditionCols 는 의미를 잃는다.
                        : EVALUATOR.evaluate(outcome.regrouped(), canonical.pred(),
                                withoutPlainColumns(withoutConditionCols(options)), canonical.keyedRows());
                if (re.isPass()) {
                    String reason = SqlResultEvaluator.rowCountMismatch(g, p) + String.format(
                            " — %s 단위로 roll-up 하면 일치, 계산은 같고 묶음 단위만 다르다 (%s)",
                            predFiner ? "gold" : "pred", outcome.direction().name());
                    return SqlEvalResult.grainMismatch(outcome.direction(), reason, g, p, re.getColumnMatches())
                            .withNormalizations(notes);
                }
                return SqlEvalResult.fail(SqlEvalResult.Category.ROW_COUNT,
                        ev.getReason() + " / roll-up 후에도 불일치: " + re.getReason(), g, p, re.getColumnMatches())
                        .quoting(onAuthored(onFineSide(re.getQuotedCells(), predFiner, outcome.sources()), canonical))
                        .withNormalizations(notes);
            }
        }
    }

    /**
     * roll-up 한 쪽에서 인용한 칸의 열 자리를 합치기 전 열들로 옮긴다. 굵은 쪽의 같은 자리도 함께 남긴다 — 합친 값은 그
     * 열의 값과 같은 것이라, 어느 쪽 열이 가려지든 가린다.
     */
    private static List<SqlEvalResult.QuotedCell> onFineSide(List<SqlEvalResult.QuotedCell> cells, boolean predFiner,
                                                             Map<Integer, Set<Integer>> sources) {
        return cells.stream().map(c -> {
            Set<Integer> regrouped = predFiner ? c.predColumns() : c.goldColumns();
            if (regrouped.isEmpty()) return c;
            Set<Integer> fine = each(regrouped, i -> sources.getOrDefault(i, Set.of()));
            return predFiner ? new SqlEvalResult.QuotedCell(c.value(), regrouped, fine)
                    : new SqlEvalResult.QuotedCell(c.value(), fine, regrouped);
        }).toList();
    }

    /** 인용한 칸의 열 자리를 정규화 전 두 결과의 자리로 — Masking 판정은 그 자리로 서 있다. */
    private static List<SqlEvalResult.QuotedCell> onAuthored(List<SqlEvalResult.QuotedCell> cells,
                                                             ResultCanonicalizer.Canonical canonical) {
        return cells.stream().map(c -> new SqlEvalResult.QuotedCell(c.value(),
                each(c.goldColumns(), canonical::authoredGold),
                each(c.predColumns(), canonical::authoredPred))).toList();
    }

    private static Set<Integer> each(Set<Integer> columns, IntFunction<Set<Integer>> to) {
        Set<Integer> out = new TreeSet<>();
        for (int c : columns) out.addAll(to.apply(c));
        return out;
    }

    /**
     * pred 가 gold 와 같은 컬럼에 더 넓은 범위를 선언했으면 pred 를 gold 범위로 잘라 다시 대조한다. 맞을 때만
     * 판정이 되고, 안 맞으면 null 이라 roll-up 이하가 원래대로 판정한다.
     *
     * <p>{@code allowWiderRange} 가 그 판정을 정해 뒀으면 따른다 — 허용이면 Pass, 불허면 이 축을 보지 않는다.
     * 비어 있을 때만 Range(사람이 보는 통)다.
     */
    private static SqlEvalResult rangeWider(String goldSql, String predSql, Dialect dialect,
                                            SqlResult gold, SqlResult pred, EvalOptions options,
                                            DeclaredNotation.Lookup notations, SqlEvalResult ev) {
        if (Boolean.FALSE.equals(options.getAllowWiderRange())) return null;
        RangeShape.Trim trim;
        try {
            trim = RangeShape.trim(goldSql, predSql, dialect, pred).orElse(null);
        } catch (SpillException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("범위 자르기 실패 — roll-up 으로 넘어간다 (gold SQL 길이: {})", bodyLength(goldSql), e);
            return null;
        }
        if (trim == null) return null;
        // 자른 pred 로 정규화부터 다시 한다 — 층 1 이 편 모양에서는 범위 컬럼의 자리를 SQL 로 짚을 수 없다.
        ResultCanonicalizer.Canonical canonical;
        try {
            canonical = ResultCanonicalizer.canonicalize(goldSql, predSql, dialect, gold, trim.pred(), notations);
        } catch (SpillException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("범위로 자른 pred 의 정규화 실패 — 원본으로 비교한다 (gold SQL 길이: {})", bodyLength(goldSql), e);
            canonical = new ResultCanonicalizer.Canonical(gold, trim.pred(), Collections.emptyList());
        }
        List<String> notes = new ArrayList<>(canonical.notes());
        SqlEvalResult re = EVALUATOR.evaluate(canonical.gold(), canonical.pred(),
                onShape(conditionColsOnto(options, gold, canonical.gold(), notes), gold, canonical.gold()),
                canonical.keyedRows());
        // 잘라서도 안 맞으면 이 축의 증거가 아니다 — 범위 밖 행에 기댄 계산(직전 해 대비 등)일 수 있어
        // 그것만으로 실패라고 하지 않는다.
        if (!re.isPass()) return null;
        if (Boolean.TRUE.equals(options.getAllowWiderRange())) {
            notes.add(String.format("pred 를 gold 범위로 잘라 비교 — %s 의 범위 밖 %d행을 뺐다 (gold: %s / pred: %s)",
                    trim.column(), trim.dropped(), trim.goldRange(), trim.predRange()));
            return SqlEvalResult.pass(ev.getGoldRowCount(), ev.getPredRowCount(), re.getColumnMatches())
                    .withNormalizations(notes);
        }
        String reason = SqlResultEvaluator.rowCountMismatch(ev.getGoldRowCount(), ev.getPredRowCount())
                + String.format(" — pred 가 %s 의 조회 범위를 넓혀 읽었고 gold 범위로 자르면 일치, gold: %s / pred: %s (범위 밖 %d행)",
                trim.column(), trim.goldRange(), trim.predRange(), trim.dropped());
        return SqlEvalResult.rangeWider(trim.column(), reason, ev.getGoldRowCount(), ev.getPredRowCount(),
                re.getColumnMatches()).withNormalizations(notes);
    }

    /**
     * 같은 묶음 단위인데 행 수가 다를 때, 한쪽에만 걸린 WHERE 조건은 그 차이를 SQL 이 이미 말해 둔
     * 자리다. 판정에는 쓰지 않고 사유에만 실어, 결과표를 열지 않고도 실수인지 정의 선택인지 가린다.
     */
    private static String filterNote(String goldSql, String predSql, Dialect dialect) {
        List<String> parts = new ArrayList<>();
        List<String> predOnly = FilterShape.onlyHere(predSql, goldSql, dialect);
        if (!predOnly.isEmpty()) parts.add("예측 SQL 에만 있는 조건: " + String.join(" AND ", predOnly));
        List<String> goldOnly = FilterShape.onlyHere(goldSql, predSql, dialect);
        if (!goldOnly.isEmpty()) parts.add("Gold SQL 에만 있는 조건: " + String.join(" AND ", goldOnly));
        return String.join(" / ", parts);
    }

    /**
     * 저작된 gold 의 condition_cols 를 편 gold 의 열로 옮긴다. 편 뒤에도 남은 열은 이름으로 따라가고, 펴서 없어진 열을
     * 지정했으면 펴서 생긴 열(차원·측정값)이 그 자리를 잇는다 — 그대로 두면 같은 번호가 다른 열을 가리켜, 측정값이 대조에서
     * 빠진 채 금액이 틀린 pred 가 통과할 수 있다. 옮긴 사실은 정규화 기록에 남긴다.
     */
    static EvalOptions conditionColsOnto(EvalOptions o, SqlResult authored, SqlResult canonicalGold, List<String> notes) {
        List<Integer> cols = o.getConditionCols();
        if (cols == null || cols.isEmpty() || authored == null || canonicalGold == null) return o;
        List<String> before = authored.columnNames();
        List<String> after = canonicalGold.columnNames();
        if (before.equals(after)) return o;
        Set<String> beforeNames = new HashSet<>(before);
        Set<Integer> moved = new TreeSet<>();
        boolean unpivotedChosen = false;
        for (Integer c : cols) {
            if (c == null || c < 0 || c >= before.size()) continue;
            int at = after.indexOf(before.get(c));
            if (at >= 0) {
                moved.add(at);
            } else {
                unpivotedChosen = true;
            }
        }
        if (unpivotedChosen) {
            for (int i = 0; i < after.size(); i++) {
                if (!beforeNames.contains(after.get(i))) moved.add(i);
            }
        }
        if (moved.isEmpty()) return o;
        List<Integer> next = new ArrayList<>(moved);
        notes.add("condition_cols moved onto the unpivoted gold: " + cols + " -> " + next);
        return o.toBuilder().conditionCols(next).build();
    }

    /**
     * 층 1 이 gold 의 열을 바꿨으면(펴서 새 열이 생긴 경우) 저작된 SQL 의 열 이름으로 정한 plain 은 그 열을 가리키지 못한다 —
     * 같은 이름이 다른 열일 수 있어 비운다.
     */
    private static EvalOptions onShape(EvalOptions o, SqlResult authored, SqlResult canonicalGold) {
        if (o.getPlainColumns().isEmpty() || authored == null || canonicalGold == null) return o;
        return authored.columnNames().equals(canonicalGold.columnNames()) ? o : withoutPlainColumns(o);
    }

    private static EvalOptions withoutPlainColumns(EvalOptions o) {
        return o.getPlainColumns().isEmpty() ? o : o.toBuilder().plainColumns(List.of()).build();
    }

    private static EvalOptions withoutConditionCols(EvalOptions o) {
        return o.toBuilder().conditionCols(List.of()).build();
    }

    /** 로그에는 본문이 아니라 길이만 싣는다. null 은 0. */
    private static int bodyLength(String body) {
        return body == null ? 0 : body.length();
    }
}
