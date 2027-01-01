package com.daquv.quvi.service.eval.derive;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.UndecidableReason;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.service.eval.canon.ResultCanonicalizer;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.service.eval.spill.Spools;
import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.FunctionCatalog;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Avg;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Max;
import com.daquv.quvi.sqlast.exp.Min;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Sum;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Tuple;
import com.daquv.quvi.sqlast.exp.Window;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.ADDITIVITY;
import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.BASE_ROWSET;
import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.KEYS;
import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.MEASURE;
import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.NON_SUMMABLE;
import static com.daquv.quvi.dto.eval.UndecidableReason.Kind.SHAPE;
import static com.daquv.quvi.sqlast.AstNodes.aliasName;
import static com.daquv.quvi.sqlast.AstNodes.columnOf;
import static com.daquv.quvi.sqlast.AstNodes.hasRowLimitClause;
import static com.daquv.quvi.sqlast.AstNodes.outputName;
import static com.daquv.quvi.sqlast.AstNodes.projectionAlias;
import static com.daquv.quvi.sqlast.AstNodes.unwrap;
import static com.daquv.quvi.sqlast.AstNodes.unwrapSubquery;

/**
 * roll-up 검사 — 행 수가 다를 때 세밀한 쪽을 굵은 쪽의 묶음 키로 다시 합해 대조할 수 있는가.
 *
 * <p><b>화이트리스트가 기본값이다.</b> 여기 열거된 형태(SUM·COUNT·MIN·MAX·AVG·SUM/SUM 비율, 같은
 * 기반 행 집합, GROUP BY 키의 부분집합 관계)만 roll-up 하고, 그 밖은 전부 Undecidable로 보낸다.
 * 블랙리스트로 뒤집으면 열거하지 않은 형태가 조용히 통과한다 — 경계를 좁게 잡아 생기는 손해는 검토
 * 건이 하나 느는 것뿐이지만, 넓게 잡아 생기는 손해는 거짓 통과다.
 *
 * <p>⛔ 조인으로 부풀려진 결과를 roll-up 하면 중복 계산된 값이 나온다. 그래서 "필터가 같다" 가 아니라
 * <b>두 SQL 이 같은 FROM·JOIN·WHERE 를 갖는다</b> 를 전제조건으로 검사한다 — 같은 기반 행 집합을
 * 다른 키로 분할했을 때만 roll-up 이 성립한다. FROM 의 소스가 CTE·파생 테이블이면 이름이 아니라 본문의
 * 모양(컬럼 한정자·인용하지 않은 대소문자를 접은 비교 키)이 그 소스의 정체다. 집계가 CTE 안에 있고 바깥이
 * 읽기만 하는 블록은 벗기고 안쪽을 읽는다.
 *
 * <p>순수 함수. 가산성 조회({@link AdditivityLookup})는 읽기뿐이다.
 */
public final class ResultDerivability {

    /** 결과 컬럼이 되짚인 물리 (테이블, 컬럼) 의 가산성. 테이블을 모르면 null 을 넘긴다. 미선언은 empty. */
    @FunctionalInterface
    public interface AdditivityLookup {
        Optional<ColumnAdditivity> lookup(String table, String column);
    }

    public enum Kind {
        /** roll-up 이 논점이 아니다 — 묶음 키가 같거나 어느 쪽도 집계가 아니다. 원 판정(FAIL)을 유지한다. */
        NOT_APPLICABLE,
        UNDECIDABLE,
        /** {@code regrouped} 는 세밀한 쪽을 굵은 쪽 모양으로 다시 합한 결과다. */
        DERIVABLE
    }

    /**
     * @param reasons   UNDECIDABLE 의 이유들 — 종류가 사람이 할 일(SQL 재작성 / pred 확인 / 가산성 저작)을
     *                  가르고, 가산성 사유의 목록이 곧 저작 우선순위다
     * @param regrouped DERIVABLE 일 때 굵은 쪽 헤더 순서로 만든 roll-up 결과
     * @param sources   {@code regrouped} 의 열 자리 → 그 값을 만든 세밀한 쪽 열 자리들. 행 수만 센 열은 비었다
     */
    public record Outcome(Kind kind, Verdict.GrainDirection direction, List<UndecidableReason> reasons,
                          SqlResult regrouped, Map<Integer, Set<Integer>> sources) {
        static Outcome notApplicable() {
            return new Outcome(Kind.NOT_APPLICABLE, null, List.of(), null, Map.of());
        }

        public static Outcome undecidable(List<UndecidableReason> reasons) {
            return new Outcome(Kind.UNDECIDABLE, null, List.copyOf(reasons), null, Map.of());
        }

        public static Outcome undecidable(UndecidableReason.Kind kind, String reason) {
            return undecidable(List.of(new UndecidableReason(kind, reason)));
        }
    }

    private static final Set<String> TIME_HINTS = Set.of(
            "date", "dt", "ym", "yyyymm", "yyyy", "year", "month", "day", "time", "period", "일자", "년월", "월", "연도");

    private ResultDerivability() {
    }

    public static Outcome derive(String goldSql, String predSql, Dialect dialect,
                                 SqlResult gold, SqlResult pred, AdditivityLookup lookup) {
        return derive(goldSql, predSql, dialect, gold, pred, lookup, null);
    }

