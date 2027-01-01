package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.ComparisonSites.Site;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 비교 자리와 그 자리의 값 치환(암호화 감싸기가 쓴다).
 *
 * <p>여기서 잠그는 둘이 다 조용히 틀리는 종류다:
 * <ul>
 *   <li>{@code column.table} 이 별칭이 아니라 <b>실제 소스 이름</b>이어야 한다 — 소비자가 이 값으로
 *       자리의 소속을 판정하므로, 별칭이 새면 판정이 통째로 어긋난다.</li>
 *   <li>뽑기와 치환의 <b>순회 순서가 같아야</b> 한다 — 번호가 갈리면 엉뚱한 자리의 값이 바뀐다.</li>
 * </ul>
 *
 * Rule: CM-I18
 */
@DisplayName("비교 자리 — Code Mapping 이 손댈 곳")
class ComparisonSitesTest {

    private static Expression parse(String sql) {
        return SqlAst.parseOne(sql, Dialect.of("postgres"));
    }

    private static List<Site> sites(String sql) {
        return ComparisonSites.extract(parse(sql), Dialect.of("postgres"));
    }

    private static Set<List<String>> literalSets(List<Site> sites) {
        return sites.stream().map(Site::literals).collect(Collectors.toSet());
    }

    /** 치환 뒤의 SQL — 자리 밖은 원문 그대로여야 한다. */
    private static String rewritten(String sql, Map<Integer, List<String>> byId) {
        Expression parsed = parse(sql);
        SqlRewrite rewrite = SqlRewrite.of(sql);
        ComparisonSites.apply(parsed, rewrite, byId, Dialect.of("postgres"));
        return rewrite.apply();
    }

    @Nested
    @DisplayName("대상이 되는 자리")
    class InScope {

        @Test
        @DisplayName("WHERE 의 등호")
        void whereEquals() {
            List<Site> sites = sites("SELECT 1 FROM T WHERE T.col = 'X'");

            assertThat(sites).hasSize(1);
            assertThat(sites.get(0).op()).isEqualTo("EQ");
            assertThat(sites.get(0).column().table()).isEqualTo("T");
            assertThat(sites.get(0).column().column()).isEqualTo("col");
            assertThat(sites.get(0).literals()).containsExactly("X");
        }

        @Test
        @DisplayName("HAVING")
        void having() {
            List<Site> sites = sites("SELECT MAX(c) FROM T GROUP BY g HAVING g = 'Y'");

            assertThat(sites).hasSize(1);
            assertThat(sites.get(0).literals()).containsExactly("Y");
        }

        @Test
        @DisplayName("JOIN ON — 컬럼끼리 비교는 자리가 아니고, 별칭이 아니라 실소스가 실린다")
        void joinOn() {
            List<Site> sites = sites("SELECT 1 FROM A a INNER JOIN B b "
                    + "ON a.id = b.id AND b.status = '정상'");

            assertThat(sites).hasSize(1);
            assertThat(sites.get(0).column().table()).isEqualTo("B");
            assertThat(sites.get(0).column().column()).isEqualTo("status");
            assertThat(sites.get(0).literals()).containsExactly("정상");
        }

        @Test
        @DisplayName("searched CASE 의 조건 — projection·HAVING·ORDER BY·중첩")
        void searchedCaseConditions() {
            assertThat(sites("SELECT SUM(CASE WHEN T.flag = '예' THEN 1 ELSE 0 END) FROM T"))
                    .hasSize(1);
            assertThat(sites("SELECT g FROM T GROUP BY g "
                    + "HAVING MAX(CASE WHEN T.f = 'a' THEN 1 END) > 0")).hasSize(1);
            assertThat(sites("SELECT g FROM T ORDER BY CASE WHEN T.f = 'a' THEN 1 END")).hasSize(1);
            assertThat(sites("SELECT CASE WHEN T.a = 'x' THEN "
                    + "CASE WHEN T.b = 'y' THEN 1 END END FROM T")).hasSize(2);
        }

