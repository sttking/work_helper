package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.service.eval.ResultComparison;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-11 배포처 테스트 서버(run 6597·6598·6824·6825): gold 가 구분마다 가지를 쓴 `UNION ALL`
 *          이고 pred 가 같은 값을 1행 N열로 냈는데, 값이 같아도 Undecidable 로 끝났다. 열을 가르는 것이 차원
 *          컬럼의 값이 아니라 조건·소스 자체라 피벗 읽기가 닿지 않았다. 같은 날 run 6826·6828: 구분 테이블이
 *          `IN (SELECT …)` 안에 있거나 한 열만 JOIN 을 하나 더 하거나 CTE 와 파생 테이블로 갈려 짝이 나지 않았다.
 *          invariant — `UNION ALL` 가지의 상수 라벨은 차원 선언이고, 가로 쪽 열은 가지의 (소스, 조건)과 식의 모양으로
 *          짝지어 그 라벨을 받는다. 값도 열 이름도 열쇠가 아니며, 전부 1:1 로 짝이 나지 않으면 라벨을 붙이지 않는다.
 *          라벨이 붙은 행은 (라벨, 측정값) 묶음으로 대조되어 구분끼리 값이 바뀐 오답이 통과하지 않는다.
 *          (CLAUDE.md `Testing > Test purpose` — incident · invariant)
 *
 * Rule: SE-I76
 */
class LabelPairingTest {