    /**
     * @param unfolded 정규화가 한쪽을 폈으면 그 열 배치 — 그쪽 결과는 저작된 투영과 하나씩 대응하지 않으므로 이것으로
     *                 읽는다. null 이면 양쪽 결과가 저작된 투영 모양이다
     */
    public static Outcome derive(String goldSql, String predSql, Dialect dialect,
                                 SqlResult gold, SqlResult pred, AdditivityLookup lookup,
                                 ResultCanonicalizer.Unfolded unfolded) {
        List<String> unreadable = new ArrayList<>();
        ResultCanonicalizer.Unfolded goldUnfolded = unfolded != null && !unfolded.pred() ? unfolded : null;
        ResultCanonicalizer.Unfolded predUnfolded = unfolded != null && unfolded.pred() ? unfolded : null;
        Side g = Side.read("gold", goldSql, gold, dialect, goldUnfolded, unreadable);
        Side p = Side.read("pred", predSql, pred, dialect, predUnfolded, unreadable);
        if (unreadable.isEmpty()) {
            // 라벨로 세운 축은 상대가 라벨을 실은 열이다 — 짝을 선언으로 지었으므로 같은 키다.
            if (goldUnfolded != null) g.bindLabelAxis(p, unreadable);
            if (predUnfolded != null) p.bindLabelAxis(g, unreadable);
        }
        List<String> blocked = new ArrayList<>(g.blockers);
        blocked.addAll(p.blockers);
        if (!unreadable.isEmpty()) {
            unreadable.addAll(blocked);
            return Outcome.undecidable(tagged(SHAPE, unreadable));
        }
        // 묶음 키가 같으면 roll-up 할 것이 없다 — 집계 후 필터·중복 제거가 있어도 답이 다른 것이지 Undecidable 이 아니다.
        // 차단 신호보다 먼저 묻는다: 뒤에 두면 pred 가 gold 와 같은 단위에 HAVING 을 붙인 오답이 Undecidable 로 빠진다.
        if (g.keys.equals(p.keys)) return Outcome.notApplicable();
        // 어느 쪽도 집계가 아니면 행 수 제한은 집계 후 필터가 아니다 — roll-up 이 논점이 아닌 채로 둔다.
        if (g.aggregated || p.aggregated) {
            blocked.addAll(g.rowLimits);
            blocked.addAll(p.rowLimits);
        }
        if (!blocked.isEmpty()) return Outcome.undecidable(tagged(SHAPE, blocked));
        if (!g.aggregated && !p.aggregated) return Outcome.notApplicable();
        List<UndecidableReason> reasons = new ArrayList<>();

        // B2 — 굵기 방향. 키 집합의 부분집합 관계만 인정한다.
        Side coarse;
        Side fine;
        Verdict.GrainDirection direction;
        if (g.aggregated && p.keys.containsAll(g.keys)) {
            coarse = g;
            fine = p;
            direction = Verdict.GrainDirection.PRED_FINER;
        } else if (p.aggregated && g.keys.containsAll(p.keys)) {
            coarse = p;
            fine = g;
            direction = Verdict.GrainDirection.PRED_COARSER;
        } else {
            return Outcome.undecidable(KEYS,
                    "묶음 키가 포함 관계가 아님: gold" + g.keyLabels + " vs pred" + p.keyLabels);
        }

        // 같은 기반 행 집합을 분할했는가 — FROM·JOIN·WHERE 가 같아야 한다.
        // 한쪽에만 JOIN 이 있으면 조인 대상 때문에 소스도 JOIN 도 당연히 다르다 — 그걸 BASE_ROWSET(pred 확인)으로
        // 내면 gold 의 fan-out 조인이 pred 결함으로 보인다. 조인한 쪽 SQL 을 다시 쓸 일(SHAPE)로 낸다.
        if (coarse.joins.isEmpty() != fine.joins.isEmpty()) {
            Side joining = coarse.joins.isEmpty() ? fine : coarse;
            reasons.add(reason(SHAPE, joining.label + " 에만 JOIN 이 있음 — 조인으로 부풀려진 행일 수 있어 roll-up 불가"));
        } else {
            if (!sameSources(coarse.tables, fine.tables)) {
                reasons.add(reason(BASE_ROWSET, "기반 행 집합이 다름 — FROM 의 소스가 다르거나 같은 이름의 CTE·파생 테이블 본문이 다름: "
                        + coarse.label + coarse.sourceDisplays + " vs " + fine.label + fine.sourceDisplays));
            }
            if (!coarse.joins.equals(fine.joins)) {
                reasons.add(reason(BASE_ROWSET, "JOIN 이 다름 — 기반 행 집합이 같은지 확인할 수 없음"));
            }
        }
        if (!Objects.equals(coarse.where, fine.where)) {
            reasons.add(reason(BASE_ROWSET, "WHERE 가 다름 — 기반 행 집합이 같은지 확인할 수 없음"));
        }
        // 펴기는 피벗식에 적힌 차원 값만 읽는다 — 그 값 목록이 숨은 조건이라, 그 축을 roll-up 으로 없애면 두 쪽이
        // 같은 행을 셌는지 구조로 확인되지 않는다. 축이 남는 roll-up 은 그 값들끼리 행 묶음으로 대조된다.
        if (fine.axisNorm != null && !coarse.keys.contains(fine.axisNorm)) {
            reasons.add(reason(BASE_ROWSET, fine.label + " 가 펴서 세운 축 '" + fine.axisLabel
                    + "' 은 피벗식에 적힌 값만 읽었음 — 그 축을 roll-up 으로 없애면 기반 행 집합이 같은지 확인할 수 없음"));
        }
        // 굵은 쪽의 키가 결과에 없으면 다시 합한 묶음을 굵은 쪽의 어느 행과 견줄지 알 수 없다.
        for (String hidden : coarse.unprojectedKeys.values()) {
            reasons.add(reason(SHAPE, coarse.label + " 의 묶음 키 '" + hidden + "' 이 결과에 없음 — 굵은 쪽 행을 가릴 수 없어 roll-up 불가"));
        }
        // 측정값 없이 묶기만 한 결과는 원래 행이 아니라 중복을 없앤 행이다 — 행을 세거나 합하면 값이 줄어든다.
        if (fine.block.aggregated && !fine.aggregated) {
            reasons.add(reason(SHAPE, fine.label + " 이 측정값 없이 GROUP BY 만 함(중복 제거)"));
        }
        if (!reasons.isEmpty()) return Outcome.undecidable(reasons);

        // roll-up 에서 빠지는 축 — 반가산 판정에 쓴다.
        Set<String> folded = new LinkedHashSet<>(fine.keys);
        folded.removeAll(coarse.keys);
        boolean foldsTime = fine.isTimeLike(folded);

        // B3·B5·B7 — 굵은 쪽 측정값마다 roll-up 방법을 화이트리스트에서 고른다.
        List<Regroup.Plan> plans = new ArrayList<>();
        Map<String, Integer> fineIndexByNorm = fine.indexByNorm();
        for (Projection key : coarse.projections) {
            if (key.measure) continue;
            Integer idx = fineIndexByNorm.get(key.norm);
            if (idx == null) {
                reasons.add(reason(SHAPE, "굵은 쪽 키 '" + key.label + "' 이 세밀한 쪽 투영에 없음"));
                continue;
            }
            plans.add(Regroup.Plan.key(key.index, idx));
        }
        for (Projection m : coarse.projections) {
            if (!m.measure) continue;
            Regroup.Plan plan = planMeasure(m, fine, fineIndexByNorm, coarse, lookup, foldsTime, reasons);
            if (plan != null) plans.add(plan);
        }
        if (!reasons.isEmpty()) return Outcome.undecidable(reasons);

        SqlResult regrouped = Regroup.apply(fine.result, coarse.result, plans);
        Map<Integer, Set<Integer>> sources = new LinkedHashMap<>();
        for (Regroup.Plan plan : plans) sources.put(plan.target(), plan.sources());
        return new Outcome(Kind.DERIVABLE, direction, List.of(), regrouped, sources);
    }

    // -- 측정값 화이트리스트 ------------------------------------------------

    private static Regroup.Plan planMeasure(Projection m, Side fine, Map<String, Integer> fineIndexByNorm,
                                            Side coarse, AdditivityLookup lookup, boolean foldsTime,
                                            List<UndecidableReason> reasons) {
        Expression e = unwrap(m.expr);
        if (e instanceof Sum sum) {
            return planSum(m, sum, fine, fineIndexByNorm, coarse, lookup, foldsTime, reasons);
        }
        if (e instanceof Count count) {
            return planCount(m, count, fine, fineIndexByNorm, coarse.dialect, reasons);
        }
        if (e instanceof Min || e instanceof Max) {
            return planMinMax(m, e, fine, fineIndexByNorm, coarse.dialect, reasons);
        }
        if (e instanceof Avg avg) {
            return planAvg(m, avg, fine, fineIndexByNorm, coarse, lookup, foldsTime, reasons);
        }
        return planRatio(m, e, fine, fineIndexByNorm, coarse, lookup, foldsTime, reasons);
    }

    private static Regroup.Plan planSum(Projection m, Sum sum, Side fine, Map<String, Integer> fineIndexByNorm,
                                        Side coarse, AdditivityLookup lookup, boolean foldsTime,
                                        List<UndecidableReason> reasons) {
        Column x = columnOf(sum.node("this"));
        if (x == null) return reject(reasons, m, "SUM 의 인자가 컬럼이 아님");
        Integer src = sourceIndex(fine, fineIndexByNorm, m.norm, x, coarse.dialect);
        if (src == null) return reject(reasons, m, "세밀한 쪽에 같은 SUM 이 없음");
        if (!additive(coarse, x, lookup, foldsTime, reasons, m)) return null;
        return Regroup.Plan.measure(m.index, src, Regroup.Op.SUM, null, 1d);
    }

    private static Regroup.Plan planCount(Projection m, Count count, Side fine, Map<String, Integer> fineIndexByNorm,
                                          Dialect dialect, List<UndecidableReason> reasons) {
        Expression arg = count.node("this");
        if (arg instanceof Distinct) {
            reasons.add(reason(SHAPE, "COUNT(DISTINCT) 는 roll-up 불가: " + m.label));
            return null;
        }
        boolean star = arg instanceof Star || arg == null;
        Column x = star ? null : columnOf(arg);
        if (!star && x == null) return reject(reasons, m, "COUNT 의 인자가 컬럼이 아님");
        if (fine.aggregated) {
            Integer src = fineIndexByNorm.get(m.norm);
            if (src == null) return reject(reasons, m, "세밀한 쪽에 같은 COUNT 가 없음");
            return Regroup.Plan.measure(m.index, src, Regroup.Op.SUM, null, 1d);
        }
        if (star) return Regroup.Plan.measure(m.index, -1, Regroup.Op.COUNT_ROWS, null, 1d);
        Integer src = fineIndexByNorm.get(norm(x, dialect));
        if (src == null) return reject(reasons, m, "세밀한 쪽에 컬럼 " + x.name() + " 이 없음");
        return Regroup.Plan.measure(m.index, src, Regroup.Op.COUNT_NON_NULL, null, 1d);
    }