        @Test
        @DisplayName("연산자 — NEQ · LIKE · ILIKE · IN, 그리고 리터럴이 왼쪽인 형태")
        void operators() {
            assertThat(sites("SELECT 1 FROM T WHERE T.c <> 'X'").get(0).op()).isEqualTo("NEQ");
            assertThat(sites("SELECT 1 FROM T WHERE T.c LIKE 'X%'").get(0).op()).isEqualTo("LIKE");
            assertThat(sites("SELECT 1 FROM T WHERE T.c ILIKE 'X%'").get(0).op()).isEqualTo("ILIKE");

            List<Site> in = sites("SELECT 1 FROM T WHERE T.c IN ('A', 'B')");
            assertThat(in.get(0).op()).isEqualTo("IN");
            assertThat(in.get(0).literals()).containsExactly("A", "B");

            assertThat(sites("SELECT 1 FROM T WHERE 'X' = T.c").get(0).literals())
                    .containsExactly("X");
        }

        /**
         * ⚠️ 뜻이 같은 두 질의가 갈리면 안 된다 — `c <> 'X'` 만 매핑되고 `c IS DISTINCT FROM 'X'`
         * 는 조용히 빠지면 에러 없이 다른 행이 나간다. op 는 EQ/NEQ 로 접지 않는다.
         */
        @Test
        @DisplayName("NULL-safe 비교도 같은 자리다 — op 는 접지 않고 제 값으로 나간다")
        void nullSafeComparisons() {
            List<Site> neq = sites("SELECT 1 FROM T WHERE T.c IS DISTINCT FROM 'X'");
            assertThat(neq).hasSize(1);
            assertThat(neq.get(0).op()).isEqualTo("NULLSAFE_NEQ");
            assertThat(neq.get(0).column().column()).isEqualTo("c");
            assertThat(neq.get(0).literals()).containsExactly("X");

            List<Site> eq = sites("SELECT 1 FROM T WHERE T.c IS NOT DISTINCT FROM 'X'");
            assertThat(eq.get(0).op()).isEqualTo("NULLSAFE_EQ");

            assertThat(rewritten("SELECT 1 FROM T WHERE T.c IS DISTINCT FROM 'X'",
                    Map.of(0, List.of("01"))))
                    .isEqualTo("SELECT 1 FROM T WHERE T.c IS DISTINCT FROM '01'");
        }
    }

    @Nested
    @DisplayName("중첩 블록 — 각 SELECT 가 제 자리를 낸다")
    class NestedSelects {

        @Test
        @DisplayName("FROM 의 파생 테이블")
        void derivedTable() {
            List<Site> sites = sites("SELECT T.gds_kor_nm FROM ("
                    + "SELECT D.gds_kor_nm FROM Deposit D "
                    + "WHERE D.base_dt IN ('20251230', '20251231') "
                    + "AND D.dep_acco_stcd <> '신규취소') T GROUP BY T.gds_kor_nm");

            assertThat(literalSets(sites)).containsExactlyInAnyOrder(
                    List.of("20251230", "20251231"), List.of("신규취소"));
        }

        @Test
        @DisplayName("projection 안의 스칼라 서브쿼리")
        void scalarSubqueryInProjection() {
            List<Site> sites = sites("SELECT (SELECT MAX(CASE WHEN q.s = 'subq_lit' THEN 1 ELSE 0 END) "
                    + "FROM Q q) AS y, a.c FROM A a WHERE a.c = 'outer_lit'");

            assertThat(sites).extracting(site -> site.literals().get(0))
                    .containsExactlyInAnyOrder("subq_lit", "outer_lit");
        }

        @Test
        @DisplayName("EXISTS 안의 searched CASE 는 한 번만 자리로 잡힌다")
        void searchedCaseInsideExistsIsCountedOnce() {
            String sql = "SELECT 1 FROM A a WHERE EXISTS (SELECT 1 FROM X x "
                    + "WHERE x.k = a.k AND CASE WHEN x.s = 'inner' THEN 1 ELSE 0 END = 1)";
            assertThat(sites(sql)).extracting(site -> site.literals().get(0)).containsExactly("inner");
            assertThat(rewritten(sql, Map.of(0, List.of("01"))))
                    .contains("x.s = '01'").doesNotContain("'inner'");

            assertThat(sites("SELECT 1 FROM A a WHERE EXISTS (SELECT CASE WHEN x.s = 'p' THEN 1 END "
                    + "FROM X x WHERE x.k = a.k)")).hasSize(1);
        }

