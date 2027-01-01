package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.eval.spill.Spools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code UNION ALL} 가지의 라벨을 가로로 편 상대의 열에 붙여 세로로 세운다 — 짝은 <b>선언으로만</b> 짓는다.
 *
 * <p>가지의 (소스, 조건)과 열의 (소스, 조건)이 식의 모양으로 같을 때 그 열이 그 라벨이다. 값으로 짝지으면
 * 두 구분의 값이 서로 바뀐 오답을 영영 못 보고, 열 이름으로 짝지으면 매번 다르게 지어지는 별칭에 기대는
 * 추측이 된다. 소스에는 조건 안 서브쿼리가 읽는 테이블도 든다 — 구분을 가르는 테이블이 FROM 이 아니라
 * {@code IN (SELECT …)} 안에 서는 모양이 흔하다. 한쪽 항목 전부에 공통인 선언(모든 가지가 같은 CTE 를
 * 읽는다, 모든 서브쿼리에 같은 기준일 조건이 있다)은 <b>양쪽</b> 열쇠에서 뺀다 — 그쪽 구분을 가르지 못하는
 * 선언이라 상대 쪽에서도 가르는 것일 수 없다.
 *
 * <p>조건까지 같은 짝이 나지 않으면 소스만으로 다시 본다 — 구분마다 다른 테이블을 세는 모양에서는 테이블이
 * 곧 구분이고, 조건의 표기 차이(기준일 리터럴 등)는 라벨을 가르는 것이 아니다. 어느 쪽이든 나머지가 전부
 * 선언으로 짝지어지고 양쪽에 <b>하나씩만</b> 남으면 그 둘을 짝짓는다 — 남은 라벨이 갈 곳이 하나뿐이라
 * 잘못 붙을 수 없다. 그 밖에는 <b>전부 1:1</b> 이어야 한다. 둘 이상 남거나 둘에 걸리면 라벨을 붙이지
 * 않는다(그때는 정규화 없이 비교된다).
 *
 * <p>⛔ 짝이 났어도 값은 여기서 보지 않는다 — 라벨이 붙은 행은 비교기가 행 묶음으로 대조한다.
 */
final class LabelPairing {

    /**
     * @param byCondition 조건까지 같아 짝지었는가(아니면 소스만으로)
     * @param eliminated  선언으로 못 짝지었지만 하나씩 남아 짝지은 가지가 있는가
     */
    record Paired(SqlResult unpivoted, boolean byCondition, boolean eliminated) {
    }

    private record Match<C>(Map<Integer, List<C>> groups, boolean eliminated) {
    }

    private LabelPairing() {
    }

    /**
     * @param wide    가로 쪽 결과와 그 열 선언
     * @param narrow  가지 쪽 결과와 그 가지 선언 — 라벨과 헤더 이름을 여기서 가져온다
     * @param reasons 짝을 못 지었을 때 왜인지 한 줄을 받는다
     * @return 세로로 세운 가로 쪽 결과. 못 세우면 null
     */
    static Paired unpivot(SqlResult wide, ConditionalColumnShape.Shape wideShape,
                          SqlResult narrow, BranchLabelShape.Shape narrowShape, List<String> reasons) {
        if (wideShape.projectionCount() != wide.columnCount()
                || narrowShape.projectionCount() != narrow.columnCount()) {
            return null;
        }
        List<BranchLabelShape.Branch> branches = narrowShape.branches();
        List<ConditionalColumnShape.Column> columns = wideShape.columns();
        int measures = narrowShape.measureColumns().size();
        if (columns.size() != branches.size() * measures) {
            reasons.add("labels " + narrowShape.labels() + " declare " + branches.size() * measures
                    + " cells but the other side has " + columns.size() + " conditional columns");
            return null;
        }

        boolean byCondition = true;
        Match<ConditionalColumnShape.Column> match = pair(branches, columns,
                b -> key(b.sources(), b.conditions()), c -> key(c.sources(), c.conditions()));
        if (match == null) {
            byCondition = false;
            boolean allSourced = branches.stream().noneMatch(b -> b.sources().isEmpty())
                    && columns.stream().noneMatch(c -> c.sources().isEmpty());
            if (allSourced) {
                match = pair(branches, columns, b -> key(b.sources(), Set.of()), c -> key(c.sources(), Set.of()));
            }
        }
        if (match == null) {
            reasons.add("labels " + narrowShape.labels()
                    + " could not be paired with the other side's columns by source/condition");
            return null;
        }
        Map<Integer, List<ConditionalColumnShape.Column>> paired = match.groups();

        // 측정값이 여럿이면 묶음 안의 열을 집계 모양으로 자리에 맞춘다. 하나면 그 열이 그 자리다.
        int[][] cellOf = new int[branches.size()][measures];
        for (int b = 0; b < branches.size(); b++) {
            List<ConditionalColumnShape.Column> group = paired.get(b);
            if (measures == 1) {
                cellOf[b][0] = group.get(0).index();
                continue;
            }
            List<String> keys = branches.get(b).measureKeys();
            Set<Integer> used = new HashSet<>();
            for (int m = 0; m < measures; m++) {
                Integer found = null;
                for (ConditionalColumnShape.Column c : group) {
                    if (c.measureKey().equals(keys.get(m)) && used.add(c.index())) {
                        found = c.index();
                        break;
                    }
                }
                if (found == null) {
                    reasons.add("label '" + branches.get(b).label() + "' has " + measures
                            + " measures but the other side's columns do not match them by aggregate shape");
                    return null;
                }
                cellOf[b][m] = found;
            }
        }

        Set<Integer> conditional = new HashSet<>(wideShape.columnIndexes());
        List<ColumnHeader> headers = new ArrayList<>();
        List<Integer> keep = new ArrayList<>();
        for (int i = 0; i < wide.columnCount(); i++) {
            if (!conditional.contains(i)) {
                keep.add(i);
                headers.add(wide.columns().get(i));
            }
        }
        ColumnHeader label = narrow.columns().get(narrowShape.labelColumn());
        headers.add(new ColumnHeader(label.name(), ColumnType.VARCHAR, null, null));
        for (int m = 0; m < measures; m++) {
            ColumnHeader src = wide.columns().get(cellOf[0][m]);
            headers.add(new ColumnHeader(narrow.columns().get(narrowShape.measureColumns().get(m)).name(),
                    src.type(), src.precision(), src.scale()));
        }
        Function<String, Object> labelCell = LabelCells.against(narrowShape.labels(), narrow, narrowShape.labelColumn());
        List<Object[]> rows = Spools.newRows(Spools.scopeOf(wide.rows()));
        for (Object[] row : wide.rows()) {
            for (int b = 0; b < branches.size(); b++) {
                Object[] out = new Object[headers.size()];
                int k = 0;
                for (int idx : keep) out[k++] = idx < row.length ? row[idx] : null;
                out[k++] = labelCell.apply(branches.get(b).label());
                for (int m = 0; m < measures; m++) {
                    int idx = cellOf[b][m];
                    out[k++] = idx < row.length ? row[idx] : null;
                }
                rows.add(out);
            }
        }
        return new Paired(new SqlResult(headers, rows), byCondition, match.eliminated());
    }