    private static Regroup.Plan planMinMax(Projection m, Expression e, Side fine,
                                           Map<String, Integer> fineIndexByNorm, Dialect dialect,
                                           List<UndecidableReason> reasons) {
        Column x = columnOf(e.node("this"));
        if (x == null) return reject(reasons, m, "MIN/MAX 의 인자가 컬럼이 아님");
        Integer src = sourceIndex(fine, fineIndexByNorm, m.norm, x, dialect);
        if (src == null) return reject(reasons, m, "세밀한 쪽에 같은 MIN/MAX 가 없음");
        return Regroup.Plan.measure(m.index, src, e instanceof Min ? Regroup.Op.MIN : Regroup.Op.MAX, null, 1d);
    }

    private static Regroup.Plan planAvg(Projection m, Avg avg, Side fine, Map<String, Integer> fineIndexByNorm,
                                        Side coarse, AdditivityLookup lookup, boolean foldsTime,
                                        List<UndecidableReason> reasons) {
        Column x = columnOf(avg.node("this"));
        if (x == null) return reject(reasons, m, "AVG 의 인자가 컬럼이 아님");
        if (!additive(coarse, x, lookup, foldsTime, reasons, m)) return null;
        if (fine.aggregated) {
            String col = norm(x, coarse.dialect);
            Integer sumIdx = aggOver(fine, Sum.class, col, coarse.dialect);
            Integer cntIdx = aggOver(fine, Count.class, col, coarse.dialect);
            if (sumIdx == null || cntIdx == null) {
                return reject(reasons, m, "AVG 재계산에 필요한 SUM·COUNT 가 세밀한 쪽에 없음");
            }
            return Regroup.Plan.measure(m.index, sumIdx, Regroup.Op.AVG_FROM_SUM_COUNT, cntIdx, 1d);
        }
        Integer src = fineIndexByNorm.get(norm(x, coarse.dialect));
        if (src == null) return reject(reasons, m, "세밀한 쪽에 컬럼 " + x.name() + " 이 없음");
        return Regroup.Plan.measure(m.index, src, Regroup.Op.AVG_OF_ROWS, null, 1d);
    }

    /** SUM(a) / SUM(b), 리터럴 배수 허용. 그 밖의 모양은 화이트리스트 밖이다. */
    private static Regroup.Plan planRatio(Projection m, Expression e, Side fine,
                                          Map<String, Integer> fineIndexByNorm, Side coarse,
                                          AdditivityLookup lookup, boolean foldsTime,
                                          List<UndecidableReason> reasons) {
        Scaled ratio = stripLiteralMultiplier(e);
        if (ratio.expr() instanceof Div div) {
            // 곱셈·나눗셈은 왼쪽부터 묶인다 — `SUM(a) * 100 / SUM(b)` 는 (SUM(a) × 100) ÷ SUM(b) 라 배수가 분자에 붙는다.
            Scaled numerator = stripLiteralMultiplier(unwrap(div.left()));
            if (numerator.expr() instanceof Sum sa && unwrap(div.right()) instanceof Sum sb) {
                Column a = columnOf(sa.node("this"));
                Column b = columnOf(sb.node("this"));
                if (a == null || b == null) return reject(reasons, m, "비율의 분자·분모가 컬럼 SUM 이 아님");
                Integer ia = sourceIndex(fine, fineIndexByNorm, norm(sa, coarse.dialect), a, coarse.dialect);
                Integer ib = sourceIndex(fine, fineIndexByNorm, norm(sb, coarse.dialect), b, coarse.dialect);
                if (ia == null || ib == null) return reject(reasons, m, "비율의 분자·분모가 세밀한 쪽 결과에 실리지 않음");
                if (!additive(coarse, a, lookup, foldsTime, reasons, m)) return null;
                if (!additive(coarse, b, lookup, foldsTime, reasons, m)) return null;
                return Regroup.Plan.measure(m.index, ia, Regroup.Op.RATIO_OF_SUMS, ib,
                        ratio.scale() * numerator.scale());
            }
        }
        return reject(reasons, m, "화이트리스트 밖의 집계 형태");
    }

    private record Scaled(Expression expr, double scale) {}

    private static Scaled stripLiteralMultiplier(Expression e) {
        if (e instanceof Mul mul) {
            if (mul.right() instanceof Literal lit && !lit.isString()) {
                return new Scaled(unwrap(mul.left()), Double.parseDouble(lit.value()));
            }
            if (mul.left() instanceof Literal lit && !lit.isString()) {
                return new Scaled(unwrap(mul.right()), Double.parseDouble(lit.value()));
            }
        }
        return new Scaled(e, 1d);
    }

    private static Regroup.Plan reject(List<UndecidableReason> reasons, Projection m, String why) {
        reasons.add(reason(MEASURE, why + ": " + m.label));
        return null;
    }

    private static UndecidableReason reason(UndecidableReason.Kind kind, String text) {
        return new UndecidableReason(kind, text);
    }

    private static List<UndecidableReason> tagged(UndecidableReason.Kind kind, List<String> texts) {
        List<UndecidableReason> out = new ArrayList<>(texts.size());
        for (String t : texts) out.add(new UndecidableReason(kind, t));
        return out;
    }

    /**
     * 세밀한 쪽 투영 중 그 컬럼을 감싼 집계 하나의 자리. 없으면 null.
     *
     * <p>⛔ 찾는 식의 norm 을 {@code "sum(" + col + ")"} 처럼 문자열로 짓지 않는다 — norm 은 식의
     * 트리 덤프라 손으로 이어 붙인 문자열과 같아질 일이 없고, 그러면 세밀한 쪽에 SUM·COUNT 가
     * 멀쩡히 있어도 못 찾는다. 찾는 쪽이 아니라 있는 쪽을 훑어 모양으로 맞춘다.
     */
    private static Integer aggOver(Side fine, Class<? extends Expression> agg, String columnNorm,
                                   Dialect dialect) {
        for (Projection p : fine.projections) {
            Expression e = unwrap(p.expr);
            if (!agg.isInstance(e)) continue;
            Column x = columnOf(e.node("this"));
            if (x != null && columnNorm.equals(norm(x, dialect))) return p.index;
        }
        return null;
    }

    /** 세밀한 쪽이 집계면 같은 집계식, 아니면 그 컬럼 자체가 있어야 한다. */
    private static Integer sourceIndex(Side fine, Map<String, Integer> fineIndexByNorm, String aggNorm,
                                       Column x, Dialect dialect) {
        return fine.aggregated ? fineIndexByNorm.get(aggNorm) : fineIndexByNorm.get(norm(x, dialect));
    }

    private static boolean additive(Side side, Column x, AdditivityLookup lookup, boolean foldsTime,
                                    List<UndecidableReason> reasons, Projection m) {
        Physical phys = side.physicalOf(x).orElse(null);
        String where = phys != null ? phys.table() + "." + phys.column() : x.name();
        Optional<ColumnAdditivity> additivity = lookup == null || phys == null
                ? Optional.empty() : lookup.lookup(phys.table(), phys.column());
        if (additivity.isEmpty()) {
            reasons.add(reason(ADDITIVITY, "가산성 미선언: " + where));
            return false;
        }
        switch (additivity.get()) {
            case ADDITIVE -> {
                return true;
            }
            case SEMI_ADDITIVE -> {
                if (foldsTime) {
                    reasons.add(reason(NON_SUMMABLE, "반가산 값은 시간 축(결과에 없어 시간인지 확인할 수 없는 키 포함)을 빼고 roll-up 할 수 없음: " + where));
                    return false;
                }
                return true;
            }
            default -> {
                reasons.add(reason(NON_SUMMABLE, "비가산 값: " + where));
                return false;
            }
        }
    }

    // -- AST 보조 ------------------------------------------------------------

    /** 클래스로 승격되지 않은 방언 집계 — 이름으로만 집계인 줄 안다. */
    private static boolean hasAggregate(Expression e) {
        for (Expression node : e.walk()) {
            if (FunctionCatalog.isAggregate(node)) return true;
        }
        return false;
    }