        @Test
        @DisplayName("IN (서브쿼리) 자체는 자리가 아니고, 그 안의 WHERE 는 별개 블록이다")
        void inSubqueryIsNotASiteButItsInnerWhereIs() {
            List<Site> sites = sites("SELECT 1 FROM A a WHERE a.id IN "
                    + "(SELECT id FROM X x WHERE x.s = 'inner') AND a.c = 'outer'");

            assertThat(sites).extracting(site -> site.literals().get(0))
                    .containsExactlyInAnyOrder("inner", "outer");
        }

        @Test
        @DisplayName("CTE 와 집합 연산의 양쪽 갈래")
        void ctesAndSetOperations() {
            assertThat(sites("WITH cte AS (SELECT id FROM A WHERE A.s = 'cte_lit') "
                    + "SELECT id FROM cte WHERE cte.s = 'outer_lit'"))
                    .extracting(site -> site.literals().get(0))
                    .containsExactlyInAnyOrder("cte_lit", "outer_lit");

            assertThat(sites("SELECT id FROM A WHERE A.s = 'left_lit' UNION ALL "
                    + "SELECT id FROM B WHERE B.s = 'right_lit'"))
                    .extracting(site -> site.literals().get(0))
                    .containsExactlyInAnyOrder("left_lit", "right_lit");
        }

        @Test
        @DisplayName("한정자가 CTE 면 소속을 단정하지 않는다 — null 은 \"모른다\" 다")
        void cteQualifierYieldsUnknownSource() {
            List<Site> sites = sites("WITH cte AS (SELECT id, s FROM A) "
                    + "SELECT id FROM cte WHERE cte.s = 'x'");

            assertThat(sites).extracting(site -> site.column().table()).contains((String) null);
        }
    }

    /**
     * 소비자는 {@code column.table} 하나로 "이 자리를 손대도 되는가"(main DB 밖 소속인가)를 판정한다.
     * 그래서 여기 있는 셋은 전부 <b>에러 없이 0 행</b>으로 끝나는 실패다 — 잘못 확정하면 첨부 표 술어가
     * 코드로 치환되고, 잘못 미해석하면 치환이 통째로 빠진다.
     */
    @Nested
    @DisplayName("소속 해소 — 별칭이 아니라 실소스")
    class SourceResolution {

        /**
         * Purpose: incident — CTE 로 첨부 표를 한 겹 감싸면 경계가 무력화되던 자리. {@code r} 을
         * 실소스로 내면 소비자의 첨부 표 등록부 대조가 빗나가 첨부 표 술어가 코드로 치환되고, 그 조건은
         * 에러 없이 0 행이 된다. 확정 대신 미해석으로 내려야 치환 유지 + 경고가 된다.
         */
        @Test
        @DisplayName("CTE 로 한 겹 감싼 첨부 표는 실소스로 새지 않는다")
        void cteOverAnExternalTableDoesNotLeakTheBoundary() {
            List<Site> sites = sites(
                    "WITH r AS (SELECT * FROM note_roster) SELECT * FROM r WHERE r.dept_cd = '영업1팀'");

            assertThat(sites).extracting(site -> site.column().table()).containsExactly((String) null);
        }

        @Test
        @DisplayName("소스가 둘이면 무수식 컬럼의 소속을 단정하지 않는다")
        void unqualifiedColumnWithTwoSourcesIsUnresolved() {
            List<Site> sites = sites("SELECT amt FROM sales s JOIN note_roster r ON s.emp = r.emp "
                    + "WHERE dept_cd = '영업1팀'");

            assertThat(sites).extracting(site -> site.column().table()).containsExactly((String) null);
        }