    /**
     * 가지마다 열쇠가 같은 열 묶음 — 가지 순서의 목록. 어느 한쪽 전부에 공통인 열쇠 조각은 양쪽에서 빼고 본다.
     * 열쇠로 못 짝지은 가지와 열 묶음이 하나씩만 남으면 그 둘을 짝짓는다. 그 밖에 1:1 이 아니면 null.
     */
    private static <B, C> Match<C> pair(List<B> branches, List<C> columns,
                                        Function<B, Set<String>> branchKey,
                                        Function<C, Set<String>> columnKey) {
        List<Set<String>> rawB = branches.stream().map(branchKey).toList();
        List<Set<String>> rawC = columns.stream().map(columnKey).toList();
        Set<String> common = new LinkedHashSet<>(commonOf(rawB));
        common.addAll(commonOf(rawC));
        List<Set<String>> bk = minus(rawB, common);
        List<Set<String>> ck = minus(rawC, common);
        Map<Set<String>, List<C>> groups = new LinkedHashMap<>();
        for (int j = 0; j < columns.size(); j++) {
            groups.computeIfAbsent(ck.get(j), k -> new ArrayList<>()).add(columns.get(j));
        }
        if (groups.size() != branches.size()) return null;
        // 가지 열쇠가 겹치면 어느 가지가 어느 열인지 선언으로는 가를 수 없다 — 남는 것끼리 짝짓는 것도 안 된다.
        if (new HashSet<>(bk).size() != branches.size()) return null;
        int perBranch = columns.size() / branches.size();
        Map<Integer, List<C>> out = new LinkedHashMap<>();
        Set<Set<String>> taken = new HashSet<>();
        List<Integer> leftover = new ArrayList<>();
        for (int b = 0; b < branches.size(); b++) {
            List<C> group = groups.get(bk.get(b));
            if (group == null) {
                leftover.add(b);
                continue;
            }
            if (group.size() != perBranch || !taken.add(bk.get(b))) return null;
            out.put(b, group);
        }
        if (leftover.isEmpty()) return new Match<>(out, false);
        if (leftover.size() != 1) return null;
        List<List<C>> unclaimed = new ArrayList<>();
        for (Map.Entry<Set<String>, List<C>> e : groups.entrySet()) {
            if (!taken.contains(e.getKey())) unclaimed.add(e.getValue());
        }
        if (unclaimed.size() != 1 || unclaimed.get(0).size() != perBranch) return null;
        out.put(leftover.get(0), unclaimed.get(0));
        return new Match<>(out, true);
    }

    private static Set<String> commonOf(List<Set<String>> keys) {
        Set<String> common = null;
        for (Set<String> k : keys) {
            if (common == null) common = new LinkedHashSet<>(k);
            else common.retainAll(k);
        }
        return common == null ? Set.of() : common;
    }

    private static List<Set<String>> minus(List<Set<String>> keys, Set<String> common) {
        List<Set<String>> out = new ArrayList<>(keys.size());
        for (Set<String> k : keys) {
            Set<String> s = new LinkedHashSet<>(k);
            s.removeAll(common);
            out.add(s);
        }
        return out;
    }

    private static Set<String> key(Set<String> sources, Set<String> conditions) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : sources) out.add("source:" + s);
        for (String c : conditions) out.add("condition:" + c);
        return out;
    }
}