    /** 사유에 실을 원문 표기. 비교는 {@link #norm} 으로, 표시는 이쪽으로 한다. */
    static String label(Expression e, Dialect dialect) {
        Expression inner = e instanceof Alias alias ? alias.node("this") : e;
        return inner == null ? "" : inner.sql(dialect);
    }

    /** 양쪽 투영을 맞추는 키 — 별칭은 사람이 고른 것이라 이름이 아니라 식의 모양으로 맞춘다. */
    static String norm(Expression e, Dialect dialect) {
        Expression inner = e instanceof Alias alias ? alias.node("this") : e;
        return inner == null ? "" : ComparisonKey.of(inner, dialect);
    }

    /**
     * @param norm  비교용 정규형 — 양쪽 투영을 맞추는 데만 쓴다
     * @param label 원문 표기 — 사유에 싣는다. 사람이 읽을 것이라 트리 덤프를 내보내지 않는다
     */
    private record Projection(int index, String norm, String label, boolean measure, Expression expr) {
    }

    private record Physical(String table, String column) {
    }

    /** FROM·JOIN 에 선 소스 하나 — 실테이블이거나 CTE·파생 테이블 본문이다. */
    private static final class Source {
        /** 이름이 아니라 본문이 CTE·파생 테이블의 정체다. */
        final SourceKey key;
        final String display;
        final String physical;
        /** 본문이 단일 SELECT 일 때만 — 집합 연산 본문은 되짚을 수 없어 불투명하게 둔다. */
        final Block body;

        private Source(SourceKey key, String display, String physical, Block body) {
            this.key = key;
            this.display = display;
            this.physical = physical;
            this.body = body;
        }

        // 인용한 이름을 접거나 한정자를 버리면 다른 schema 의 같은 이름 테이블이나 대소문자만 다른 인용 이름이
        // 같은 기반 행 집합이 된다 — 인용하지 않은 조각만 그 방언의 방향으로 접는다.
        static Source table(Table table, Dialect dialect) {
            Identifier name = table.identifier();
            String folded = name != null ? folded(name, dialect) : table.name().toLowerCase(Locale.ROOT);
            return new Source(new SourceKey(qualifiersOf(table, dialect), folded, List.of()),
                    table.name(), table.name(), null);
        }

        private static List<String> qualifiersOf(Table table, Dialect dialect) {
            List<String> qualifiers = new ArrayList<>();
            for (String slot : List.of("catalog", "db")) {
                if (table.node(slot) instanceof Identifier part) {
                    qualifiers.add(folded(part, dialect));
                }
            }
            return List.copyOf(qualifiers);
        }

        private static String folded(Identifier part, Dialect dialect) {
            if (part.quoted()) {
                return part.name();
            }
            Dialect.Folding folding = dialect == null ? Dialect.Folding.LOWER : dialect.unquotedFolding();
            return switch (folding) {
                case UPPER -> part.name().toUpperCase(Locale.ROOT);
                case NONE -> part.name();
                case LOWER -> part.name().toLowerCase(Locale.ROOT);
            };
        }

        static Source body(Expression body, String display, Map<String, Source> visibleCtes, Dialect dialect) {
            // 본문 안의 읽기 실패는 여기서 이유가 되지 않는다 — 되짚기가 막히면 물리 컬럼을 못 찾아
            // 가산성 미선언으로 떨어질 뿐이고, 그것이 안전한 쪽이다.
            Block block = body instanceof Select select
                    ? Block.of(select, visibleCtes, dialect, display, new ArrayList<>()) : null;
            List<List<String>> tableQualifiers = new ArrayList<>();
            String identity = identityOf(body, visibleCtes, dialect, tableQualifiers);
            return new Source(new SourceKey(List.of(), identity, List.copyOf(tableQualifiers)), display, null, block);
        }

        // 본문이 앞선 CTE 를 읽으면 그 자리를 이름이 아니라 그 CTE 의 정체로 바꿔 덤프한다 — 이름만 남기면
        // 끝 CTE 의 글은 같고 앞선 CTE 의 본문만 다른 두 SQL 이 같은 행 집합이 된다. 정체는 앞선 CTE 가 자기
        // 정체를 이미 담고 있어 몇 단이든 이어진다.
        // 덤프는 WHERE·JOIN 과 같은 비교 키라 컬럼 한정자와 인용하지 않은 대소문자가 접힌다. 테이블 한정자는 덤프에서
        // 떼어 테이블 자리 순서대로 tableQualifiers 에 모은다 — 바깥 테이블처럼 양쪽이 모두 적은 자리만 견주려고.
        // 테이블·파생 테이블의 별칭도 뗀다: 컬럼 한정자를 접은 뒤엔 별칭이 가리키던 것이 없고, 남기면 별칭만 다른
        // 두 본문이 다른 집합이 된다. 열 이름 목록이 붙은 별칭(`t(a, b)`)은 출력 이름을 바꾸므로 남긴다.
        private static String identityOf(Expression body, Map<String, Source> visibleCtes, Dialect dialect,
                                         List<List<String>> tableQualifiers) {
            Expression copy = body.copy();
            Set<String> own = new HashSet<>();
            for (CTE cte : copy.findAll(CTE.class)) {
                String name = aliasName(cte.node("alias"));
                if (name != null) own.add(name.toLowerCase(Locale.ROOT));
            }
            for (Expression node : copy.walk()) {
                if (node instanceof Subquery && node.node("alias") instanceof TableAlias alias
                        && alias.list("columns").isEmpty()) {
                    node.set("alias", null);
                }
                if (!(node instanceof Table table)) continue;
                if (table.node("alias") instanceof TableAlias alias && alias.list("columns").isEmpty()) {
                    table.set("alias", null);
                }
                if (table.node("db") == null && table.identifier() != null) {
                    String name = table.name().toLowerCase(Locale.ROOT);
                    Source read = own.contains(name) ? null : visibleCtes.get(name);
                    if (read != null) {
                        table.set("this", Identifier.of("cte:" + read.key.name(), true));
                        tableQualifiers.addAll(read.key.tableQualifiers());
                        continue;
                    }
                }
                tableQualifiers.add(qualifiersOf(table, dialect));
                table.set("catalog", null);
                table.set("db", null);
            }
            return ComparisonKey.of(copy, dialect);
        }
    }

    /** 한 SELECT 블록의 소스와 투영 — 컬럼을 본문으로 되짚어 물리 좌표를 찾는 데 쓴다. */
    private static final class Block {
        final Select select;
        final List<Source> sources = new ArrayList<>();
        final Map<String, Source> byAlias = new LinkedHashMap<>();
        final boolean aggregated;

        private Block(Select select) {
            this.select = select;
            boolean agg = select.node("group") != null;
            for (Expression e : select.projections()) {
                if (hasAggregate(e)) agg = true;
            }
            this.aggregated = agg;
        }

        static Block of(Select select, Map<String, Source> inheritedCtes, Dialect dialect, String label,
                        List<String> reasons) {
            Map<String, Source> visible = new LinkedHashMap<>(inheritedCtes);
            Expression with = select.node("with");
            if (with != null) {
                if (with.flag("recursive")) reasons.add(label + " 에 재귀 CTE 가 있음");
                for (Expression node : with.list("expressions")) {
                    String name = aliasName(node.node("alias"));
                    Expression body = unwrapSubquery(node.node("this"));
                    if (name == null || body == null) {
                        reasons.add(label + " 의 CTE 를 읽을 수 없음");
                        continue;
                    }
                    visible.put(name.toLowerCase(Locale.ROOT), Source.body(body, "cte " + name, visible, dialect));
                }
            }
            Block block = new Block(select);
            From from = select.from();
            if (from != null) block.register(from.node("this"), visible, dialect, label, reasons);
            for (Expression j : select.joins()) block.register(((Join) j).target(), visible, dialect, label, reasons);
            return block;
        }