        /**
         * ⚠️ 별칭을 그대로 내던 시절 이 형태가 첨부 표로 오판돼 치환이 통째로 빠졌다 — 별칭이
         * <b>다른 실테이블의 이름</b>일 수 있고, 그때 소속은 별칭이 아니라 그 별칭이 가리키는 표다.
         */
        @Test
        @DisplayName("별칭이 다른 실테이블 이름을 가려도 소속은 그 별칭이 가리키는 표다")
        void aliasShadowingARealTableNameStillResolvesToItsSource() {
            List<Site> sites = sites("SELECT * FROM sales note_roster WHERE note_roster.dept_cd = '영업1팀'");

            assertThat(sites).extracting(site -> site.column().table()).containsExactly("sales");
        }
    }

    @Nested
    @DisplayName("대상이 아닌 자리")
    class OutOfScope {

        @Test
        @DisplayName("simple CASE 의 대상식 · 컬럼끼리 비교 · BETWEEN · IS NULL")
        void notComparisonSites() {
            // simple CASE 의 `WHEN 'X'` 는 (컬럼 op 리터럴) 이 아니다 — WHERE 자리 하나만 남는다.
            assertThat(sites("SELECT CASE col WHEN 'X' THEN 1 WHEN 'Y' THEN 2 END "
                    + "FROM T WHERE T.c = 'Z'")).hasSize(1);
            assertThat(sites("SELECT 1 FROM T WHERE T.a = T.b")).isEmpty();
            assertThat(sites("SELECT 1 FROM T WHERE T.c BETWEEN 'A' AND 'B'")).isEmpty();
            assertThat(sites("SELECT 1 FROM T WHERE T.c IS NULL")).isEmpty();
            assertThat(sites("SELECT 1 FROM T WHERE T.c = 1")).as("숫자 리터럴은 대상이 아니다").isEmpty();
        }

        @Test
        @DisplayName("IN 에 문자열이 아닌 것이 섞이면 통째로 빠진다")
        void mixedInListIsExcluded() {
            assertThat(sites("SELECT 1 FROM T WHERE T.c IN ('A', 1)")).isEmpty();
        }

        @Test
        @DisplayName("LIKE 의 컬럼이 오른쪽이면 자리가 아니다 — 컬럼이 패턴이다")
        void likeWithColumnAsPatternIsExcluded() {
            assertThat(sites("SELECT 1 FROM T WHERE 'X%' LIKE T.c")).isEmpty();
        }
    }

    @Nested
    @DisplayName("번호 — 뽑기와 치환이 같은 순서를 본다")
    class SiteIds {

        @Test
        @DisplayName("0 부터 차례로 매긴다")
        void sequentialFromZero() {
            List<Site> sites = sites("SELECT 1 FROM A a INNER JOIN B b ON a.id = b.id AND b.s = 'j' "
                    + "WHERE a.c = 'w1' AND a.d = 'w2'");

            assertThat(sites).extracting(Site::siteId).containsExactly(0, 1, 2);
        }

        @Test
        @DisplayName("같은 SQL 을 다시 뽑아도 같다")
        void repeatedExtractIsIdentical() {
            String sql = "SELECT SUM(CASE WHEN T.flag = 'A' THEN 1 ELSE 0 END) FROM T "
                    + "WHERE T.col = 'B' AND T.col2 IN ('X', 'Y') GROUP BY T.g HAVING T.g = 'C'";

            assertThat(sites(sql)).isEqualTo(sites(sql));
        }
    }

    @Nested
    @DisplayName("치환")
    class Apply {

        @Test
        @DisplayName("지목한 자리만 바뀌고 나머지 리터럴은 그대로다")
        void onlyTargetedSitesChange() {
            String sql = "SELECT SUM(CASE WHEN T.dep_acco_stcd = '정상' THEN T.bal ELSE 0 END) "
                    + "FROM Deposit T WHERE T.dep_acco_stcd = '정상' AND T.base_dt = '20251231'";

            Map<Integer, List<String>> byId = new LinkedHashMap<>();
            for (Site site : sites(sql)) {
                if ("dep_acco_stcd".equals(site.column().column())) {
                    byId.put(site.siteId(), List.of("00"));
                }
            }
            assertThat(byId).hasSize(2);

            String result = rewritten(sql, byId);
            assertThat(result).contains("'00'").doesNotContain("'정상'").contains("'20251231'");
        }