    private static final Dialect PG = Dialect.of("postgres");

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static BigDecimal n(int v) {
        return new BigDecimal(v);
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult gold, SqlResult pred,
                                         List<Integer> conditionCols) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().conditionCols(conditionCols).build(), (t, c) -> Optional.empty());
    }

    // -- 화면 37: 같은 CTE 를 조건만 달리해 두 가지로 센 gold, CASE 로 두 열에 놓은 pred -------------------

    private static final String CEO_GOLD = "WITH w AS (SELECT edps_csn, cus_frcz_dcd FROM cust WHERE base_dt = '20260930') "
            + "SELECT 'CEO' AS 고객구분, COUNT(DISTINCT edps_csn) AS 고객수 FROM w WHERE cus_frcz_dcd = '1' "
            + "UNION ALL SELECT '근로자', COUNT(DISTINCT edps_csn) FROM w WHERE cus_frcz_dcd = '2'";
    private static final String CEO_PRED = "SELECT "
            + "COUNT(DISTINCT CASE WHEN c.cus_frcz_dcd = '1' THEN c.edps_csn END) AS ceo_cnt, "
            + "COUNT(DISTINCT CASE WHEN c.cus_frcz_dcd = '2' THEN c.edps_csn END) AS worker_cnt "
            + "FROM cust c WHERE c.base_dt = '20260930'";

    private static SqlResult ceoGold() {
        return result(List.of("고객구분", "고객수"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"CEO", n(37)}, new Object[]{"근로자", n(16)});
    }

    private static SqlResult ceoPred(int ceo, int worker) {
        return result(List.of("ceo_cnt", "worker_cnt"), List.of(ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(ceo), n(worker)});
    }

    @Test
    void unionBranchGold_vsConditionalColumnsPred_isUnpivotedWithTheGoldLabels() {
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CEO_GOLD, CEO_PRED, PG, ceoGold(), ceoPred(37, 16));

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rowCount()).isEqualTo(2);
        assertThat(c.pred().columnNames()).containsExactly("고객구분", "고객수");
        assertThat(c.pred().rows().get(0)).containsExactly("CEO", n(37));
        assertThat(c.pred().rows().get(1)).containsExactly("근로자", n(16));
        assertThat(c.notes()).anyMatch(n -> n.startsWith("pred unpivoted by the other side's UNION ALL labels")
                && n.contains("paired by condition"));
    }

    @Test
    void sameValues_passEvenThoughGoldIsASetOperation() {
        SqlEvalResult ev = compare(CEO_GOLD, CEO_PRED, ceoGold(), ceoPred(37, 16), List.of(0, 1));
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
    }

    @Test
    void swappedValues_failInsteadOfPassing() {
        // 라벨이 선언으로 붙으므로 (CEO, 16)·(근로자, 37) 은 gold 의 어느 행과도 묶음이 맞지 않는다.
        SqlEvalResult ev = compare(CEO_GOLD, CEO_PRED, ceoGold(), ceoPred(16, 37), List.of(0, 1));
        assertThat(ev.isPass()).isFalse();
        assertThat(ev.getCategory()).isNotEqualTo(SqlEvalResult.Category.ROW_COUNT);
    }

    @Test
    void pairingIsByDeclaration_notByColumnName() {
        // 열 이름은 라벨과 반대지만 조건이 말하는 대로 붙는다.
        String pred = "SELECT "
                + "COUNT(DISTINCT CASE WHEN cus_frcz_dcd = '2' THEN edps_csn END) AS \"CEO\", "
                + "COUNT(DISTINCT CASE WHEN cus_frcz_dcd = '1' THEN edps_csn END) AS \"근로자\" "
                + "FROM cust WHERE base_dt = '20260930'";
        SqlResult predResult = result(List.of("CEO", "근로자"), List.of(ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(16), n(37)});
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CEO_GOLD, pred, PG, ceoGold(), predResult);
        assertThat(c.pred().rows().get(0)).containsExactly("CEO", n(37));
        assertThat(c.pred().rows().get(1)).containsExactly("근로자", n(16));
    }

    // -- 화면 9: 네 테이블에서 따로 센 가지를 파생 테이블로 감싸 바깥에서 묶은 gold, 스칼라 서브쿼리 네 열의 pred ----

    private static final String CARD_GOLD = "SELECT g.구분, COUNT(DISTINCT g.edps_csn) AS 고객수 FROM ("
            + "SELECT '급여주거래' AS 구분, mract_edps_csn AS edps_csn FROM tb_adw_mve105l WHERE base_ym = '202609' "
            + "UNION ALL SELECT '연금주거래' AS 구분, edps_csn FROM tb_adw_mve110l WHERE base_ym = '202609' "
            + "UNION ALL SELECT '핵심' AS 구분, edps_csn FROM tb_adw_mvm141s WHERE base_ym = '202609' AND grade = 'A' "
            + "UNION ALL SELECT '활동' AS 구분, edps_csn FROM tb_adw_mvm121l WHERE base_ym = '202609') g "
            + "WHERE g.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA') "
            + "GROUP BY g.구분";
    private static final String CARD_PRED = "SELECT "
            + "(SELECT COUNT(DISTINCT a.mract_edps_csn) FROM tb_adw_mve105l a WHERE a.base_ym = '202609' "
            + "   AND a.mract_edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 급여주거래고객수, "
            + "(SELECT COUNT(DISTINCT b.edps_csn) FROM tb_adw_mve110l b WHERE b.base_ym = '202609' "
            + "   AND b.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 연금주거래고객수, "
            + "(SELECT COUNT(DISTINCT c.edps_csn) FROM tb_adw_mvm141s c WHERE c.base_ym = '202609' AND c.grade = 'A' "
            + "   AND c.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 핵심고객수, "
            + "(SELECT COUNT(DISTINCT d.edps_csn) FROM tb_adw_mvm121l d WHERE d.base_ym = '202609' "
            + "   AND d.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 활동고객수";

    private static SqlResult cardGold() {
        return result(List.of("구분", "고객수"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"급여주거래", n(8)}, new Object[]{"연금주거래", n(3)},
                new Object[]{"핵심", n(6)}, new Object[]{"활동", n(9)});
    }

    private static SqlResult cardPred(int a, int b, int c, int d) {
        return result(List.of("급여주거래고객수", "연금주거래고객수", "핵심고객수", "활동고객수"),
                List.of(ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(a), n(b), n(c), n(d)});
    }

    @Test
    void wrappedUnionGold_vsScalarSubqueryPred_isPairedBySource() {
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CARD_GOLD, CARD_PRED, PG, cardGold(), cardPred(8, 3, 6, 9));

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rowCount()).isEqualTo(4);
        assertThat(c.pred().rows().get(0)).containsExactly("급여주거래", n(8));
        assertThat(c.pred().rows().get(1)).containsExactly("연금주거래", n(3));
        assertThat(c.pred().rows().get(2)).containsExactly("핵심", n(6));
        assertThat(c.pred().rows().get(3)).containsExactly("활동", n(9));

        assertThat(compare(CARD_GOLD, CARD_PRED, cardGold(), cardPred(8, 3, 6, 9), List.of(0, 1)).isPass()).isTrue();
        assertThat(compare(CARD_GOLD, CARD_PRED, cardGold(), cardPred(3, 8, 6, 9), List.of(0, 1)).isPass()).isFalse();
    }

    @Test
    void sameTableEverywhere_withConditionsInAnotherForm_isNotPaired() {
        // 네 열이 같은 테이블을 보고, 조건은 gold 와 다른 꼴(IN 대 OR)이다 — 소스로도 조건으로도 1:1 이 안 난다.
        String gold = "SELECT 'A' AS 구분, COUNT(*) AS 건수 FROM t WHERE k IN ('1','2') "
                + "UNION ALL SELECT 'B', COUNT(*) FROM t WHERE k IN ('3','4')";
        String pred = "SELECT COUNT(CASE WHEN k = '1' OR k = '2' THEN 1 END) AS a, "
                + "COUNT(CASE WHEN k = '3' OR k = '4' THEN 1 END) AS b FROM t";
        SqlResult goldResult = result(List.of("구분", "건수"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", n(5)}, new Object[]{"B", n(7)});
        SqlResult predResult = result(List.of("a", "b"), List.of(ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(5), n(7)});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(gold, pred, PG, goldResult, predResult);

        assertThat(c.pred()).isSameAs(predResult);
        assertThat(c.keyedRows()).isFalse();
        assertThat(c.notes()).anyMatch(n -> n.startsWith("pred not unpivoted") && n.contains("[A, B]"));
    }

    @Test
    void directionIsSymmetric_goldWideAndPredBranches() {
        SqlEvalResult ev = compare(CEO_PRED, CEO_GOLD, ceoPred(37, 16), ceoGold(), List.of());
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
        assertThat(ev.getNormalizations()).anyMatch(n -> n.startsWith("gold unpivoted by the other side's UNION ALL labels"));
    }

    @Test
    void unpivotIsRevertedWhenItWidensTheRowGap() {
        // 가로 쪽에 키 컬럼이 남아 행마다 복제되면 가지 수보다 많아진다 — 그런 세움은 되돌린다.
        String pred = "SELECT c.branch_cd, "
                + "COUNT(DISTINCT CASE WHEN c.cus_frcz_dcd = '1' THEN c.edps_csn END) AS ceo_cnt, "
                + "COUNT(DISTINCT CASE WHEN c.cus_frcz_dcd = '2' THEN c.edps_csn END) AS worker_cnt "
                + "FROM cust c WHERE c.base_dt = '20260930' GROUP BY c.branch_cd";
        SqlResult predResult = result(List.of("branch_cd", "ceo_cnt", "worker_cnt"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"001", n(20), n(10)}, new Object[]{"002", n(17), n(6)}, new Object[]{"003", n(0), n(0)});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CEO_GOLD, pred, PG, ceoGold(), predResult);

        assertThat(c.pred()).isSameAs(predResult);
        assertThat(c.notes()).anyMatch(n -> n.contains("reverted — row gap grew 1 → 4"));
    }

    // -- 2026-10-11 run 6826·6828 의 세 모양 (이름 공간을 맞춘 뒤에도 짝이 안 나던 것) --------------------------

    /** gold 활동 가지는 MIS200S 를 IN 안에서 읽고, pred 활동 열은 JOIN 한다 — 조건 안 서브쿼리의 테이블도 소스다. */
    private static final String CARD_GOLD_IN = "SELECT g.구분, COUNT(DISTINCT g.edps_csn) AS 고객수 FROM ("
            + "SELECT '급여주거래' AS 구분, mract_edps_csn AS edps_csn FROM tb_adw_mve105l WHERE base_ym = '202609' "
            + "UNION ALL SELECT '연금주거래' AS 구분, edps_csn FROM tb_adw_mve110l WHERE base_ym = '202609' "
            + "UNION ALL SELECT '핵심' AS 구분, edps_csn FROM tb_adw_mvm141s WHERE base_ym = '202609' "
            + "UNION ALL SELECT '활동' AS 구분, edps_csn FROM tb_adw_mvm121l WHERE base_ym = '202609' "
            + "  AND edps_csn IN (SELECT edps_csn FROM tb_adw_mis200s WHERE act_yn = 'Y')) g "
            + "WHERE g.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA') "
            + "GROUP BY g.구분";

    @Test
    void run6826_joinOnOneColumn_vsInSubqueryOnTheBranch_isPairedBySource() {
        String pred = "SELECT "
                + "(SELECT COUNT(DISTINCT a.mract_edps_csn) FROM tb_adw_mve105l a WHERE a.base_ym = '202609' "
                + "   AND a.mract_edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 급여, "
                + "(SELECT COUNT(DISTINCT b.edps_csn) FROM tb_adw_mve110l b WHERE b.base_ym = '202609' "
                + "   AND b.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 연금, "
                + "(SELECT COUNT(DISTINCT c.edps_csn) FROM tb_adw_mvm141s c WHERE c.base_ym = '202609' "
                + "   AND c.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 핵심, "
                + "(SELECT COUNT(DISTINCT d.edps_csn) FROM tb_adw_mvm121l d "
                + "   JOIN tb_adw_mis200s m ON m.edps_csn = d.edps_csn AND m.act_yn = 'Y' "
                + "   WHERE d.base_ym = '202609' "
                + "   AND d.edps_csn IN (SELECT edps_csn FROM tb_adw_cln05sm WHERE card_cd = 'NARA')) AS 활동";
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CARD_GOLD_IN, pred, PG, cardGold(), cardPred(8, 3, 6, 9));

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rows().get(3)).containsExactly("활동", n(9));
        assertThat(c.notes()).anyMatch(n -> n.contains("paired by source") && !n.contains("elimination"));
        assertThat(compare(CARD_GOLD_IN, pred, cardGold(), cardPred(8, 3, 6, 9), List.of(0, 1)).isPass()).isTrue();
        assertThat(compare(CARD_GOLD_IN, pred, cardGold(), cardPred(8, 3, 9, 6), List.of(0, 1)).isPass()).isFalse();
    }

    @Test
    void run6828_allColumnsFromTheCardTable_withTheBranchTableInsideIn_isPairedBySource() {
        String pred = "SELECT "
                + "COUNT(DISTINCT CASE WHEN t.edps_csn IN (SELECT mract_edps_csn FROM tb_adw_mve105l WHERE base_ym = '202609') THEN t.edps_csn END) AS 급여, "
                + "COUNT(DISTINCT CASE WHEN t.edps_csn IN (SELECT edps_csn FROM tb_adw_mve110l WHERE base_ym = '202609') THEN t.edps_csn END) AS 연금, "
                + "COUNT(DISTINCT CASE WHEN t.edps_csn IN (SELECT edps_csn FROM tb_adw_mvm141s WHERE base_ym = '202609') THEN t.edps_csn END) AS 핵심, "
                + "COUNT(DISTINCT CASE WHEN t.edps_csn IN (SELECT edps_csn FROM tb_adw_mvm121l WHERE base_ym = '202609' "
                + "     AND edps_csn IN (SELECT edps_csn FROM tb_adw_mis200s WHERE act_yn = 'Y')) THEN t.edps_csn END) AS 활동 "
                + "FROM tb_adw_cln05sm t WHERE t.card_cd = 'NARA'";
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CARD_GOLD_IN, pred, PG, cardGold(), cardPred(8, 3, 6, 9));

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rows().get(0)).containsExactly("급여주거래", n(8));
        assertThat(c.pred().rows().get(3)).containsExactly("활동", n(9));
        assertThat(compare(CARD_GOLD_IN, pred, cardGold(), cardPred(8, 3, 6, 9), List.of(0, 1)).isPass()).isTrue();
    }

    @Test
    void run29_cteBranch_vsDerivedTableColumn_lastOneIsPairedByElimination() {
        // CEO 는 조건으로 짝이 난다. 근로자는 gold 가 CTE 를, pred 가 본문이 다른 파생 테이블을 읽어 선언이 다르지만
        // 양쪽에 하나씩만 남았으니 갈 곳이 하나다.
        String pred = "WITH w AS (SELECT edps_csn, cus_frcz_dcd FROM cust WHERE base_dt = '20260930') "
                + "SELECT "
                + "(SELECT COUNT(DISTINCT edps_csn) FROM w WHERE cus_frcz_dcd = '1') AS ceo_cnt, "
                + "(SELECT COUNT(DISTINCT t.edps_csn) FROM (SELECT c.edps_csn, c.cus_frcz_dcd FROM cust c "
                + "   JOIN seg s ON s.edps_csn = c.edps_csn WHERE c.base_dt = '20260930' AND c.age >= 20) t "
                + "   WHERE t.cus_frcz_dcd = '2') AS worker_cnt";
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CEO_GOLD, pred, PG, ceoGold(), ceoPred(37, 16));

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rows().get(0)).containsExactly("CEO", n(37));
        assertThat(c.pred().rows().get(1)).containsExactly("근로자", n(16));
        assertThat(c.notes()).anyMatch(n -> n.contains("paired by condition, last one by elimination"));
        // 선언으로 맞은 쪽이 먼저 자리를 잡으므로, 열 순서가 바뀌어도 남은 것은 제자리로 간다.
        String swapped = "WITH w AS (SELECT edps_csn, cus_frcz_dcd FROM cust WHERE base_dt = '20260930') "
                + "SELECT "
                + "(SELECT COUNT(DISTINCT t.edps_csn) FROM (SELECT c.edps_csn, c.cus_frcz_dcd FROM cust c "
                + "   JOIN seg s ON s.edps_csn = c.edps_csn WHERE c.base_dt = '20260930' AND c.age >= 20) t "
                + "   WHERE t.cus_frcz_dcd = '2') AS worker_cnt, "
                + "(SELECT COUNT(DISTINCT edps_csn) FROM w WHERE cus_frcz_dcd = '1') AS ceo_cnt";
        SqlResult swappedPred = result(List.of("worker_cnt", "ceo_cnt"), List.of(ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(16), n(37)});
        assertThat(compare(CEO_GOLD, swapped, ceoGold(), swappedPred, List.of(0, 1)).isPass()).isTrue();
    }

    @Test
    void eliminationNeedsEverythingElsePairedByDeclaration() {
        // 둘 다 선언으로 안 맞으면 둘 다 남는다 — 어느 것이 어느 라벨인지 정할 길이 없다.
        String pred = "SELECT "
                + "(SELECT COUNT(DISTINCT edps_csn) FROM cust WHERE cus_frcz_dcd IN ('1')) AS a, "
                + "(SELECT COUNT(DISTINCT edps_csn) FROM cust WHERE cus_frcz_dcd IN ('2')) AS b";
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(CEO_GOLD, pred, PG, ceoGold(), ceoPred(37, 16));
        assertThat(c.keyedRows()).isFalse();
        assertThat(c.notes()).anyMatch(n -> n.startsWith("pred not unpivoted"));
    }

    @Test
    void derivedTableSource_isPairedByExpressionShape_notByItsSpelling() {
        // 구분마다 다른 파생 테이블을 읽는 gold 와, 같은 파생 테이블을 대문자·컬럼 한정자로 다르게 쓴 pred.
        // 파생 테이블이 곧 구분이라 소스로 짝이 나야 한다 — 열 순서는 gold 가지와 반대다.
        String gold = "SELECT 'CEO' AS 고객구분, COUNT(DISTINCT edps_csn) AS 고객수 "
                + "FROM (SELECT edps_csn FROM cust WHERE cus_frcz_dcd = '1') t "
                + "UNION ALL SELECT '근로자', COUNT(DISTINCT edps_csn) "
                + "FROM (SELECT edps_csn FROM cust WHERE cus_frcz_dcd = '2') t";
        String pred = "SELECT "
                + "(SELECT COUNT(DISTINCT x.edps_csn) FROM (SELECT EDPS_CSN FROM CUST WHERE CUST.CUS_FRCZ_DCD = '2') x) AS worker_cnt, "
                + "(SELECT COUNT(DISTINCT x.edps_csn) FROM (SELECT EDPS_CSN FROM CUST WHERE CUST.CUS_FRCZ_DCD = '1') x) AS ceo_cnt";
        SqlResult predResult = result(List.of("worker_cnt", "ceo_cnt"), List.of(ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{n(16), n(37)});
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(gold, pred, PG, ceoGold(), predResult);

        assertThat(c.keyedRows()).isTrue();
        assertThat(c.pred().rows()).containsExactlyInAnyOrder(new Object[]{"CEO", n(37)}, new Object[]{"근로자", n(16)});
    }

    // -- 가지 리더의 경계 ---------------------------------------------------------------------------

    @Test
    void branchReader_ignoresConstantsSharedByAllBranches_andRefusesTwoLabelAxes() {
        String oneAxis = "SELECT '20260930' AS 기준일, 'CEO' AS 구분, COUNT(*) AS 건수 FROM t WHERE k = '1' "
                + "UNION ALL SELECT '20260930', '근로자', COUNT(*) FROM t WHERE k = '2'";
        BranchLabelShape.Shape shape = BranchLabelShape.detect(oneAxis, PG).orElseThrow();
        assertThat(shape.labelColumn()).isEqualTo(1);
        assertThat(shape.measureColumns()).containsExactly(2);
        assertThat(shape.labels()).containsExactly("CEO", "근로자");
        assertThat(shape.branches().get(0).sources()).containsExactly("t");
        assertThat(shape.branches().get(0).conditions()).hasSize(1);

        String twoAxes = "SELECT 'X' AS 대분류, 'CEO' AS 구분, COUNT(*) FROM t WHERE k = '1' "
                + "UNION ALL SELECT 'Y', '근로자', COUNT(*) FROM t WHERE k = '2'";
        assertThat(BranchLabelShape.detect(twoAxes, PG)).isEmpty();

        String noLabel = "SELECT k, COUNT(*) FROM t GROUP BY k UNION ALL SELECT k, COUNT(*) FROM u GROUP BY k";
        assertThat(BranchLabelShape.detect(noLabel, PG)).isEmpty();
    }

    @Test
    void branchReader_readsAUnionWrappedInACte_butNotARecursiveOne() {
        String union = "SELECT 'CEO' AS 구분, id FROM t WHERE k = '1' UNION ALL SELECT '근로자', id FROM t WHERE k = '2'";
        String wrapped = "WITH g AS (" + union + ") SELECT g.구분, COUNT(DISTINCT g.id) AS 건수 FROM g GROUP BY g.구분";
        BranchLabelShape.Shape shape = BranchLabelShape.detect(wrapped, PG).orElseThrow();
        assertThat(shape.labelColumn()).isZero();
        assertThat(shape.labels()).containsExactly("CEO", "근로자");

        // 재귀 CTE 의 UNION ALL 은 시작 행과 반복 단계다 — 구분마다 쓴 가지가 아니다.
        assertThat(BranchLabelShape.detect("WITH RECURSIVE" + wrapped.substring("WITH".length()), PG)).isEmpty();
    }

    @Test
    void conditionalColumnReader_keepsPlainAggregatesAndKeysOutOfTheConditionalSet() {
        String sql = "SELECT dept, COUNT(*) AS total, "
                + "SUM(amt) FILTER (WHERE kind = 'A') AS a, "
                + "SUM(CASE WHEN kind = 'B' THEN amt ELSE 0 END) AS b, "
                + "(SELECT SUM(x) FROM other o WHERE o.kind = 'C') AS c "
                + "FROM t GROUP BY dept";
        ConditionalColumnShape.Shape shape = ConditionalColumnShape.detect(sql, PG).orElseThrow();
        assertThat(shape.projectionCount()).isEqualTo(5);
        assertThat(shape.columnIndexes()).containsExactly(2, 3, 4);
        assertThat(shape.columns().get(2).sources()).containsExactly("other");
        // ELSE 0 은 SUM 에서만 걸러낸 자리와 같다 — COUNT 면 조건 열이 아니다.
        assertThat(ConditionalColumnShape.detect(
                "SELECT COUNT(CASE WHEN k = '1' THEN 1 ELSE 0 END), COUNT(CASE WHEN k = '2' THEN 1 ELSE 0 END) FROM t", PG))
                .isEmpty();
    }
}