        private void register(Expression source, Map<String, Source> visible, Dialect dialect, String label,
                              List<String> reasons) {
            if (source instanceof Table table && table.name() != null) {
                // 이름은 테이블 자리에 있지만 CTE 일 수 있다. 한정자(`s.t`)가 붙었으면 CTE 가 아니다.
                Source cte = table.node("db") == null ? visible.get(table.name().toLowerCase(Locale.ROOT)) : null;
                add(table.aliasOrName(), cte != null ? cte : Source.table(table, dialect));
                return;
            }
            if (source instanceof Subquery subquery) {
                Expression inner = unwrapSubquery(subquery);
                if (inner instanceof Select || inner instanceof SetOperation) {
                    String alias = aliasName(subquery.node("alias"));
                    add(alias, Source.body(inner, "derived " + (alias == null ? "" : alias), visible, dialect));
                    return;
                }
            }
            reasons.add(label + " 의 FROM 에 테이블·CTE·파생 테이블이 아닌 소스가 있음");
        }

        private void add(String alias, Source source) {
            sources.add(source);
            if (alias != null) byAlias.put(alias.toLowerCase(Locale.ROOT), source);
        }

        Expression projectionNamed(String name) {
            for (Expression e : select.projections()) {
                String n = outputName(e);
                if (n != null && n.equalsIgnoreCase(name)) return e;
            }
            return null;
        }

        Source sourceOf(Column c) {
            String q = c.qualifier();
            if (q != null) return byAlias.get(q.toLowerCase(Locale.ROOT));
            return sources.size() == 1 ? sources.get(0) : null;
        }

        /** 컬럼을 CTE·파생 테이블 본문으로 되짚어 물리 (테이블, 컬럼) 을 찾는다. 식을 거치면 empty. */
        Optional<Physical> physicalOf(Column c) {
            Source src = sourceOf(c);
            if (src == null) return Optional.empty();
            if (src.physical != null) return Optional.of(new Physical(src.physical, c.name()));
            if (src.body == null) return Optional.empty();
            Column inner = columnOf(src.body.projectionNamed(c.name()));
            return inner == null ? Optional.empty() : src.body.physicalOf(inner);
        }

        /** 소스 하나를 조건·조인·집계 없이 그대로 읽기만 하는 블록인가. */
        boolean isPassThrough() {
            if (sources.size() != 1 || sources.get(0).body == null || aggregated) return false;
            if (select.where() != null || !select.joins().isEmpty() || select.isDistinct()) return false;
            for (Expression e : select.projections()) {
                if (!(e instanceof Star) && columnOf(e) == null) return false;
            }
            return true;
        }
    }

    // 탐욕 짝짓기라 드물게 같은 집합을 다르다고 볼 수 있다 — 그 쪽은 Undecidable 로 떨어질 뿐 거짓 통과가 아니다.
    private static boolean sameSources(Set<SourceKey> a, Set<SourceKey> b) {
        if (a.size() != b.size()) return false;
        List<SourceKey> rest = new ArrayList<>(b);
        List<SourceKey> ordered = new ArrayList<>(a);
        ordered.sort(Comparator.comparingInt((SourceKey k) -> k.qualifiers().size()).reversed());
        for (SourceKey x : ordered) {
            SourceKey match = null;
            for (SourceKey y : rest) {
                if (x.sameAs(y)) {
                    match = y;
                    break;
                }
            }
            if (match == null) return false;
            rest.remove(match);
        }
        return true;
    }

    /**
     * 소스의 정체 — 실테이블은 접은 한정자(catalog·schema, 왼쪽부터)와 접은 이름, 본문은 테이블 한정자를 뗀 비교 키와
     * 그 본문이 읽는 테이블마다의 접은 한정자(덤프 안 테이블 자리 순서).
     * 한정자는 양쪽이 모두 적은 자리만 견준다: name resolution 은 Semantic Layer 이름으로 쓴 쪽에만 접두를 끼우므로,
     * 맨 물리 이름으로 쓴 gold 와 접두가 붙은 pred 가 같은 테이블을 읽어도 한정자 수가 다르다.
     */
    private record SourceKey(List<String> qualifiers, String name, List<List<String>> tableQualifiers) {
        boolean sameAs(SourceKey other) {
            if (!name.equals(other.name) || !sameSuffix(qualifiers, other.qualifiers)) return false;
            // 덤프가 같으면 테이블 자리도 같은 순서로 같은 수만큼 있다.
            if (tableQualifiers.size() != other.tableQualifiers.size()) return false;
            for (int i = 0; i < tableQualifiers.size(); i++) {
                if (!sameSuffix(tableQualifiers.get(i), other.tableQualifiers.get(i))) return false;
            }
            return true;
        }

        private static boolean sameSuffix(List<String> a, List<String> b) {
            int shared = Math.min(a.size(), b.size());
            return a.subList(a.size() - shared, a.size()).equals(b.subList(b.size() - shared, b.size()));
        }
    }

    /**
     * 한쪽 SQL 의 읽어낸 모양. 묶음 키를 읽을 수 없게 만드는 신호는 {@code reasons} 에, 키는 읽히지만 roll-up 을
     * 막는 신호는 {@link #blockers} 에 쌓인다(B4).
     */
    private static final class Side {
        final String label;
        final SqlResult result;
        final Dialect dialect;
        final List<String> blockers = new ArrayList<>();
        /** 결과 행을 자르는 행 수 제한 — 어느 한쪽이라도 집계일 때만 roll-up 을 막는다. */
        final Set<String> rowLimits = new LinkedHashSet<>();
        final List<Projection> projections = new ArrayList<>();
        final Set<String> keys = new TreeSet<>();
        /** {@link #keys} 와 같은 묶음의 원문 표기 — 사유에만 쓴다. */
        final Set<String> keyLabels = new TreeSet<>();
        /** {@link #keys} 중 GROUP BY 에만 있고 결과 열에는 없는 것 — 비교용 정규형 → 원문 표기. */
        final Map<String, String> unprojectedKeys = new LinkedHashMap<>();
        final Set<SourceKey> tables = new LinkedHashSet<>();
        final List<String> sourceDisplays = new ArrayList<>();
        final List<String> joins = new ArrayList<>();
        /** 정규화가 이쪽을 폈으면 그 열 배치, 아니면 null. */
        final ResultCanonicalizer.Unfolded unfolded;
        /** 펴서 만든 축의 키 — 편 쪽에서만 채워진다. */
        String axisNorm;
        String axisLabel;
        Block block;
        String where;
        boolean aggregated;

        private Side(String label, SqlResult result, Dialect dialect, ResultCanonicalizer.Unfolded unfolded) {
            this.label = label;
            this.result = result;
            this.dialect = dialect;
            this.unfolded = unfolded;
        }

        static Side read(String label, String sql, SqlResult result, Dialect dialect,
                         ResultCanonicalizer.Unfolded unfolded, List<String> reasons) {
            Side side = new Side(label, result, dialect, unfolded);
            Expression parsed;
            try {
                parsed = SqlAst.parseOne(sql, dialect);
            } catch (RuntimeException e) {
                reasons.add(label + " SQL 을 읽을 수 없음: " + e.getMessage());
                return side;
            }
            if (!(unwrapSubquery(parsed) instanceof Select select)) {
                reasons.add(label + " 은 단일 SELECT 가 아님(집합 연산)");
                return side;
            }
            List<String> local = new ArrayList<>();
            Block block = Block.of(select, Map.of(), dialect, label, local);
            if (local.isEmpty()) side.read(block, null, local);
            reasons.addAll(local);
            return side;
        }

        /**
         * @param outerNames 바깥 블록이 이 블록을 그대로 읽을 때 결과 열 순서대로의 출력 이름. 직접 읽는
         *                   블록이면 null — 결과 열이 곧 투영 순서다.
         */
        private void read(Block block, List<String> outerNames, List<String> reasons) {
            // 바깥을 벗기기 전에 본다 — 읽기만 하는 바깥에 붙은 제한도 결과 행을 자른다.
            if (isRowLimited(block.select)) rowLimits.add(label + " 에 행 수 제한이 있음(결과 행이 잘림)");
            // 집계는 CTE 안에, 바깥은 읽어서 정렬만 하는 모양 — 바깥을 벗기고 안쪽을 읽는다.
            if (block.isPassThrough()) {
                read(block.sources.get(0).body, passThroughNames(block, outerNames), reasons);
                return;
            }
            collectBlockers(block, reasons);
            List<Projection> ordered = inResultOrder(classifyProjections(block.select, reasons), outerNames, reasons);
            int expected = outerNames == null ? block.select.projections().size() : outerNames.size();
            if (unfolded != null) {
                ordered = unfoldedLayout(ordered, expected);
                expected = expected - unfolded.folded().size() + 1 + unfolded.measureColumns();
            }
            if (result == null || expected != result.columnCount()) {
                reasons.add(label + " 의 투영 수와 결과 컬럼 수가 다름");
            }
            for (Projection p : ordered) add(p);
            addUnprojectedKeys(block.select);
            recordBase(block);
        }