        @Test
        @DisplayName("IN 목록은 개수가 달라져도 갈아 끼운다")
        void inListCountMayChange() {
            String sql = "SELECT 1 FROM T WHERE T.brand IN ('A', 'B')";
            List<Site> sites = sites(sql);

            assertThat(sites).hasSize(1);
            assertThat(rewritten(sql, Map.of(sites.get(0).siteId(), List.of("X", "Y", "Z"))))
                    .isEqualTo("SELECT 1 FROM T WHERE T.brand IN ('X', 'Y', 'Z')");
        }

        /** 값을 패턴 자리에 두면 그 값의 {@code _}·{@code %} 가 와일드카드로 읽힌다. */
        @Test
        @DisplayName("LIKE 자리는 지목해도 바꾸지 않는다")
        void likeSiteIsLeftAsWritten() {
            String sql = "SELECT 1 FROM T WHERE T.prod LIKE '%적금%' AND T.base_dt = '20251231'";
            List<Site> sites = sites(sql);

            assertThat(rewritten(sql, Map.of(sites.get(0).siteId(), List.of("P_01")))).isEqualTo(sql);
        }

        @Test
        @DisplayName("ESCAPE 문자는 자리에 실린다")
        void likeEscapeIsCarried() {
            String sql = "SELECT 1 FROM T WHERE T.prod ILIKE 'A!_%' ESCAPE '!' AND T.x = 1";
            List<Site> sites = sites(sql);

            assertThat(sites.get(0).op()).isEqualTo("ILIKE");
            assertThat(sites.get(0).escape()).isEqualTo("!");
        }

        @Test
        @DisplayName("없는 번호는 아무 것도 바꾸지 않는다")
        void unknownSiteIdsAreIgnored() {
            String sql = "SELECT 1 FROM T WHERE T.col = 'X'";

            assertThat(rewritten(sql, Map.of(999, List.of("Y")))).isEqualTo(sql);
        }

        @Test
        @DisplayName("작은따옴표가 든 값도 안전하게 들어간다")
        void quotesInsideValuesAreEscaped() {
            String sql = "SELECT 1 FROM T WHERE T.c = 'X'";
            List<Site> sites = sites(sql);

            assertThat(rewritten(sql, Map.of(sites.get(0).siteId(), List.of("O'Brien"))))
                    .isEqualTo("SELECT 1 FROM T WHERE T.c = 'O''Brien'");
        }

        @Test
        @DisplayName("BigQuery 는 역슬래시로 이스케이프한다 — '' 는 GoogleSQL 에서 문법 오류다")
        void bigQueryEscapesWithBackslash() {
            Dialect bigquery = Dialect.of("bigquery");
            String sql = "SELECT 1 FROM T WHERE T.c IN ('X', 'Y')";
            Expression parsed = SqlAst.parseOne(sql, bigquery);
            SqlRewrite rewrite = SqlRewrite.of(sql);

            ComparisonSites.apply(parsed, rewrite,
                    Map.of(ComparisonSites.extract(parsed, bigquery).get(0).siteId(), List.of("O'Brien", "C:\\x")), bigquery);

            assertThat(rewrite.apply()).isEqualTo("SELECT 1 FROM T WHERE T.c IN ('O\\'Brien', 'C:\\\\x')");
        }

        @Test
        @DisplayName("바꾼 자리 밖은 글자 하나 안 바뀐다 — 주석·서식 포함")
        void everythingElseSurvivesByteForByte() {
            String sql = """
                    SELECT  NVL(a, 'x')  /* 유지 */
                    FROM    Deposit T    -- 꼬리
                    WHERE   T.stcd = '정상'""";
            List<Site> sites = sites(sql);

            String result = rewritten(sql, Map.of(sites.get(0).siteId(), List.of("00")));

            assertThat(result).contains("NVL(a, 'x')").contains("/* 유지 */").contains("-- 꼬리")
                    .contains("T.stcd = '00'");
            assertThat(result.lines().count()).isEqualTo(sql.lines().count());
        }
    }
}