        /** 괄호 친 질의 뒤의 제한({@code (SELECT …) LIMIT 3})은 SELECT 가 아니라 그 괄호에 실린다. */
        private static boolean isRowLimited(Select select) {
            if (hasRowLimitClause(select)) return true;
            for (Expression at = select.parent(); at instanceof Subquery; at = at.parent()) {
                if (hasRowLimitClause(at)) return true;
            }
            return false;
        }

        /** 투영하지 않은 GROUP BY 키도 행을 가른다 — 투영만 읽으면 더 세밀한 쪽이 같은 단위로 보인다. */
        private void addUnprojectedKeys(Select select) {
            Expression group = select.node("group");
            if (group == null) return;
            Map<String, Expression> grouping = groupKeys(group, select);
            List<Expression> subtotals = new ArrayList<>(group.list("rollup"));
            subtotals.addAll(group.list("cube"));
            subtotals.addAll(group.list("grouping_sets"));
            for (Expression subtotal : subtotals) {
                for (Expression axis : flatten(subtotal.list("expressions"))) grouping.putIfAbsent(norm(axis, dialect), axis);
            }
            for (Map.Entry<String, Expression> key : grouping.entrySet()) {
                // 상수로 묶는 것은 행을 가르지 않는다.
                if (keys.contains(key.getKey()) || key.getValue().findAll(Column.class).isEmpty()) continue;
                if (!subtotals.isEmpty()) {
                    // COALESCE(k, '합계')·GROUPING(k) 로 실린 축은 결과에서 소계 행을 가릴 수 있다.
                    if (isReadByProjection(key.getKey())) continue;
                    blockers.add(label + " 의 소계 축 '" + label(key.getValue(), dialect) + "' 이 결과에 없어 소계 행을 가릴 수 없음");
                }
                keys.add(key.getKey());
                keyLabels.add(label(key.getValue(), dialect));
                unprojectedKeys.put(key.getKey(), label(key.getValue(), dialect));
            }
        }

        private boolean isReadByProjection(String keyNorm) {
            for (Projection p : projections) {
                for (Expression node : p.expr.walk()) {
                    if (keyNorm.equals(norm(node, dialect))) return true;
                }
            }
            return false;
        }

        private void add(Projection p) {
            projections.add(p);
            if (p.measure) aggregated = true;
            else {
                keys.add(p.norm);
                keyLabels.add(p.label);
            }
        }

        /**
         * 편 결과의 열 배치로 투영을 다시 놓는다 — 행으로 내린 자리는 빠지고 남은 투영이 앞으로 당겨지며, 그 뒤에 축(키)과
         * 세로로 쓴 측정값이 붙는다. 라벨 축은 상대를 읽은 뒤 {@link #bindLabelAxis} 가 붙인다.
         */
        private List<Projection> unfoldedLayout(List<Projection> authored, int width) {
            List<Projection> out = new ArrayList<>();
            int k = 0;
            for (int i = 0; i < width; i++) {
                if (unfolded.folded().contains(i)) continue;
                Projection p = projectionAt(authored, i);
                if (p != null) {
                    // 펴기 전의 측정값은 축의 값마다 같은 칸이 되풀이된 것이라, 그 축 단위의 값으로 합하면 부풀려진다.
                    if (p.measure) blockers.add(label + " 의 측정값 '" + p.label + "' 은 펴서 만든 축마다 되풀이됨");
                    out.add(new Projection(k, p.norm, p.label, p.measure, p.expr));
                }
                k++;
            }
            if (unfolded.axis() != null) {
                axisNorm = norm(unfolded.axis(), dialect);
                axisLabel = label(unfolded.axis(), dialect);
                out.add(new Projection(k, axisNorm, axisLabel, false, unfolded.axis()));
            }
            k++;
            for (int m = 0; m < unfolded.measureColumns(); m++) {
                if (m < unfolded.measures().size()) {
                    Expression e = unfolded.measures().get(m);
                    out.add(new Projection(k + m, norm(e, dialect), label(e, dialect), true, e));
                } else {
                    // 라벨로 세운 측정값은 열마다 다른 소스·조건을 센 것이라 한 집계식으로 읽을 수 없다.
                    aggregated = true;
                    blockers.add(label + " 이 라벨로 세운 측정값은 열마다 다른 소스·조건을 센 것이라 roll-up 불가");
                    break;
                }
            }
            return out;
        }

        private static Projection projectionAt(List<Projection> all, int index) {
            for (Projection p : all) {
                if (p.index == index) return p;
            }
            return null;
        }

        /** 라벨로 세운 축의 키를 상대 결과에서 라벨이 실린 열의 키로 붙인다 — 그 열이 키로 읽히지 않으면 읽을 수 없다. */
        void bindLabelAxis(Side other, List<String> reasons) {
            if (unfolded.axis() != null) return;
            Projection at = projectionAt(other.projections, unfolded.axisAtOther());
            if (at == null || at.measure) {
                reasons.add(label + " 이 라벨로 세운 축이 " + other.label + " 의 묶음 키로 읽히지 않음");
                return;
            }
            axisNorm = at.norm;
            axisLabel = at.label;
            add(new Projection(result.columnCount() - unfolded.measureColumns() - 1, at.norm, at.label, false,
                    at.expr));
        }

        /** 그대로 읽는 블록의 결과 열이 안쪽 블록에서 갖는 출력 이름들 — 결과 열 순서대로. */
        private static List<String> passThroughNames(Block block, List<String> outerNames) {
            if (outerNames != null) {
                // 두 겹 이상 그대로 읽는 경우 — 바깥이 고른 이름을 이 블록의 이름으로 다시 잇는다.
                List<String> mapped = new ArrayList<>();
                for (String outer : outerNames) {
                    Column c = columnOf(block.projectionNamed(outer));
                    mapped.add(c == null ? null : c.name());
                }
                return mapped;
            }
            Block inner = block.sources.get(0).body;
            List<String> names = new ArrayList<>();
            for (Expression e : block.select.projections()) {
                if (e instanceof Star) {
                    for (Expression ie : inner.select.projections()) names.add(outputName(ie));
                } else {
                    names.add(columnOf(e).name());
                }
            }
            return names;
        }

        /** 결과 행이 기반 행 집합의 분할이 아니게 만드는 모양 — 집계 후 처리·중복 제거·서브쿼리·윈도우. */
        private void collectBlockers(Block block, List<String> reasons) {
            Select select = block.select;
            for (Source s : block.sources) {
                if (s.body != null && s.body.aggregated) {
                    // 집계하지 않는 바깥은 안쪽 측정값을 컬럼으로 읽어 키로 센다 — 그 키로는 "같은 키" 를 물을 수 없다.
                    (block.aggregated ? blockers : reasons)
                            .add(label + " 이 집계된 CTE·파생 테이블 위에 다시 조건·조인·집계를 건다 — 집계 후 처리");
                }
            }
            if (select.isDistinct()) blockers.add(label + " 이 SELECT DISTINCT 임(중복 제거)");
            if (select.node("having") != null) blockers.add(label + " 에 HAVING 이 있음(집계 후 필터)");
            for (Expression e : select.projections()) {
                if (!e.findAll(Subquery.class).isEmpty()) blockers.add(label + " 의 투영에 서브쿼리가 있음");
                if (!e.findAll(Window.class).isEmpty()) blockers.add(label + " 에 윈도우 함수가 있음");
            }
        }

        /** 투영을 투영 순서대로 키·측정값으로 가른다. SELECT * 는 빠지고 이유가 된다. */
        private List<Projection> classifyProjections(Select select, List<String> reasons) {
            List<Expression> exprs = select.projections();
            // GROUP BY 에 없는 투영은 집계다 — 이름을 모르는 방언 집계 함수(Anonymous)도 여기서 잡힌다.
            // 집계를 놓치면 그 쪽이 "행별 결과" 로 보여 roll-up 이 논점 밖으로 빠지고, 그 결과는 FAIL 이다.
            Expression group = select.node("group");
            Set<String> groupNorms = group == null ? null : groupKeys(group, select).keySet();
            List<Projection> all = new ArrayList<>();
            for (int i = 0; i < exprs.size(); i++) {
                Expression e = exprs.get(i);
                if (e instanceof Star || (e instanceof Column c && c.node("this") instanceof Star)) {
                    reasons.add(label + " 에 SELECT * 가 있음");
                    continue;
                }
                String n = norm(e, dialect);
                boolean measure = hasAggregate(e)
                        || (groupNorms != null && !groupNorms.contains(n));
                all.add(new Projection(i, n, label(e, dialect), measure, e));
            }
            return all;
        }

        /** GROUP BY 식들 — 비교용 정규형 → 식. 위치 참조({@code GROUP BY 1})와 투영 별칭은 그 투영으로 푼다. */
        private Map<String, Expression> groupKeys(Expression group, Select select) {
            List<Expression> exprs = select.projections();
            List<Expression> items = flatten(group.list("expressions"));
            Set<String> written = new HashSet<>();
            for (Expression g : items) written.add(norm(g, dialect));
            Map<String, Expression> out = new LinkedHashMap<>();
            for (Expression g : items) {
                Expression key = g;
                if (g instanceof Literal lit && !lit.isString()) {
                    int pos = (int) Double.parseDouble(lit.value()) - 1;
                    if (pos < 0 || pos >= exprs.size()) continue;
                    key = exprs.get(pos);
                } else if (g instanceof Column c && c.qualifier() == null) {
                    Alias named = projectionAlias(select, c.name());
                    if (named != null && isGroupedByAlias(c, named, written)) key = named;
                }
                out.putIfAbsent(norm(key, dialect), key);
            }
            return out;
        }

        // 같은 이름의 입력 컬럼이 있으면 방언 대부분이 그쪽을 먼저 본다 — 투영이 그 이름의 컬럼을 읽거나, 상수·집계이거나,
        // 이미 다른 키로 묶였으면 별칭이 아니라 입력 컬럼으로 읽는다.
        private boolean isGroupedByAlias(Column c, Alias named, Set<String> written) {
            if (hasAggregate(named) || written.contains(norm(named, dialect))) return false;
            List<Column> read = named.node("this").findAll(Column.class);
            return !read.isEmpty() && read.stream().noneMatch(r -> c.name().equalsIgnoreCase(r.name()));
        }

        /** {@code GROUP BY (a, b)} 는 키 둘이다. */
        private static List<Expression> flatten(List<Expression> items) {
            List<Expression> out = new ArrayList<>();
            for (Expression item : items) {
                if (item instanceof Tuple tuple) out.addAll(flatten(tuple.list("expressions")));
                else if (item instanceof Paren paren) out.addAll(flatten(List.of(paren.node("this"))));
                else out.add(item);
            }
            return out;
        }

        /** 결과 열 순서로 투영을 잇는다 — 바깥이 그대로 읽었으면 바깥이 고른 순서다. */
        private List<Projection> inResultOrder(List<Projection> all, List<String> outerNames, List<String> reasons) {
            if (outerNames == null) return all;
            List<Projection> ordered = new ArrayList<>();
            for (int i = 0; i < outerNames.size(); i++) {
                String name = outerNames.get(i);
                Projection found = lastNamed(all, name);
                if (found == null) {
                    reasons.add(label + " 의 바깥 투영 '" + name + "' 이 안쪽 투영에 없음");
                    continue;
                }
                ordered.add(new Projection(i, found.norm, found.label, found.measure, found.expr));
            }
            return ordered;
        }

        private static Projection lastNamed(List<Projection> all, String name) {
            if (name == null) return null;
            Projection found = null;
            for (Projection p : all) {
                String out = outputName(p.expr);
                if (out != null && out.equalsIgnoreCase(name)) found = p;
            }
            return found;
        }

        /** 기반 행 집합을 견줄 소스·JOIN·WHERE 의 정규형을 남긴다. */
        private void recordBase(Block block) {
            Select select = block.select;
            this.block = block;
            for (Source s : block.sources) {
                tables.add(s.key);
                sourceDisplays.add(s.display);
            }
            for (Expression j : select.joins()) {
                joins.add(joinKey((Join) j));
            }
            Expression where = select.where();
            this.where = where == null ? null : norm(where.node("this"), dialect);
        }

        /** 어떤 행이 붙는지를 정하는 것 전부 — 방향·종류·ON·USING·방언 수식어. 읽지 못하는 모양은 다르게 보여 BASE_ROWSET 이 된다. */
        private String joinKey(Join join) {
            String side = lower(join.string("side"));
            String kind = lower(join.string("kind"));
            // INNER·OUTER 는 있으나 없으나 같은 행이 붙는다 — LEFT OUTER == LEFT, INNER JOIN ON == JOIN ON.
            if ("inner".equals(kind) || "outer".equals(kind)) kind = "";
            Expression on = join.on();
            List<String> using = new ArrayList<>();
            for (Expression column : join.list("using")) using.add(norm(column, dialect));
            Collections.sort(using);
            // 쉼표 조인은 방언에 따라 kind 가 비어 있거나 CROSS 다 — CROSS JOIN 과 같은 행 집합이다.
            if (kind.isEmpty() && side.isEmpty() && on == null && using.isEmpty() && !join.flag("array")) kind = "cross";
            List<String> arrayOf = new ArrayList<>();
            if (join.flag("array")) {
                for (Expression e : join.list("expressions")) arrayOf.add(norm(e, dialect));
            }
            return side + ":" + kind + ":" + lower(join.string("modifier")) + ":" + (on == null ? "" : norm(on, dialect))
                    + ":" + using + ":" + (join.flag("array") ? "array" + arrayOf : "");
        }

        private static String lower(String s) {
            return s == null ? "" : s.toLowerCase(Locale.ROOT);
        }

        Map<String, Integer> indexByNorm() {
            Map<String, Integer> out = new LinkedHashMap<>();
            for (Projection p : projections) out.putIfAbsent(p.norm, p.index);
            return out;
        }

        /** 결과 컬럼이 되짚인 물리 (테이블, 컬럼). CTE·파생 테이블을 식으로 거쳤으면 empty. */
        Optional<Physical> physicalOf(Column c) {
            return block == null ? Optional.empty() : block.physicalOf(c);
        }

        /** roll-up 에서 빠지는 키 중 하나라도 시간처럼 보이면 시간 축을 빼는 roll-up 으로 본다 — 반가산 판정은 보수적으로. */
        boolean isTimeLike(Set<String> foldedNorms) {
            // 결과에 없는 키는 열 타입을 읽을 수 없어 시간 축이 아니라고 확인되지 않는다.
            if (!Collections.disjoint(foldedNorms, unprojectedKeys.keySet())) return true;
            for (Projection p : projections) {
                if (p.measure || !foldedNorms.contains(p.norm)) continue;
                ColumnType type = result != null && p.index < result.columnCount()
                        ? result.columns().get(p.index).type() : null;
                if (type == ColumnType.DATE || type == ColumnType.TIME || type == ColumnType.TIMESTAMP
                        || type == ColumnType.TIMESTAMP_TZ) {
                    return true;
                }
                String lower = p.norm.toLowerCase(Locale.ROOT);
                for (String hint : TIME_HINTS) {
                    if (lower.contains(hint)) return true;
                }
            }
            return false;
        }
    }

    /** B6 — 세밀한 결과를 굵은 쪽 모양으로 다시 합한다. */
    static final class Regroup {
        enum Op { SUM, COUNT_ROWS, COUNT_NON_NULL, MIN, MAX, AVG_FROM_SUM_COUNT, AVG_OF_ROWS, RATIO_OF_SUMS }

        /** @param target 굵은 쪽 컬럼 인덱스 · @param source 세밀한 쪽 컬럼 인덱스(키·측정값) */
        record Plan(int target, int source, Op op, Integer source2, double scale, boolean key) {
            static Plan key(int target, int source) {
                return new Plan(target, source, null, null, 1d, true);
            }

            static Plan measure(int target, int source, Op op, Integer source2, double scale) {
                return new Plan(target, source, op, source2, scale, false);
            }

            Set<Integer> sources() {
                Set<Integer> out = new LinkedHashSet<>();
                if (source >= 0) out.add(source);
                if (source2 != null) out.add(source2);
                return out;
            }
        }

        private static final class Acc {
            BigDecimal sum = BigDecimal.ZERO;
            BigDecimal sum2 = BigDecimal.ZERO;
            long count;
            Object min;
            Object max;
        }

        /**
         * 묶음은 세밀한 쪽에 처음 나온 순서로 선다. 키 칸은 그 묶음의 첫 행 값이고, 누적은 행 순서대로 한다 — MIN·MAX 는
         * 같다고 견주는 두 값(1.0 과 1.00) 중 먼저 온 것을 남긴다.
         */
        static SqlResult apply(SqlResult fine, SqlResult coarse, List<Plan> plans) {
            List<Plan> keys = plans.stream().filter(Plan::key).toList();
            int k = keys.size();
            SpillScope scope = Spools.scopeOf(fine.rows(), coarse.rows());
            // (묶음 키…, 원래 자리, 행 칸…) 을 키 순으로 줄 세워 묶음마다 한 번에 누적한다 — 묶음 수만큼의 누적기를
            // 한꺼번에 들지 않는다.
            List<Object[]> keyed = Spools.newRows(scope);
            long seq = 0;
            try (Cursor<Object[]> c = Cursor.of(fine.rows())) {
                while (c.hasNext()) {
                    Object[] row = c.next();
                    int width = row == null ? 0 : row.length;
                    Object[] rec = new Object[k + 2 + width];
                    for (int i = 0; i < k; i++) rec[i] = canonicalKey(cell(row, keys.get(i).source()));
                    rec[k] = seq++;
                    rec[k + 1] = row == null ? -1 : width;
                    if (row != null) System.arraycopy(row, 0, rec, k + 2, width);
                    keyed.add(rec);
                }
            }
            List<Object[]> byKey = Spools.sortRows(keyed, byKeysThenSeq(k), scope);
            Spools.discard(keyed);

            List<ColumnHeader> columns = coarse.columns();
            // (묶음의 첫 자리, 결과 행) — 첫 자리 순으로 되돌린다.
            List<Object[]> groups = Spools.newRows(scope);
            try (Cursor<Object[]> c = Cursor.of(byKey)) {
                Object[] firstRec = null;
                Object[] firstRow = null;
                Map<Integer, Acc> byTarget = null;
                while (c.hasNext()) {
                    Object[] rec = c.next();
                    Object[] row = rowOf(rec, k);
                    if (firstRec == null || !sameKeys(firstRec, rec, k)) {
                        if (firstRec != null) groups.add(groupRow(firstRec[k], firstRow, byTarget, plans, columns));
                        firstRec = rec;
                        firstRow = row;
                        byTarget = new LinkedHashMap<>();
                    }
                    for (Plan p : plans) {
                        if (p.key()) continue;
                        Acc acc = byTarget.computeIfAbsent(p.target(), t -> new Acc());
                        accumulate(acc, p, row);
                    }
                }
                if (firstRec != null) groups.add(groupRow(firstRec[k], firstRow, byTarget, plans, columns));
            } finally {
                Spools.discard(byKey);
            }
            List<Object[]> ordered = Spools.sortRows(groups, Comparator.comparingLong(g -> (Long) g[0]), scope);
            Spools.discard(groups);
            List<Object[]> out = Spools.newRows(scope);
            try (Cursor<Object[]> c = Cursor.of(ordered)) {
                while (c.hasNext()) {
                    Object[] g = c.next();
                    out.add(Arrays.copyOfRange(g, 1, g.length));
                }
            } finally {
                Spools.discard(ordered);
            }
            return new SqlResult(columns, out);
        }

        private static Object[] groupRow(Object firstSeq, Object[] firstRow, Map<Integer, Acc> byTarget,
                                         List<Plan> plans, List<ColumnHeader> columns) {
            Object[] g = new Object[columns.size() + 1];
            g[0] = firstSeq;
            for (Plan p : plans) {
                g[p.target() + 1] = p.key() ? cell(firstRow, p.source()) : finish(byTarget.get(p.target()), p);
            }
            return g;
        }

        private static Object[] rowOf(Object[] rec, int k) {
            int width = (Integer) rec[k + 1];
            return width < 0 ? null : Arrays.copyOfRange(rec, k + 2, k + 2 + width);
        }

        private static boolean sameKeys(Object[] a, Object[] b, int k) {
            for (int i = 0; i < k; i++) {
                if (!Objects.equals(a[i], b[i])) return false;
            }
            return true;
        }

        // 키는 canonicalKey 가 낸 문자열이거나 NULL — 동률이 곧 같은 키다(묶음을 가르던 List.equals 와 같다).
        private static Comparator<Object[]> byKeysThenSeq(int k) {
            Comparator<String> text = Comparator.nullsFirst(Comparator.naturalOrder());
            return (a, b) -> {
                for (int i = 0; i < k; i++) {
                    int c = text.compare((String) a[i], (String) b[i]);
                    if (c != 0) return c;
                }
                return Long.compare((Long) a[k], (Long) b[k]);
            };
        }

        private static void accumulate(Acc acc, Plan p, Object[] row) {
            switch (p.op()) {
                case COUNT_ROWS -> acc.count++;
                case COUNT_NON_NULL -> {
                    if (cell(row, p.source()) != null) acc.count++;
                }
                case SUM, AVG_OF_ROWS -> {
                    BigDecimal v = number(cell(row, p.source()));
                    if (v != null) {
                        acc.sum = acc.sum.add(v);
                        acc.count++;
                    }
                }
                case AVG_FROM_SUM_COUNT, RATIO_OF_SUMS -> {
                    BigDecimal a = number(cell(row, p.source()));
                    BigDecimal b = number(cell(row, p.source2()));
                    if (a != null) acc.sum = acc.sum.add(a);
                    if (b != null) acc.sum2 = acc.sum2.add(b);
                }
                case MIN, MAX -> {
                    Object v = cell(row, p.source());
                    if (v == null) return;
                    if (acc.min == null || compare(v, acc.min) < 0) acc.min = v;
                    if (acc.max == null || compare(v, acc.max) > 0) acc.max = v;
                }
            }
        }

        private static Object finish(Acc acc, Plan p) {
            if (acc == null) return null;
            return switch (p.op()) {
                case SUM -> acc.count == 0 ? null : acc.sum;
                case COUNT_ROWS, COUNT_NON_NULL -> acc.count;
                case MIN -> acc.min;
                case MAX -> acc.max;
                case AVG_OF_ROWS -> acc.count == 0 ? null : acc.sum.doubleValue() / acc.count;
                case AVG_FROM_SUM_COUNT, RATIO_OF_SUMS -> acc.sum2.signum() == 0 ? null
                        : acc.sum.doubleValue() / acc.sum2.doubleValue() * p.scale();
            };
        }

        private static Object cell(Object[] row, int idx) {
            return row != null && idx >= 0 && idx < row.length ? row[idx] : null;
        }

        private static BigDecimal number(Object v) {
            if (v == null) return null;
            if (v instanceof BigDecimal bd) return bd;
            if (v instanceof Number n) return new BigDecimal(n.toString());
            try {
                return new BigDecimal(v.toString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        /** 키 동등성 — 수는 값으로, 나머지는 문자열로. {@code 1} 과 {@code 1.0} 은 같은 키다. */
        private static Object canonicalKey(Object v) {
            if (v == null) return null;
            BigDecimal n = v instanceof Number ? number(v) : null;
            return n != null ? n.stripTrailingZeros().toPlainString() : v.toString();
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static int compare(Object a, Object b) {
            BigDecimal na = number(a);
            BigDecimal nb = number(b);
            if (na != null && nb != null) return na.compareTo(nb);
            if (a instanceof Comparable ca && a.getClass().equals(b.getClass())) return ca.compareTo(b);
            return a.toString().compareTo(b.toString());
        }
    }
}
